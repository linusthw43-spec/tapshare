package de.tapshare.nearby

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import de.tapshare.nfc.PeerInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.SecureRandom

enum class Phase { IDLE, SEARCHING, CONNECTING, CONFIRM_PIN, CONNECTED }

enum class Direction { OUTGOING, INCOMING }

enum class TransferStatus { WAITING, IN_PROGRESS, DONE, FAILED, DECLINED }

data class Transfer(
    val key: String,
    val name: String,
    val size: Long,
    val direction: Direction,
    val bytes: Long = 0,
    val status: TransferStatus = TransferStatus.WAITING,
    val savedUri: Uri? = null,
)

/** Files the other phone wants to send; shown to the user before anything is saved. */
data class IncomingOffer(val senderName: String, val files: List<FileMeta>) {
    val totalSize: Long get() = files.sumOf { it.size.coerceAtLeast(0) }
}

data class EngineState(
    val phase: Phase = Phase.IDLE,
    val peerName: String? = null,
    val outgoing: List<FileStore.LocalFile> = emptyList(),
    val transfers: List<Transfer> = emptyList(),
    val error: String? = null,
    val incomingOffer: IncomingOffer? = null,
    /** Nearby authentication digits; identical on both phones for the same connection. */
    val pin: String? = null,
    /** We confirmed the PIN and are waiting for the other phone. */
    val pinConfirmedLocally: Boolean = false,
)

/**
 * Owns the Google Nearby Connections session.
 *
 * The NFC handshake (reader mode in MainActivity or [de.tapshare.nfc.TapHceService]) hands
 * the peer's session token to [onHandshake]. Both phones then decide their Nearby role
 * deterministically: the phone with the larger token advertises, the other one discovers
 * and connects to the endpoint whose name equals the peer token.
 *
 * All state changes happen on the main thread.
 */
class NearbyEngine(context: Context) {

    private val appContext = context.applicationContext
    private val client = Nearby.getConnectionsClient(appContext)
    private val fileStore = FileStore(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val random = SecureRandom()

    private val _state = MutableStateFlow(EngineState())
    val state: StateFlow<EngineState> = _state.asStateFlow()

    /** True while MainActivity is in the foreground. Handshakes are refused otherwise. */
    @Volatile
    var armed: Boolean = false

    val isReadyForHandshake: Boolean
        get() = armed && SystemClock.elapsedRealtime() >= cooldownUntil

    /** Avoids an immediate reconnect while the phones are still touching after a session. */
    @Volatile
    private var cooldownUntil = 0L

    @Volatile
    private var localToken: ByteArray = newToken()
    val localName: String = deviceName()
    val localPeerInfo: PeerInfo get() = PeerInfo(localToken, localName)

    @Volatile
    private var lastCardSelectAt = 0L

    /**
     * Set by MainActivity when this phone cannot connect right now (Bluetooth off, permission
     * missing). The handshake is then refused and the user sees this text instead.
     */
    @Volatile
    var localProblem: String? = null

    private var lastHandshakeProblemAt = 0L

    private var peer: PeerInfo? = null
    private var endpointId: String? = null

    /** Endpoint whose connection request waits for the PIN confirmation. */
    private var pendingEndpointId: String? = null
    private var nextFileId = 1

    /** Files we offered and for which we wait for the reply. */
    private val pendingOutgoing = mutableMapOf<Int, FileStore.LocalFile>()
    private val outgoingPayloads = mutableMapOf<Long, OutgoingTransfer>()

    /** Files the peer offered and we accepted; key is the peer's file id. */
    private val incomingOffers = mutableMapOf<Int, FileMeta>()
    private val incomingPayloadToFile = mutableMapOf<Long, Int>()
    private val incomingFilePayloads = mutableMapOf<Long, Payload>()
    private val completedIncoming = mutableSetOf<Long>()

    private class OutgoingTransfer(val fileId: Int, val pfd: ParcelFileDescriptor)

    private val connectTimeout = Runnable {
        fail(ErrorMessages.PEER_NOT_FOUND)
    }

    private val pinTimeout = Runnable {
        fail(ErrorMessages.PIN_TIMEOUT)
    }

    // ---------------------------------------------------------------- NFC entry points

    /** Called by the HCE service when the other phone selected our AID. */
    fun onCardSelected() {
        lastCardSelectAt = SystemClock.elapsedRealtime()
    }

    /** True shortly after another phone started reading us, so reader mode should stay off. */
    fun recentlySelectedAsCard(windowMs: Long = 1500L): Boolean =
        SystemClock.elapsedRealtime() - lastCardSelectAt < windowMs

    /**
     * Shows a handshake problem (e.g. the other phone is not ready). Rate-limited, because the
     * NFC reader can fire several times per second while the phones touch.
     */
    fun reportHandshakeProblem(message: String) = runOnMain {
        val now = SystemClock.elapsedRealtime()
        if (_state.value.phase != Phase.IDLE || now < cooldownUntil ||
            now - lastHandshakeProblemAt < PROBLEM_INTERVAL_MS
        ) {
            return@runOnMain
        }
        lastHandshakeProblemAt = now
        _state.update { it.copy(error = message) }
    }

    /** Called from both NFC roles (any thread) after tokens were exchanged. */
    fun onHandshake(peerInfo: PeerInfo) = runOnMain { handleHandshake(peerInfo) }

    private fun handleHandshake(peerInfo: PeerInfo) {
        if (_state.value.phase != Phase.IDLE) return // second read of the same contact
        if (!isReadyForHandshake) return
        if (peerInfo.token.contentEquals(localToken)) return
        localProblem?.let { problem ->
            reportHandshakeProblem(problem)
            return
        }

        peer = peerInfo
        _state.update { it.copy(phase = Phase.SEARCHING, peerName = peerInfo.name, error = null) }
        mainHandler.postDelayed(connectTimeout, CONNECT_TIMEOUT_MS)

        if (localPeerInfo.tokenHex > peerInfo.tokenHex) startAdvertising() else startDiscovery()
    }

    // ---------------------------------------------------------------- public actions

    fun addFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val files = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri -> runCatching { fileStore.describe(uri) }.getOrNull() }
            }
            _state.update { s ->
                val known = s.outgoing.map { it.uri }.toSet()
                s.copy(outgoing = s.outgoing + files.filter { it.uri !in known })
            }
        }
    }

    fun removeFile(uri: Uri) {
        _state.update { s -> s.copy(outgoing = s.outgoing.filterNot { it.uri == uri }) }
    }

    /** Offers all queued files to the connected peer. */
    fun sendQueued() {
        val ep = endpointId ?: return
        val files = _state.value.outgoing
        if (files.isEmpty()) return

        val metas = files.map { f ->
            val id = nextFileId++
            pendingOutgoing[id] = f
            FileMeta(id, f.name, f.size, f.mime) to f
        }
        _state.update { s ->
            s.copy(
                outgoing = emptyList(),
                transfers = s.transfers + metas.map { (m, _) ->
                    Transfer("out-${m.id}", m.name, m.size, Direction.OUTGOING)
                },
            )
        }
        metas.map { it.first }.chunked(OFFER_CHUNK).forEach { chunk ->
            sendControl(ep, ControlMessage.Offer(chunk))
        }
    }

    /** User tapped "Annehmen" in the bottom sheet. */
    fun acceptIncomingOffer() {
        val offer = _state.value.incomingOffer ?: return
        val ep = endpointId
        _state.update { it.copy(incomingOffer = null) }
        if (ep == null) return
        offer.files.forEach { incomingOffers[it.id] = it }
        _state.update { s ->
            s.copy(transfers = s.transfers + offer.files.map {
                Transfer("in-${it.id}", it.name, it.size, Direction.INCOMING)
            })
        }
        sendControl(ep, ControlMessage.Reply(offer.files.map { it.id }, emptyList()))
    }

    /** User tapped "Ablehnen" or dismissed the bottom sheet. Nothing gets transferred. */
    fun declineIncomingOffer() {
        val offer = _state.value.incomingOffer ?: return
        _state.update { it.copy(incomingOffer = null) }
        val ep = endpointId ?: return
        sendControl(ep, ControlMessage.Reply(emptyList(), offer.files.map { it.id }))
    }

    /** User confirmed that both phones show the same PIN. */
    fun confirmPin() {
        val ep = pendingEndpointId ?: return
        if (_state.value.pinConfirmedLocally) return
        _state.update { it.copy(pinConfirmedLocally = true) }
        client.acceptConnection(ep, payloadCallback)
            .addOnFailureListener { e -> fail(ErrorMessages.forException(e, "Verbindungsaufbau")) }
    }

    /** User says the PIN differs (or cancels). The other phone is told via the rejection. */
    fun rejectPin() {
        val ep = pendingEndpointId ?: return
        client.rejectConnection(ep)
        fail("Verbindung abgebrochen. Es wurden keine Daten übertragen.")
    }

    fun disconnect() {
        resetSession()
    }

    fun dismissError() {
        _state.update { it.copy(error = null) }
    }

    fun clearFinishedTransfers() {
        _state.update { s ->
            s.copy(transfers = s.transfers.filter {
                it.status == TransferStatus.WAITING || it.status == TransferStatus.IN_PROGRESS
            })
        }
    }

    // ---------------------------------------------------------------- Nearby

    private fun startAdvertising() {
        val options = AdvertisingOptions.Builder().setStrategy(STRATEGY).build()
        client.startAdvertising(localPeerInfo.tokenHex, SERVICE_ID, connectionCallback, options)
            .addOnFailureListener { e ->
                if (statusOf(e) != ConnectionsStatusCodes.STATUS_ALREADY_ADVERTISING) {
                    fail(ErrorMessages.forException(e, "Sichtbar werden"))
                }
            }
    }

    private fun startDiscovery() {
        val options = DiscoveryOptions.Builder().setStrategy(STRATEGY).build()
        client.startDiscovery(SERVICE_ID, discoveryCallback, options)
            .addOnFailureListener { e ->
                if (statusOf(e) != ConnectionsStatusCodes.STATUS_ALREADY_DISCOVERING) {
                    fail(ErrorMessages.forException(e, "Suche nach dem anderen Handy"))
                }
            }
    }

    private val discoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            val expected = peer?.tokenHex ?: return
            if (info.serviceId != SERVICE_ID || info.endpointName != expected) return
            if (_state.value.phase != Phase.SEARCHING) return

            client.stopDiscovery()
            _state.update { it.copy(phase = Phase.CONNECTING) }
            client.requestConnection(localPeerInfo.tokenHex, endpointId, connectionCallback)
                .addOnFailureListener { e -> fail(ErrorMessages.forException(e, "Verbindungsaufbau")) }
        }

        override fun onEndpointLost(endpointId: String) = Unit
    }

    private val connectionCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            if (info.endpointName != peer?.tokenHex) {
                client.rejectConnection(endpointId)
                return
            }
            // Both phones show the same digits; the user compares them before we accept.
            pendingEndpointId = endpointId
            mainHandler.removeCallbacks(connectTimeout)
            mainHandler.postDelayed(pinTimeout, PIN_TIMEOUT_MS)
            _state.update {
                it.copy(phase = Phase.CONFIRM_PIN, pin = info.authenticationDigits, pinConfirmedLocally = false)
            }
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            if (endpointId != pendingEndpointId) return // e.g. we rejected and already reset
            pendingEndpointId = null
            if (result.status.statusCode != ConnectionsStatusCodes.STATUS_OK) {
                fail(ErrorMessages.forStatus(result.status.statusCode, "Verbindungsaufbau"))
                return
            }
            mainHandler.removeCallbacks(connectTimeout)
            mainHandler.removeCallbacks(pinTimeout)
            this@NearbyEngine.endpointId = endpointId
            client.stopAdvertising()
            client.stopDiscovery()
            _state.update { it.copy(phase = Phase.CONNECTED) }
            sendQueued()
        }

        override fun onDisconnected(endpointId: String) {
            if (endpointId != this@NearbyEngine.endpointId) return
            val unfinished = _state.value.transfers.any {
                it.status == TransferStatus.WAITING || it.status == TransferStatus.IN_PROGRESS
            }
            resetSession()
            if (unfinished) {
                _state.update { it.copy(error = ErrorMessages.CONNECTION_LOST) }
            }
        }
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            when (payload.type) {
                Payload.Type.BYTES -> payload.asBytes()?.let { bytes ->
                    TransferProtocol.decode(bytes)?.let { handleControl(endpointId, it) }
                }

                Payload.Type.FILE -> {
                    incomingFilePayloads[payload.id] = payload
                    maybeFinishIncoming(payload.id)
                }

                else -> client.cancelPayload(payload.id)
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            val pid = update.payloadId

            outgoingPayloads[pid]?.let { out ->
                val status = mapStatus(update.status)
                updateTransfer("out-${out.fileId}") {
                    it.copy(bytes = update.bytesTransferred, status = status)
                }
                if (status != TransferStatus.IN_PROGRESS) {
                    runCatching { out.pfd.close() }
                    outgoingPayloads.remove(pid)
                }
                return
            }

            if (pid !in incomingFilePayloads) return
            val fileId = incomingPayloadToFile[pid]
            when (update.status) {
                PayloadTransferUpdate.Status.SUCCESS -> {
                    completedIncoming += pid
                    maybeFinishIncoming(pid)
                }

                PayloadTransferUpdate.Status.IN_PROGRESS -> if (fileId != null) {
                    updateTransfer("in-$fileId") {
                        it.copy(bytes = update.bytesTransferred, status = TransferStatus.IN_PROGRESS)
                    }
                }

                else -> {
                    incomingFilePayloads.remove(pid)?.asFile()?.asUri()?.let(fileStore::discard)
                    if (fileId != null) {
                        updateTransfer("in-$fileId") { it.copy(status = TransferStatus.FAILED) }
                    }
                }
            }
        }
    }

    private fun handleControl(ep: String, message: ControlMessage) {
        when (message) {
            is ControlMessage.Offer -> {
                // Ask the user first; large offers arrive in several chunks and are merged.
                _state.update { s ->
                    val previous = s.incomingOffer?.files.orEmpty()
                    s.copy(
                        incomingOffer = IncomingOffer(
                            senderName = s.peerName ?: "Unbekanntes Gerät",
                            files = previous + message.files,
                        )
                    )
                }
            }

            is ControlMessage.Reply -> {
                message.declined.forEach { id ->
                    pendingOutgoing.remove(id)
                    updateTransfer("out-$id") { it.copy(status = TransferStatus.DECLINED) }
                }
                message.accepted.forEach { id ->
                    pendingOutgoing.remove(id)?.let { startFileSend(ep, id, it) }
                }
            }

            is ControlMessage.FileHeader -> {
                if (message.fileId !in incomingOffers) {
                    client.cancelPayload(message.payloadId)
                    return
                }
                incomingPayloadToFile[message.payloadId] = message.fileId
                updateTransfer("in-${message.fileId}") { it.copy(status = TransferStatus.IN_PROGRESS) }
                maybeFinishIncoming(message.payloadId)
            }
        }
    }

    private fun startFileSend(ep: String, fileId: Int, file: FileStore.LocalFile) {
        val pfd = runCatching { appContext.contentResolver.openFileDescriptor(file.uri, "r") }.getOrNull()
        if (pfd == null) {
            updateTransfer("out-$fileId") { it.copy(status = TransferStatus.FAILED) }
            return
        }
        val payload = Payload.fromFile(pfd)
        outgoingPayloads[payload.id] = OutgoingTransfer(fileId, pfd)
        sendControl(ep, ControlMessage.FileHeader(fileId, payload.id))
        updateTransfer("out-$fileId") { it.copy(status = TransferStatus.IN_PROGRESS) }
        client.sendPayload(ep, payload).addOnFailureListener {
            outgoingPayloads.remove(payload.id)
            runCatching { pfd.close() }
            updateTransfer("out-$fileId") { it.copy(status = TransferStatus.FAILED) }
        }
    }

    private fun maybeFinishIncoming(payloadId: Long) {
        if (payloadId !in completedIncoming) return
        val fileId = incomingPayloadToFile[payloadId] ?: return
        val payload = incomingFilePayloads[payloadId] ?: return
        val meta = incomingOffers[fileId] ?: return

        completedIncoming -= payloadId
        incomingPayloadToFile -= payloadId
        incomingFilePayloads -= payloadId
        incomingOffers -= fileId

        val received = payload.asFile()?.asUri()
        if (received == null) {
            updateTransfer("in-$fileId") { it.copy(status = TransferStatus.FAILED) }
            return
        }
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { fileStore.saveToDownloads(received, meta) }
            }
            saved.onSuccess { uri ->
                updateTransfer("in-$fileId") {
                    it.copy(status = TransferStatus.DONE, bytes = it.size, savedUri = uri)
                }
            }.onFailure { e ->
                Log.w(TAG, "Saving ${meta.name} failed", e)
                updateTransfer("in-$fileId") { it.copy(status = TransferStatus.FAILED) }
            }
        }
    }

    private fun sendControl(ep: String, message: ControlMessage) {
        client.sendPayload(ep, Payload.fromBytes(TransferProtocol.encode(message)))
            .addOnFailureListener { e -> Log.w(TAG, "Control message failed", e) }
    }

    // ---------------------------------------------------------------- helpers

    private fun fail(message: String) {
        resetSession()
        _state.update { it.copy(error = message) }
    }

    private fun resetSession() {
        mainHandler.removeCallbacks(connectTimeout)
        mainHandler.removeCallbacks(pinTimeout)
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()

        outgoingPayloads.values.forEach { runCatching { it.pfd.close() } }
        outgoingPayloads.clear()
        incomingFilePayloads.values.forEach { p -> p.asFile()?.asUri()?.let(fileStore::discard) }
        incomingFilePayloads.clear()
        incomingPayloadToFile.clear()
        incomingOffers.clear()
        completedIncoming.clear()
        val requeue = pendingOutgoing.values.toList()
        pendingOutgoing.clear()

        if (peer != null) cooldownUntil = SystemClock.elapsedRealtime() + COOLDOWN_MS
        peer = null
        endpointId = null
        pendingEndpointId = null
        localToken = newToken()

        _state.update { s ->
            s.copy(
                phase = Phase.IDLE,
                peerName = null,
                incomingOffer = null,
                pin = null,
                pinConfirmedLocally = false,
                outgoing = s.outgoing + requeue.filter { r -> s.outgoing.none { it.uri == r.uri } },
                transfers = s.transfers.mapNotNull { t ->
                    when {
                        t.direction == Direction.OUTGOING && t.status == TransferStatus.WAITING -> null
                        t.status == TransferStatus.WAITING || t.status == TransferStatus.IN_PROGRESS ->
                            t.copy(status = TransferStatus.FAILED)
                        else -> t
                    }
                },
            )
        }
    }

    private fun updateTransfer(key: String, change: (Transfer) -> Transfer) {
        _state.update { s -> s.copy(transfers = s.transfers.map { if (it.key == key) change(it) else it }) }
    }

    private fun mapStatus(status: Int): TransferStatus = when (status) {
        PayloadTransferUpdate.Status.SUCCESS -> TransferStatus.DONE
        PayloadTransferUpdate.Status.IN_PROGRESS -> TransferStatus.IN_PROGRESS
        else -> TransferStatus.FAILED
    }

    private fun statusOf(e: Exception): Int? = (e as? ApiException)?.statusCode

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private fun newToken(): ByteArray = ByteArray(HANDSHAKE_TOKEN_SIZE).also(random::nextBytes)

    private fun deviceName(): String =
        Settings.Global.getString(appContext.contentResolver, Settings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() } ?: Build.MODEL

    companion object {
        private const val TAG = "TapShare"
        const val SERVICE_ID = "de.tapshare.v1"
        private val STRATEGY = Strategy.P2P_POINT_TO_POINT
        private const val CONNECT_TIMEOUT_MS = 20_000L
        private const val OFFER_CHUNK = 50
        private const val COOLDOWN_MS = 3_000L
        private const val PIN_TIMEOUT_MS = 60_000L
        private const val PROBLEM_INTERVAL_MS = 4_000L
        private const val HANDSHAKE_TOKEN_SIZE = de.tapshare.nfc.HandshakeProtocol.TOKEN_SIZE
    }
}

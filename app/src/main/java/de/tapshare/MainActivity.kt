package de.tapshare

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.cardemulation.CardEmulation
import android.nfc.tech.IsoDep
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.tapshare.nearby.ErrorMessages
import de.tapshare.nearby.NearbyEngine
import de.tapshare.nearby.Phase
import de.tapshare.nfc.HandshakeProtocol
import de.tapshare.nfc.TapHceService
import de.tapshare.ui.DeviceStatus
import de.tapshare.ui.NfcStatus
import de.tapshare.ui.TapShareScreen
import de.tapshare.ui.theme.TapShareTheme
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException
import kotlin.random.Random

/**
 * Hosts the UI and drives the NFC side of the handshake.
 *
 * Two Android phones cannot both be NFC readers at the same time, so while TapShare is open
 * the activity keeps switching between reader mode (we read the other phone) and card
 * emulation via [TapHceService] (the other phone reads us). The random interval guarantees
 * that two touching phones end up in opposite roles within a fraction of a second.
 */
class MainActivity : ComponentActivity(), NfcAdapter.ReaderCallback {

    private val engine: NearbyEngine get() = (application as TapShareApp).engine

    private var nfcAdapter: NfcAdapter? = null
    private val handler = Handler(Looper.getMainLooper())
    private var cycling = false
    private var readerEnabled = false

    private val deviceStatus = MutableStateFlow(DeviceStatus())
    private val missingPermissions: List<String> get() = deviceStatus.value.missingPermissions

    private val pickFiles =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            engine.addFiles(uris)
        }

    private val requestPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshDeviceStatus()
        }

    /** NFC, Bluetooth and Wi-Fi can be switched in the quick settings while TapShare is open. */
    private val radioStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val nfcBefore = deviceStatus.value.nfc
            refreshDeviceStatus()
            if (deviceStatus.value.nfc != nfcBefore) restartCycling()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        refreshDeviceStatus()

        setContent {
            TapShareTheme {
                val state by engine.state.collectAsStateWithLifecycle()
                val device by deviceStatus.collectAsStateWithLifecycle()
                TapShareScreen(
                    state = state,
                    device = device,
                    onAddFiles = { pickFiles.launch(arrayOf("*/*")) },
                    onRemoveFile = engine::removeFile,
                    onSend = engine::sendQueued,
                    onDisconnect = engine::disconnect,
                    onDismissError = engine::dismissError,
                    onClearFinished = engine::clearFinishedTransfers,
                    onOpenNfcSettings = ::openNfcSettings,
                    onRequestPermissions = ::requestOrOpenPermissionSettings,
                    onOpenBluetoothSettings = { openSettings(Settings.ACTION_BLUETOOTH_SETTINGS) },
                    onOpenWifiSettings = { openSettings(Settings.Panel.ACTION_WIFI) },
                    onOpenFile = ::openFile,
                    onAcceptOffer = engine::acceptIncomingOffer,
                    onDeclineOffer = engine::declineIncomingOffer,
                    onConfirmPin = engine::confirmPin,
                    onRejectPin = engine::rejectPin,
                )
            }
        }

        if (savedInstanceState == null) {
            handleShareIntent(intent)
            if (missingPermissions.isNotEmpty() && !deviceStatus.value.permissionsPermanentlyDenied) {
                launchPermissionRequest()
            }
        }
    }

    /** launchMode=singleTask: shares while TapShare is already open arrive here. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (!SharedFiles.isShareIntent(intent)) return
        val uris = SharedFiles.urisFrom(intent)
        if (uris.isEmpty()) {
            Toast.makeText(this, "TapShare kann nur Dateien senden, keinen reinen Text.", Toast.LENGTH_LONG)
                .show()
            return
        }
        engine.addFiles(uris)
        val text = if (uris.size == 1) "1 Datei hinzugefügt" else "${uris.size} Dateien hinzugefügt"
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        super.onResume()
        refreshDeviceStatus()
        val filter = IntentFilter().apply {
            addAction(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(this, radioStateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        engine.armed = true
        nfcAdapter?.let { adapter ->
            runCatching {
                CardEmulation.getInstance(adapter)
                    .setPreferredService(this, ComponentName(this, TapHceService::class.java))
            }
        }
        startCycling()
    }

    override fun onPause() {
        stopCycling()
        engine.armed = false
        nfcAdapter?.let { adapter ->
            runCatching { CardEmulation.getInstance(adapter).unsetPreferredService(this) }
        }
        runCatching { unregisterReceiver(radioStateReceiver) }
        super.onPause()
    }

    override fun onDestroy() {
        if (isFinishing) engine.disconnect()
        super.onDestroy()
    }

    // ------------------------------------------------------------ reader-mode switching

    private val cycleStep = object : Runnable {
        override fun run() {
            if (!cycling) return
            val idle = engine.state.value.phase == Phase.IDLE
            when {
                // Busy with a connection or the other phone is currently reading us: stay a card.
                !idle || engine.recentlySelectedAsCard() -> setReader(false)
                else -> setReader(!readerEnabled)
            }
            handler.postDelayed(this, Random.nextLong(MIN_SLOT_MS, MAX_SLOT_MS))
        }
    }

    private fun startCycling() {
        if (cycling || deviceStatus.value.nfc != NfcStatus.ENABLED) return
        cycling = true
        handler.post(cycleStep)
    }

    private fun stopCycling() {
        cycling = false
        handler.removeCallbacks(cycleStep)
        setReader(false)
    }

    private fun restartCycling() {
        stopCycling()
        if (engine.armed) startCycling()
    }

    private fun setReader(enabled: Boolean) {
        val adapter = nfcAdapter ?: return
        if (enabled == readerEnabled) return
        readerEnabled = enabled
        try {
            if (enabled) {
                val extras = Bundle().apply {
                    putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 250)
                }
                adapter.enableReaderMode(
                    this,
                    this,
                    NfcAdapter.FLAG_READER_NFC_A or
                        NfcAdapter.FLAG_READER_NFC_B or
                        NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or
                        NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
                    extras,
                )
            } else {
                adapter.disableReaderMode(this)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Toggling reader mode failed", e)
        }
    }

    /** Reader role: called on a binder thread when the other phone (in card mode) is in range. */
    override fun onTagDiscovered(tag: Tag) {
        if (!engine.isReadyForHandshake) return
        val isoDep = IsoDep.get(tag)
        if (isoDep == null) {
            // A plain NFC tag or card, not a phone.
            engine.reportHandshakeProblem(ErrorMessages.NO_TAPSHARE_ON_PEER)
            return
        }
        try {
            isoDep.connect()
            isoDep.timeout = 2000
            val select = isoDep.transceive(HandshakeProtocol.selectApdu())
            if (!HandshakeProtocol.isOk(select)) {
                engine.reportHandshakeProblem(
                    if (HandshakeProtocol.isNotReady(select)) ErrorMessages.PEER_NOT_READY
                    else ErrorMessages.NO_TAPSHARE_ON_PEER
                )
                return
            }
            // We found a TapShare phone but cannot connect ourselves: say why on this phone.
            engine.localProblem?.let { problem ->
                engine.reportHandshakeProblem(problem)
                return
            }
            val response = isoDep.transceive(HandshakeProtocol.exchangeApdu(engine.localPeerInfo))
            val peer = HandshakeProtocol.parseExchangeResponse(response)
            if (peer == null) {
                if (HandshakeProtocol.isNotReady(response)) {
                    engine.reportHandshakeProblem(ErrorMessages.PEER_NOT_READY)
                }
                return
            }
            engine.onHandshake(peer)
        } catch (e: IOException) {
            Log.d(TAG, "NFC exchange interrupted: ${e.message}")
        } finally {
            runCatching { isoDep.close() }
        }
    }

    // ------------------------------------------------------------ helpers

    private fun refreshDeviceStatus() {
        val adapter = nfcAdapter
        val nfc = when {
            adapter == null -> NfcStatus.UNSUPPORTED
            !adapter.isEnabled -> NfcStatus.DISABLED
            else -> NfcStatus.ENABLED
        }
        val missing = Permissions.missing(this)
        val bluetoothOn = getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
        val wifiOn = getSystemService(WifiManager::class.java)?.isWifiEnabled == true
        // Android stops showing the dialog after the user denied twice ("nicht mehr fragen").
        val permanentlyDenied = missing.isNotEmpty() && permissionsAskedBefore() &&
            missing.none { shouldShowRequestPermissionRationale(it) }

        deviceStatus.value = DeviceStatus(
            nfc = nfc,
            missingPermissions = missing,
            permissionsPermanentlyDenied = permanentlyDenied,
            bluetoothOn = bluetoothOn,
            wifiOn = wifiOn,
        )
        engine.localProblem = when {
            missing.isNotEmpty() -> ErrorMessages.PERMISSION_MISSING
            !bluetoothOn -> ErrorMessages.BLUETOOTH_OFF
            else -> null
        }
    }

    private fun requestOrOpenPermissionSettings() {
        if (deviceStatus.value.permissionsPermanentlyDenied) {
            openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        } else {
            launchPermissionRequest()
        }
    }

    private fun launchPermissionRequest() {
        getPreferences(MODE_PRIVATE).edit().putBoolean(PREF_PERMISSIONS_ASKED, true).apply()
        requestPermissions.launch(Permissions.required())
    }

    private fun permissionsAskedBefore(): Boolean =
        getPreferences(MODE_PRIVATE).getBoolean(PREF_PERMISSIONS_ASKED, false)

    private fun openNfcSettings() {
        if (!openSettings(Settings.ACTION_NFC_SETTINGS)) openSettings(Settings.ACTION_WIRELESS_SETTINGS)
    }

    private fun openSettings(action: String, data: Uri? = null): Boolean =
        runCatching { startActivity(Intent(action).apply { if (data != null) setData(data) }) }.isSuccess

    private fun openFile(uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, contentResolver.getType(uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(Intent.createChooser(intent, null)) }
    }

    companion object {
        private const val TAG = "TapShare"
        private const val MIN_SLOT_MS = 250L
        private const val MAX_SLOT_MS = 750L
        private const val PREF_PERMISSIONS_ASKED = "permissions_asked"
    }
}

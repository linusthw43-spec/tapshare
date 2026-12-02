package de.tapshare.ui

import android.Manifest
import android.net.Uri
import android.os.Build
import android.text.format.Formatter
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.tapshare.nearby.Direction
import de.tapshare.nearby.EngineState
import de.tapshare.nearby.FileStore
import de.tapshare.nearby.Phase
import de.tapshare.nearby.Transfer
import de.tapshare.nearby.TransferStatus

enum class NfcStatus { UNSUPPORTED, DISABLED, ENABLED }

/** Everything outside TapShare that decides whether a transfer can work. */
data class DeviceStatus(
    val nfc: NfcStatus = NfcStatus.ENABLED,
    val missingPermissions: List<String> = emptyList(),
    val permissionsPermanentlyDenied: Boolean = false,
    val bluetoothOn: Boolean = true,
    val wifiOn: Boolean = true,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TapShareScreen(
    state: EngineState,
    device: DeviceStatus,
    onAddFiles: () -> Unit,
    onRemoveFile: (Uri) -> Unit,
    onSend: () -> Unit,
    onDisconnect: () -> Unit,
    onDismissError: () -> Unit,
    onClearFinished: () -> Unit,
    onOpenNfcSettings: () -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onOpenWifiSettings: () -> Unit,
    onOpenFile: (Uri) -> Unit,
    onAcceptOffer: () -> Unit,
    onDeclineOffer: () -> Unit,
    onConfirmPin: () -> Unit,
    onRejectPin: () -> Unit,
) {
    state.incomingOffer?.let { offer ->
        IncomingOfferSheet(offer = offer, onAccept = onAcceptOffer, onDecline = onDeclineOffer)
    }

    val view = LocalView.current
    LaunchedEffect(state.phase) {
        if (state.phase == Phase.SEARCHING || state.phase == Phase.CONFIRM_PIN || state.phase == Phase.CONNECTED) {
            val feedback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.LONG_PRESS
            }
            view.performHapticFeedback(feedback)
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("TapShare") }) }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.error?.let { error ->
                item { Banner(error, "OK", onDismissError) }
            }
            when (device.nfc) {
                NfcStatus.UNSUPPORTED -> item {
                    Banner(
                        "Dieses Handy hat kein NFC. Ohne NFC können sich die Handys nicht erkennen – " +
                            "TapShare funktioniert hier leider nicht.",
                    )
                }
                NfcStatus.DISABLED -> item {
                    Banner(
                        "NFC ist ausgeschaltet. Ohne NFC erkennen sich die Handys beim Aneinanderhalten nicht.",
                        "NFC einschalten",
                        onOpenNfcSettings,
                    )
                }
                NfcStatus.ENABLED -> Unit
            }
            if (device.missingPermissions.isNotEmpty()) item {
                val names = permissionNames(device.missingPermissions).joinToString(" und ")
                Banner(
                    if (device.permissionsPermanentlyDenied) {
                        "Berechtigung fehlt: $names. Android fragt nicht mehr nach – bitte in den " +
                            "App-Einstellungen unter „Berechtigungen“ erlauben."
                    } else {
                        "Berechtigung fehlt: $names. Ohne sie kann TapShare das andere Handy nicht finden."
                    },
                    if (device.permissionsPermanentlyDenied) "Einstellungen" else "Erlauben",
                    onRequestPermissions,
                )
            }
            if (!device.bluetoothOn) item {
                Banner(
                    "Bluetooth ist ausgeschaltet. TapShare braucht Bluetooth, um das andere Handy zu finden.",
                    "Einschalten",
                    onOpenBluetoothSettings,
                )
            }
            if (!device.wifiOn) item {
                Banner(
                    "WLAN ist aus. Die Übertragung klappt dann nur über Bluetooth und ist sehr langsam.",
                    "WLAN an",
                    onOpenWifiSettings,
                    info = true,
                )
            }

            item { StatusCard(state, onDisconnect, onConfirmPin, onRejectPin) }

            item {
                SectionHeader("Zu senden") {
                    TextButton(onClick = onAddFiles) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Dateien hinzufügen")
                    }
                }
            }
            if (state.outgoing.isEmpty()) item {
                Text(
                    "Noch keine Dateien ausgewählt. Du kannst auch ohne Dateien verbinden und nur empfangen.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(state.outgoing, key = { "q-" + it.uri }) { file ->
                QueuedFileRow(file, onRemove = { onRemoveFile(file.uri) })
            }
            if (state.phase == Phase.CONNECTED && state.outgoing.isNotEmpty()) item {
                Button(onClick = onSend, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Jetzt senden")
                }
            }

            if (state.transfers.isNotEmpty()) {
                item {
                    SectionHeader("Übertragungen") {
                        TextButton(onClick = onClearFinished) { Text("Liste leeren") }
                    }
                }
                items(state.transfers.asReversed(), key = { it.key + it.direction }) { t ->
                    TransferRow(t, onOpenFile)
                }
            }
        }
    }
}

@Composable
private fun StatusCard(
    state: EngineState,
    onDisconnect: () -> Unit,
    onConfirmPin: () -> Unit,
    onRejectPin: () -> Unit,
) {
    val peerName = state.peerName
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (state.phase) {
                Phase.IDLE -> {
                    Text("📲", style = MaterialTheme.typography.displayMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Halte die Rückseite deines Handys an ein anderes Handy, auf dem TapShare geöffnet ist.",
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                Phase.SEARCHING, Phase.CONNECTING -> {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Verbinde mit ${peerName ?: "Gerät"} …",
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onDisconnect) { Text("Abbrechen") }
                }

                Phase.CONFIRM_PIN -> {
                    Text(
                        "Verbindung mit ${peerName ?: "Gerät"}",
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(12.dp))
                    PinDigits(state.pin ?: "----")
                    Spacer(Modifier.height(12.dp))
                    if (state.pinConfirmedLocally) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                            Text("Warte auf Bestätigung am anderen Handy …")
                        }
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onRejectPin) { Text("Abbrechen") }
                    } else {
                        Text(
                            "Zeigt das andere Handy denselben Code?",
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = onRejectPin) { Text("Abbrechen") }
                            Button(onClick = onConfirmPin) { Text("Code stimmt") }
                        }
                    }
                }

                Phase.CONNECTED -> {
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Verbunden mit ${peerName ?: "Gerät"}",
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Die Handys können jetzt auseinander genommen werden.",
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    state.pin?.let { pin ->
                        Text(
                            "Verbindungs-Code $pin",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    FilledTonalButton(onClick = onDisconnect) { Text("Trennen") }
                }
            }
        }
    }
}

@Composable
private fun PinDigits(pin: String) {
    Text(
        pin.toCharArray().joinToString(" "),
        style = MaterialTheme.typography.displayMedium,
        fontWeight = FontWeight.Bold,
        letterSpacing = 4.sp,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun Banner(
    text: String,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    info: Boolean = false,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (info) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.errorContainer
            },
        ),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (info) Icons.Default.Info else Icons.Default.Warning, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Text(text, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (action != null && onAction != null) {
                TextButton(onClick = onAction) { Text(action) }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, action: @Composable () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        action()
    }
}

@Composable
private fun QueuedFileRow(file: FileStore.LocalFile, onRemove: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    formatSize(file.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onRemove) {
                Icon(Icons.Default.Close, contentDescription = "Entfernen")
            }
        }
    }
}

@Composable
private fun TransferRow(t: Transfer, onOpenFile: (Uri) -> Unit) {
    val icon: ImageVector =
        if (t.direction == Direction.OUTGOING) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown
    val saved = t.savedUri
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .let { if (saved != null) it.clickable { onOpenFile(saved) } else it },
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = if (t.direction == Direction.OUTGOING) "Gesendet" else "Empfangen")
                Spacer(Modifier.width(8.dp))
                Text(t.name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(statusLabel(t), style = MaterialTheme.typography.labelMedium)
            }
            if (t.status == TransferStatus.IN_PROGRESS || t.status == TransferStatus.WAITING) {
                Spacer(Modifier.height(8.dp))
                val fraction = if (t.size > 0) (t.bytes.toFloat() / t.size).coerceIn(0f, 1f) else 0f
                if (t.status == TransferStatus.WAITING || t.size <= 0) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "${formatSize(t.bytes)} von ${formatSize(t.size)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun permissionNames(permissions: List<String>): List<String> = permissions.map {
    when (it) {
        Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION -> "Standort"
        else -> "Geräte in der Nähe"
    }
}.distinct()

private fun statusLabel(t: Transfer): String = when (t.status) {
    TransferStatus.WAITING -> if (t.direction == Direction.OUTGOING) "wartet auf Annahme" else "wartet"
    TransferStatus.IN_PROGRESS -> "läuft"
    TransferStatus.DONE -> if (t.direction == Direction.INCOMING) "gespeichert" else "gesendet"
    TransferStatus.FAILED -> "fehlgeschlagen"
    TransferStatus.DECLINED -> "abgelehnt"
}

@Composable
private fun formatSize(bytes: Long): String =
    if (bytes < 0) "Größe unbekannt" else Formatter.formatShortFileSize(LocalContext.current, bytes)

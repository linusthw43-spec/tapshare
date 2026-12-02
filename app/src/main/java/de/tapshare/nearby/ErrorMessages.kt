package de.tapshare.nearby

import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes

/** Turns technical failures into short German messages that say what to do next. */
object ErrorMessages {

    const val PEER_NOT_FOUND =
        "Das andere Handy wurde nicht gefunden. Prüfe dort: TapShare geöffnet, Bluetooth und WLAN an. " +
            "Dann die Handys noch einmal aneinanderhalten."

    const val PEER_NOT_READY =
        "Das andere Handy ist nicht bereit. Öffne dort TapShare, entsperre es und beachte die " +
            "Hinweise auf dem Bildschirm (NFC, Bluetooth, Berechtigungen)."

    const val NO_TAPSHARE_ON_PEER =
        "Kein TapShare-Gerät erkannt. Ist TapShare auf dem anderen Handy installiert und geöffnet?"

    const val BLUETOOTH_OFF =
        "Bluetooth ist ausgeschaltet. TapShare braucht Bluetooth, um das andere Handy zu finden."

    const val PERMISSION_MISSING =
        "TapShare fehlt die Berechtigung „Geräte in der Nähe“. Tippe oben auf „Berechtigung erteilen“."

    const val PIN_REJECTED =
        "Verbindung abgebrochen: Der Code wurde auf einem der Handys nicht bestätigt."

    const val PIN_TIMEOUT =
        "Der Code wurde nicht rechtzeitig bestätigt. Bitte die Handys noch einmal aneinanderhalten."

    const val CONNECTION_LOST =
        "Die Verbindung ist abgebrochen, bevor alles übertragen war. Haltet die Handys näher " +
            "zusammen und versucht es noch einmal."

    /** Deprecated alias STATUS_BLUETOOTH_ERROR has the same value. */
    private const val STATUS_RADIO_ERROR = 8007

    fun forException(e: Exception, action: String): String {
        val code = (e as? ApiException)?.statusCode
            ?: return "$action fehlgeschlagen. Bitte noch einmal versuchen."
        return forStatus(code, action)
    }

    fun forStatus(code: Int, action: String): String = when (code) {
        in MISSING_PERMISSION_CODES -> PERMISSION_MISSING

        STATUS_RADIO_ERROR ->
            "$action fehlgeschlagen: Bluetooth oder WLAN hat einen Fehler gemeldet. " +
                "Schalte Bluetooth kurz aus und wieder ein."

        ConnectionsStatusCodes.STATUS_CONNECTION_REJECTED -> PIN_REJECTED

        ConnectionsStatusCodes.STATUS_ENDPOINT_IO_ERROR,
        ConnectionsStatusCodes.STATUS_ENDPOINT_UNKNOWN,
        ConnectionsStatusCodes.STATUS_NOT_CONNECTED_TO_ENDPOINT ->
            "$action fehlgeschlagen: Das andere Handy ist nicht mehr erreichbar. " +
                "Haltet die Handys nah beieinander und versucht es noch einmal."

        ConnectionsStatusCodes.STATUS_ALREADY_CONNECTED_TO_ENDPOINT,
        ConnectionsStatusCodes.STATUS_ALREADY_HAVE_ACTIVE_STRATEGY,
        ConnectionsStatusCodes.STATUS_OUT_OF_ORDER_API_CALL ->
            "$action fehlgeschlagen: Eine alte Verbindung war noch aktiv. Bitte noch einmal versuchen."

        CommonStatusCodes.API_NOT_CONNECTED ->
            "$action fehlgeschlagen: Die Google Play-Dienste fehlen oder sind veraltet. " +
                "Bitte im Play Store aktualisieren."

        CommonStatusCodes.TIMEOUT ->
            "$action hat zu lange gedauert. Bitte noch einmal versuchen."

        else -> "$action fehlgeschlagen (${ConnectionsStatusCodes.getStatusCodeString(code)})."
    }

    /** ConnectionsStatusCodes.MISSING_PERMISSION_* live in this range. */
    private val MISSING_PERMISSION_CODES = 8030..8040
}

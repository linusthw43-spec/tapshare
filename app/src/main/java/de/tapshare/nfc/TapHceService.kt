package de.tapshare.nfc

import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import de.tapshare.TapShareApp

/**
 * Card side of the NFC handshake. While TapShare is open and the phone is *not* in reader
 * mode, the other phone can read us like a contactless card and exchange session tokens.
 *
 * Android calls [processCommandApdu] on the main thread.
 */
class TapHceService : HostApduService() {

    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray {
        val apdu = commandApdu ?: return HandshakeProtocol.SW_INS_NOT_SUPPORTED
        val engine = (application as TapShareApp).engine

        return when {
            HandshakeProtocol.isSelectCommand(apdu) -> {
                if (!engine.isReadyForHandshake) return HandshakeProtocol.SW_NOT_READY
                // Bluetooth off / permission missing: tell the other phone we are not ready
                // and show the reason here.
                engine.localProblem?.let { problem ->
                    engine.reportHandshakeProblem(problem)
                    return HandshakeProtocol.SW_NOT_READY
                }
                engine.onCardSelected()
                HandshakeProtocol.SW_OK
            }

            HandshakeProtocol.isExchangeCommand(apdu) -> {
                if (!engine.isReadyForHandshake) return HandshakeProtocol.SW_NOT_READY
                val peer = HandshakeProtocol.parseExchangeCommand(apdu)
                    ?: return HandshakeProtocol.SW_WRONG_DATA
                engine.onHandshake(peer)
                HandshakeProtocol.exchangeResponse(engine.localPeerInfo)
            }

            else -> HandshakeProtocol.SW_INS_NOT_SUPPORTED
        }
    }

    override fun onDeactivated(reason: Int) {
        // Nothing to clean up: the Nearby connection is driven by the engine.
    }
}

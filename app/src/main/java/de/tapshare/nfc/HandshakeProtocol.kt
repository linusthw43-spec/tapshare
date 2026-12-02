package de.tapshare.nfc

/**
 * Tiny APDU protocol used during the NFC contact.
 *
 * One phone is in NFC reader mode, the other one answers via host card emulation
 * ([TapHceService]). The reader sends:
 *
 * 1. `SELECT AID F0 'TAPSHARE'`          -> `90 00`
 * 2. `80 10 00 00 Lc [ver][token][name]` -> `[ver][token][name] 90 00`
 *
 * Afterwards both phones know each other's session token and device name. The token is
 * used to find the right endpoint in Google Nearby Connections.
 */
object HandshakeProtocol {

    /** Proprietary AID: 0xF0 followed by "TAPSHARE" in ASCII. Must match res/xml/apduservice.xml. */
    val AID: ByteArray = hexToBytes("F05441505348415245")

    const val VERSION: Byte = 1
    const val TOKEN_SIZE = 8
    private const val MAX_NAME_BYTES = 64

    private const val CLA_PROPRIETARY: Byte = 0x80.toByte()
    private const val INS_EXCHANGE: Byte = 0x10
    private const val INS_SELECT: Byte = 0xA4.toByte()

    val SW_OK = byteArrayOf(0x90.toByte(), 0x00)
    /** Conditions of use not satisfied: TapShare is not open on this phone. */
    val SW_NOT_READY = byteArrayOf(0x69, 0x85.toByte())
    val SW_WRONG_DATA = byteArrayOf(0x6A, 0x80.toByte())
    val SW_INS_NOT_SUPPORTED = byteArrayOf(0x6D, 0x00)

    fun selectApdu(): ByteArray =
        byteArrayOf(0x00, INS_SELECT, 0x04, 0x00, AID.size.toByte()) + AID + byteArrayOf(0x00)

    fun exchangeApdu(local: PeerInfo): ByteArray {
        val data = encodePeer(local)
        return byteArrayOf(CLA_PROPRIETARY, INS_EXCHANGE, 0x00, 0x00, data.size.toByte()) +
            data + byteArrayOf(0x00)
    }

    fun isOk(response: ByteArray?): Boolean =
        response != null && response.size >= 2 &&
            response[response.size - 2] == SW_OK[0] && response[response.size - 1] == SW_OK[1]

    fun isNotReady(response: ByteArray?): Boolean =
        response != null && response.size >= 2 &&
            response[response.size - 2] == SW_NOT_READY[0] && response[response.size - 1] == SW_NOT_READY[1]

    /** Parses the answer to [exchangeApdu]. */
    fun parseExchangeResponse(response: ByteArray?): PeerInfo? {
        if (response == null || !isOk(response)) return null
        return decodePeer(response.copyOfRange(0, response.size - 2))
    }

    fun isSelectCommand(apdu: ByteArray): Boolean {
        if (apdu.size < 5 + AID.size) return false
        if (apdu[1] != INS_SELECT || apdu[2] != 0x04.toByte()) return false
        val lc = apdu[4].toInt() and 0xFF
        if (lc != AID.size) return false
        return apdu.copyOfRange(5, 5 + lc).contentEquals(AID)
    }

    fun isExchangeCommand(apdu: ByteArray): Boolean =
        apdu.size >= 5 && apdu[0] == CLA_PROPRIETARY && apdu[1] == INS_EXCHANGE

    /** Extracts the peer data from an [exchangeApdu] command. */
    fun parseExchangeCommand(apdu: ByteArray): PeerInfo? {
        if (!isExchangeCommand(apdu)) return null
        val lc = apdu[4].toInt() and 0xFF
        if (apdu.size < 5 + lc) return null
        return decodePeer(apdu.copyOfRange(5, 5 + lc))
    }

    fun exchangeResponse(local: PeerInfo): ByteArray = encodePeer(local) + SW_OK

    private fun encodePeer(peer: PeerInfo): ByteArray {
        require(peer.token.size == TOKEN_SIZE) { "token must be $TOKEN_SIZE bytes" }
        return byteArrayOf(VERSION) + peer.token + truncateUtf8(peer.name, MAX_NAME_BYTES)
    }

    private fun decodePeer(data: ByteArray): PeerInfo? {
        if (data.size < 1 + TOKEN_SIZE) return null
        if (data[0] != VERSION) return null
        val token = data.copyOfRange(1, 1 + TOKEN_SIZE)
        val name = data.copyOfRange(1 + TOKEN_SIZE, data.size).toString(Charsets.UTF_8)
        return PeerInfo(token, name.ifBlank { "Unbekanntes Gerät" })
    }

    private fun truncateUtf8(text: String, maxBytes: Int): ByteArray {
        val sb = StringBuilder()
        var size = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val chars = String(Character.toChars(cp))
            val bytes = chars.toByteArray(Charsets.UTF_8).size
            if (size + bytes > maxBytes) break
            sb.append(chars)
            size += bytes
            i += Character.charCount(cp)
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i -> hex.substring(2 * i, 2 * i + 2).toInt(16).toByte() }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}

/** What the two phones tell each other over NFC. */
class PeerInfo(val token: ByteArray, val name: String) {
    val tokenHex: String get() = HandshakeProtocol.bytesToHex(token)
}

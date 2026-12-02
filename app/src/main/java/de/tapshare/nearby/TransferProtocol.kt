package de.tapshare.nearby

import org.json.JSONArray
import org.json.JSONObject

/** Metadata of a file that is offered to the other phone. */
data class FileMeta(
    val id: Int,
    val name: String,
    val size: Long,
    val mime: String?,
)

/**
 * Control messages exchanged as Nearby BYTES payloads.
 *
 * Flow per batch: sender -> [Offer]; receiver -> [Reply]; sender -> [FileHeader] followed by
 * the FILE payload for every accepted file.
 */
sealed interface ControlMessage {
    data class Offer(val files: List<FileMeta>) : ControlMessage
    data class Reply(val accepted: List<Int>, val declined: List<Int>) : ControlMessage
    data class FileHeader(val fileId: Int, val payloadId: Long) : ControlMessage
}

object TransferProtocol {

    fun encode(message: ControlMessage): ByteArray {
        val json = JSONObject()
        when (message) {
            is ControlMessage.Offer -> {
                json.put("t", "offer")
                val files = JSONArray()
                message.files.forEach { f ->
                    files.put(
                        JSONObject()
                            .put("id", f.id)
                            .put("name", f.name)
                            .put("size", f.size)
                            .put("mime", f.mime ?: JSONObject.NULL)
                    )
                }
                json.put("files", files)
            }

            is ControlMessage.Reply -> {
                json.put("t", "reply")
                json.put("accept", JSONArray(message.accepted))
                json.put("decline", JSONArray(message.declined))
            }

            is ControlMessage.FileHeader -> {
                json.put("t", "file")
                json.put("id", message.fileId)
                json.put("payload", message.payloadId)
            }
        }
        return json.toString().toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): ControlMessage? = try {
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        when (json.getString("t")) {
            "offer" -> {
                val arr = json.getJSONArray("files")
                ControlMessage.Offer(
                    List(arr.length()) { i ->
                        val f = arr.getJSONObject(i)
                        FileMeta(
                            id = f.getInt("id"),
                            name = sanitizeFileName(f.getString("name")),
                            size = f.optLong("size", -1L),
                            mime = if (f.isNull("mime")) null else f.optString("mime"),
                        )
                    }
                )
            }

            "reply" -> ControlMessage.Reply(
                accepted = json.optJSONArray("accept").toIntList(),
                declined = json.optJSONArray("decline").toIntList(),
            )

            "file" -> ControlMessage.FileHeader(json.getInt("id"), json.getLong("payload"))
            else -> null
        }
    } catch (e: Exception) {
        null
    }

    /** The name comes from the other phone, so never trust it as a path. */
    fun sanitizeFileName(name: String): String {
        val cleaned = name.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001f:*?\"<>|]"), "_")
            .trim()
            .trimStart('.')
        return cleaned.take(120).ifBlank { "datei" }
    }

    private fun JSONArray?.toIntList(): List<Int> =
        if (this == null) emptyList() else List(length()) { getInt(it) }
}

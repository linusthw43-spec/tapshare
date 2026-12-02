package de.tapshare.nearby

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.IOException

/** Reads metadata of files to send and stores received files in Downloads/TapShare. */
class FileStore(private val context: Context) {

    data class LocalFile(val uri: Uri, val name: String, val size: Long, val mime: String?)

    fun describe(uri: Uri): LocalFile {
        var name: String? = null
        var size = -1L
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null, null, null
        )?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !c.isNull(nameIdx)) name = c.getString(nameIdx)
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
            }
        }
        return LocalFile(
            uri = uri,
            name = name ?: uri.lastPathSegment ?: "datei",
            size = size,
            mime = context.contentResolver.getType(uri),
        )
    }

    /**
     * Copies a file that Nearby received into the public Downloads/TapShare folder and deletes
     * Nearby's temporary copy. Returns the MediaStore Uri of the saved file.
     */
    @Throws(IOException::class)
    fun saveToDownloads(received: Uri, meta: FileMeta): Uri {
        val resolver = context.contentResolver
        val mime = meta.mime
            ?: MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(meta.name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, meta.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/TapShare")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Konnte Datei in Downloads nicht anlegen")

        try {
            resolver.openInputStream(received).use { input ->
                resolver.openOutputStream(target).use { output ->
                    if (input == null || output == null) throw IOException("Stream nicht verfügbar")
                    input.copyTo(output)
                }
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(target, values, null, null)
        } catch (e: Exception) {
            resolver.delete(target, null, null)
            throw if (e is IOException) e else IOException(e)
        } finally {
            runCatching { resolver.delete(received, null, null) }
        }
        return target
    }

    /** Deletes Nearby's temporary copy of a file the user did not want. */
    fun discard(received: Uri) {
        runCatching { context.contentResolver.delete(received, null, null) }
    }
}

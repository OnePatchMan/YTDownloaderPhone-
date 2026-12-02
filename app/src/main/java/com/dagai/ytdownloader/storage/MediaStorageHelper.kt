package com.dagai.ytdownloader.storage

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.net.toUri
import com.dagai.ytdownloader.model.MediaFormat
import java.io.File

data class SavedMediaResult(
    val uri: Uri,
    val displayPath: String
)

/**
 * Exports a downloaded staging file into public `Downloads/YTDownloader` so it remains accessible
 * after uninstalling or clearing cache and appears immediately in system file/media apps.
 */
object MediaStorageHelper {
    private const val SUBFOLDER = "YTDownloader"

    fun saveToPublicDownloads(
        context: Context,
        sourceFile: File,
        format: MediaFormat
    ): SavedMediaResult {
        val mimeType = when (format) {
            MediaFormat.MP3 -> "audio/mpeg"
            MediaFormat.MP4 -> "video/mp4"
        }
        val fileName = sourceFile.name

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$SUBFOLDER"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }

            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val itemUri = resolver.insert(collection, values)
                ?: throw IllegalStateException("Не удалось создать запись в MediaStore Downloads")

            try {
                resolver.openOutputStream(itemUri)?.use { out ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                } ?: throw IllegalStateException("Не удалось открыть поток записи для $itemUri")

                val publishValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(itemUri, publishValues, null, null)
                return SavedMediaResult(
                    uri = itemUri,
                    displayPath = "Download/$SUBFOLDER/$fileName"
                )
            } catch (t: Throwable) {
                resolver.delete(itemUri, null, null)
                throw t
            }
        } else {
            @Suppress("DEPRECATION")
            val downloadsDir = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS
            )
            val targetDir = File(downloadsDir, SUBFOLDER).apply { mkdirs() }
            val destFile = resolveUniqueFile(targetDir, fileName)
            sourceFile.inputStream().use { input ->
                destFile.outputStream().use { out ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            }
            MediaScannerConnection.scanFile(
                context,
                arrayOf(destFile.absolutePath),
                arrayOf(mimeType),
                null
            )
            return SavedMediaResult(
                uri = destFile.toUri(),
                displayPath = "Download/$SUBFOLDER/${destFile.name}"
            )
        }
    }

    private fun resolveUniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate

        val dotIndex = name.lastIndexOf('.')
        val base = if (dotIndex > 0) name.substring(0, dotIndex) else name
        val ext = if (dotIndex > 0) name.substring(dotIndex) else ""

        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($counter)$ext")
            counter++
        }
        return candidate
    }
}

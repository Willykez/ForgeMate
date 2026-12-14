package dev.graft.app.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Saves a file where you can find it: the phone's Download/RepoMaster folder. */
object DownloadSaver {
    /** Returns where the file was saved, for showing to the user. Throws if it could not be written. */
    suspend fun save(context: Context, fileName: String, mime: String, bytes: ByteArray): String =
        withContext(Dispatchers.IO) {
            val safe = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safe)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/RepoMaster")
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Couldn't create the file")
                try {
                    resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Couldn't write the file")
                } catch (e: Exception) {
                    resolver.delete(uri, null, null)
                    throw e
                }
                "Download/RepoMaster/$safe"
            } else {
                // Android 9 and older can't write to the shared Download folder without extra permission.
                val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
                File(dir, safe).also { it.writeBytes(bytes) }.absolutePath
            }
        }
}

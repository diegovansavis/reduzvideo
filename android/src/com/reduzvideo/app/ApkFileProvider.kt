package com.reduzvideo.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/** FileProvider simples (sem AndroidX): compartilha o APK de atualização e
 *  o vídeo pronto, ambos no cache interno, via URI content:// temporária. */
class ApkFileProvider : ContentProvider() {
    private fun fileForUri(uri: Uri): File? {
        val path = uri.path ?: return null // /cache/updates/ReduzVideo.apk
        if (!path.startsWith("/cache/")) return null
        val ctx = context ?: return null
        val f = File(ctx.cacheDir, path.substring("/cache/".length))
        return try {
            if (f.canonicalPath.startsWith(ctx.cacheDir.canonicalPath)) f else null
        } catch (e: Exception) { null }
    }

    override fun onCreate(): Boolean = true

    @Throws(FileNotFoundException::class)
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val f = fileForUri(uri)
        if (f == null || !f.exists()) throw FileNotFoundException(uri.toString())
        val m = if (mode.contains("w"))
            ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or
                ParcelFileDescriptor.MODE_TRUNCATE
        else ParcelFileDescriptor.MODE_READ_ONLY
        return ParcelFileDescriptor.open(f, m)
    }

    override fun getType(uri: Uri): String {
        val p = (uri.path ?: "").lowercase()
        return when {
            p.endsWith(".apk") -> "application/vnd.android.package-archive"
            p.endsWith(".mp4") -> "video/mp4"
            p.endsWith(".mov") -> "video/quicktime"
            p.endsWith(".m4v") -> "video/x-m4v"
            p.endsWith(".webm") -> "video/webm"
            p.endsWith(".mkv") -> "video/x-matroska"
            p.endsWith(".3gp") -> "video/3gpp"
            else -> "application/octet-stream"
        }
    }

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<out String>?): Int = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int = 0

    companion object {
        const val AUTHORITY = "com.reduzvideo.app.fileprovider"

        fun uriForFile(context: Context, file: File): Uri {
            val cache = context.cacheDir.absolutePath
            val path = file.absolutePath
            val rel = if (path.startsWith(cache)) path.substring(cache.length)
                      else "/" + file.name
            return Uri.Builder().scheme("content").authority(AUTHORITY)
                .path("/cache$rel").build()
        }
    }
}

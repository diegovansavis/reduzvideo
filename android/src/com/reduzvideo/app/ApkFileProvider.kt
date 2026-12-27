package com.reduzvideo.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.provider.OpenableColumns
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
            val root = ctx.cacheDir.canonicalPath
            if (f.canonicalPath == root || f.canonicalPath.startsWith(root + File.separator)) f else null
        } catch (e: Exception) { null }
    }

    override fun onCreate(): Boolean = true

    @Throws(FileNotFoundException::class)
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val f = fileForUri(uri)
        if (f == null || !f.exists()) throw FileNotFoundException(uri.toString())
        // Só leitura: ninguém precisa escrever no cache do app.
        if (mode.contains("w") || mode.contains("+")) throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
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

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor {
        val cols = p ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cur = MatrixCursor(cols)
        val f = fileForUri(u)
        if (f != null && f.exists()) {
            cur.addRow(cols.map { col ->
                when (col) {
                    OpenableColumns.DISPLAY_NAME -> f.name
                    OpenableColumns.SIZE -> f.length()
                    else -> null
                }
            }.toTypedArray())
        }
        return cur
    }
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

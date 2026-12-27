package com.reduzvideo.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Log de erros discreto, local e copiável. Sem dado pessoal. */
object AppLog {
    private val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US)

    fun log(ctx: Context, where: String, e: Throwable?) {
        try {
            val f = File(ctx.filesDir, "log.txt")
            val msg = e?.let { "${it.javaClass.simpleName}: ${it.message}\n${it.stackTraceToString().take(1500)}" }
                ?: "(sem exceção)"
            // Mesmo erro repetido (ex.: sem internet a cada checagem) entra
            // uma vez só, para o log não virar spam da mesma linha.
            val head = "$where -> ${msg.lineSequence().firstOrNull() ?: ""}"
            if (f.exists() && f.readText().contains(head)) return
            f.appendText("[${fmt.format(Date())}] $where -> $msg\n\n")
            if (f.length() > 200_000) {
                val lines = f.readLines()
                f.writeText(lines.takeLast(300).joinToString("\n"))
            }
        } catch (ignored: Exception) {}
    }

    /** Instalou ou atualizou: log nasce limpo na versão nova. */
    fun clearIfUpdated(ctx: Context) {
        try {
            val code = UpdateChecker.installedCode(ctx)
            val prefs = ctx.getSharedPreferences("reduzvideo_ui", Context.MODE_PRIVATE)
            if (prefs.getInt("logVersionCode", -1) != code) {
                File(ctx.filesDir, "log.txt").delete()
                prefs.edit().putInt("logVersionCode", code).apply()
            }
        } catch (ignored: Exception) {}
    }

    fun read(ctx: Context): String {
        val f = File(ctx.filesDir, "log.txt")
        return if (f.exists()) f.readText().ifEmpty { "(log vazio)" } else "(log vazio)"
    }

    fun copy(ctx: Context) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("log", read(ctx)))
    }
}

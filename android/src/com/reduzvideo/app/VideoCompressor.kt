package com.reduzvideo.app

import android.content.Context
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

/**
 * Comprime vídeo chamando o ffmpeg embutido como biblioteca nativa
 * (lib/arm64-v8a|x86_64/libffmpeg.so): H.264 com libx264, teto de 720p no
 * lado maior, CRF agressivo e áudio copiado sem perder qualidade. O ffmpeg
 * resolve sozinho rotação, proporção e formatos. Roda numa thread.
 */
class VideoCompressor(private val ctx: Context) {

    interface Listener {
        fun onProgress(pct: Int)
        fun onDone(outFile: File, inBytes: Long, outBytes: Long)
        fun onError(msg: String)
    }

    /** O ffmpeg mora em nativeLibraryDir: único lugar de onde o Android
     *  deixa executar binário (filesDir é bloqueado desde o Android 10). */
    private fun ffmpegBin(): File {
        val nd = File(ctx.applicationInfo.nativeLibraryDir)
        val bin = File(nd, "libffmpeg.so")
        if (!bin.exists() || !File(nd, "libc++_shared.so").exists()) {
            throw IllegalStateException("ffmpeg não encontrado em $nd")
        }
        return bin
    }

    fun run(input: File, output: File, listener: Listener) {
        try {
            val bin = ffmpegBin()
            val vf = "scale=1280:1280:force_original_aspect_ratio=decrease," +
                "scale=trunc(iw/2)*2:trunc(ih/2)*2"
            val baseArgs = mutableListOf(
                "-hide_banner", "-nostdin", "-y",
                "-i", input.absolutePath,
                "-map", "0:v:0", "-map", "0:a:0?",
                "-vf", vf,
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "30",
                "-movflags", "+faststart"
            )
            // Vídeo libx264 CRF30; áudio re-encode AAC 128k (o copy manteria
            // bitrate alto tipo 264k e comeria a economia toda).
            val code = runFfmpeg(
                bin,
                baseArgs + listOf("-c:a", "aac", "-b:a", "128k", output.absolutePath),
                listener
            )
            if (code != 0 || !output.exists() || output.length() <= 0) {
                listener.onError("Não consegui comprimir esse vídeo.")
                return
            }
            listener.onDone(output, input.length(), output.length())
        } catch (e: Exception) {
            AppLog.log(ctx, "compress", e)
            listener.onError(friendly(e))
        }
    }

    /** Roda o ffmpeg lendo a saída: pega Duração e time= pro progresso. */
    private fun runFfmpeg(bin: File, args: List<String>, listener: Listener): Int {
        val pb = ProcessBuilder(listOf(bin.absolutePath) + args)
        pb.redirectErrorStream(true)
        pb.environment()["LD_LIBRARY_PATH"] = bin.parent ?: ctx.filesDir.absolutePath
        val p = pb.start()
        var totalUs = -1L
        var lastPct = -1
        BufferedReader(InputStreamReader(p.inputStream)).use { r ->
            var line: String?
            val durRe = Regex("""Duration: (\d+):(\d+):([\d.]+)""")
            val timeRe = Regex("""time=(\d+):(\d+):([\d.]+)""")
            while (r.readLine().also { line = it } != null) {
                val l = line!!
                if (totalUs < 0) {
                    durRe.find(l)?.let { m ->
                        totalUs = (m.groupValues[1].toLong() * 3600 +
                            m.groupValues[2].toLong() * 60 +
                            (m.groupValues[3].toDouble() * 1000).toLong()) * 1000
                    }
                }
                if (totalUs > 0) {
                    timeRe.find(l)?.let { m ->
                        val tUs = (m.groupValues[1].toLong() * 3600 +
                            m.groupValues[2].toLong() * 60 +
                            (m.groupValues[3].toDouble() * 1000).toLong()) * 1000
                        val pct = (tUs * 100 / totalUs).toInt().coerceIn(0, 99)
                        if (pct != lastPct) { lastPct = pct; listener.onProgress(pct) }
                    }
                }
            }
        }
        return p.waitFor()
    }

    private fun friendly(e: Exception): String = when {
        e is java.io.IOException -> "Não consegui ler esse vídeo."
        else -> "Falha ao comprimir: ${e.message ?: e.javaClass.simpleName}"
    }
}

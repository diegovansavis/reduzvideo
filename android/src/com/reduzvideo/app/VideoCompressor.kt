package com.reduzvideo.app

import android.content.Context
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

/**
 * Comprime vídeo chamando o ffmpeg embutido como biblioteca nativa
 * (lib/arm64-v8a|x86_64/libffmpeg.so): H.264 com libx264, teto de 720p no
 * lado maior (nunca amplia vídeo pequeno), CRF agressivo e áudio AAC. O ffmpeg
 * resolve sozinho rotação, proporção e formatos. Roda numa thread.
 */
class VideoCompressor(private val ctx: Context) {

    @Volatile private var process: Process? = null
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
        try { process?.destroy() } catch (ignored: Exception) {}
    }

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
            throw IllegalStateException(
                "Este celular não é suportado pelo ReduzVídeo " +
                "(${android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "arquitetura desconhecida"})."
            )
        }
        return bin
    }

    fun run(input: File, output: File, listener: Listener) {
        try {
            val bin = ffmpegBin()
            // min(1280,iw): teto de 720p no lado maior SEM ampliar vídeo
            // que já é pequeno (ampliar só pesava o arquivo).
            val vf = "scale='min(1280,iw)':'min(1280,ih)':force_original_aspect_ratio=decrease," +
                "scale=trunc(iw/2)*2:trunc(ih/2)*2,setsar=1"
            val baseArgs = mutableListOf(
                "-hide_banner", "-nostdin", "-y",
                "-i", input.absolutePath,
                "-map", "0:v:0", "-map", "0:a:0?",
                "-vf", vf,
                // yuv420p: vídeo 10-bit/HDR sai em formato que qualquer
                // celular e o WhatsApp abrem (High10 não abria em vários).
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "30",
                "-pix_fmt", "yuv420p",
                "-map_metadata", "-1",
                "-movflags", "+faststart"
            )
            // Vídeo libx264 CRF30; áudio re-encode AAC 128k (o copy manteria
            // bitrate alto tipo 264k e comeria a economia toda).
            val code = runFfmpeg(
                bin,
                baseArgs + listOf("-c:a", "aac", "-b:a", "128k", output.absolutePath),
                listener
            )
            if (cancelled) {
                if (output.exists()) output.delete()
                listener.onError("Compressão cancelada.")
                return
            }
            if (code != 0 || !output.exists() || output.length() <= 0) {
                if (output.exists()) output.delete()
                AppLog.log(ctx, "ffmpeg", Exception("código $code\n$lastFfmpegTail"))
                listener.onError("Não consegui comprimir esse vídeo.")
                return
            }
            listener.onDone(output, input.length(), output.length())
        } catch (e: Exception) {
            AppLog.log(ctx, "compress", e)
            listener.onError(friendly(e))
        }
    }

    @Volatile private var lastFfmpegTail = ""

    /** Roda o ffmpeg lendo a saída: pega Duração e time= pro progresso. */
    private fun runFfmpeg(bin: File, args: List<String>, listener: Listener): Int {
        val pb = ProcessBuilder(listOf(bin.absolutePath) + args)
        pb.redirectErrorStream(true)
        pb.environment()["LD_LIBRARY_PATH"] = bin.parent ?: ctx.filesDir.absolutePath
        val p = pb.start()
        process = p
        val tail = java.util.ArrayDeque<String>()
        var totalUs = -1L
        var lastPct = -1
        BufferedReader(InputStreamReader(p.inputStream)).use { r ->
            var line: String?
            val durRe = Regex("""Duration: (\d+):(\d+):([\d.]+)""")
            val timeRe = Regex("""time=(\d+):(\d+):([\d.]+)""")
            while (r.readLine().also { line = it } != null) {
                val l = line!!
                tail.addLast(l)
                while (tail.size > 15) tail.removeFirst()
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
        val code = p.waitFor()
        process = null
        lastFfmpegTail = tail.joinToString("\n")
        return code
    }

    private fun friendly(e: Exception): String = when {
        e is java.io.IOException -> "Não consegui ler esse vídeo."
        else -> "Falha ao comprimir: ${e.message ?: e.javaClass.simpleName}"
    }
}

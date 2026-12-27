package com.reduzvideo.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.app.NotificationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import kotlin.concurrent.thread

class MainActivity : Activity() {

    // Paleta executiva: grafite profundo + verde-água como único acento.
    private val BG = Color.parseColor("#0B1117")
    private val CARD = Color.parseColor("#141D27")
    private val CARD_LINE = Color.parseColor("#26313F")
    private val ACCENT = Color.parseColor("#2DD4BF")
    private val ACCENT_TEXT = Color.parseColor("#052E2A")
    private val TEXT = Color.parseColor("#E9F0F4")
    private val SUB = Color.parseColor("#8FA1AD")

    private lateinit var root: LinearLayout
    private lateinit var videoInfo: TextView
    private lateinit var estInfo: TextView
    private lateinit var pickBtn: TextView
    private lateinit var compressBtn: TextView
    private lateinit var cancelBtn: TextView
    private lateinit var progress: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var resultCard: LinearLayout
    private lateinit var resultText: TextView

    private var pickedFile: File? = null
    private var pickedName = ""
    private var pickedSize = 0L
    private var outputFile: File? = null
    private var compressing = false
    private var loading = false
    private var compressor: VideoCompressor? = null
    private var pendingUpdateApk: File? = null
    private var updateDialogShowing = false
    private var lastUpdateCheckMs = 0L

    // Com o app aberto, confere versão nova a cada minuto (sem notificação fixa).
    private val updateHandler = Handler(Looper.getMainLooper())
    private val updateTick = object : Runnable {
        override fun run() {
            checkUpdate(false)
            updateHandler.postDelayed(this, 60_000)
        }
    }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        AppLog.clearIfUpdated(this)
        // Some com a notificação fixa "Verificando atualizações" da versão 1.0.
        try {
            getSystemService(NotificationManager::class.java)
                ?.cancel(UpdateChecker.ID_OLD_FOREGROUND)
        } catch (ignored: Exception) {}
        UpdateChecker.schedule(this)
        buildUi()
        if (!showTutorialIfFirstTime()) askPermissions()
        checkUpdate(intent.getBooleanExtra("showUpdate", false))
    }

    // ---------- interface ----------

    private fun buildUi() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(20), dp(24), dp(20), dp(20))
        }
        val scroll = ScrollView(this).apply { isFillViewport = true }
        scroll.addView(root)
        setContentView(scroll)

        root.addView(TextView(this).apply {
            text = "ReduzVídeo"
            textSize = 26f; setTextColor(TEXT); setTypeface(typeface, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Vídeo menor, quase igual."
            textSize = 14f; setTextColor(SUB)
            setPadding(0, dp(4), 0, dp(20))
        })

        // Cartão 1: escolher vídeo.
        val c1 = card()
        c1.addView(label("1 · Escolha o vídeo"))
        videoInfo = TextView(this).apply {
            text = "Nenhum vídeo escolhido ainda."
            textSize = 15f; setTextColor(SUB)
            setPadding(0, dp(10), 0, dp(14))
        }
        c1.addView(videoInfo)
        pickBtn = pillButton("Escolher vídeo") { pickVideo() }
        c1.addView(pickBtn)
        root.addView(c1)

        // Cartão 2: comprimir.
        val c2 = card()
        c2.addView(label("2 · Comprimir"))
        estInfo = TextView(this).apply {
            text = "Sai em 720p com som mantido. Fica bem menor."
            textSize = 14f; setTextColor(SUB)
            setPadding(0, dp(10), 0, dp(14))
        }
        c2.addView(estInfo)
        compressBtn = pillButton("Comprimir agora", enabled = false) { startCompress() }
        c2.addView(compressBtn)
        cancelBtn = pillButton("Cancelar", accent = false) { compressor?.cancel() }
        cancelBtn.visibility = View.GONE
        c2.addView(cancelBtn)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(ACCENT)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(12) }
        }
        c2.addView(progress)
        statusText = TextView(this).apply {
            text = ""
            textSize = 14f; setTextColor(SUB)
            setPadding(0, dp(10), 0, 0)
        }
        c2.addView(statusText)
        root.addView(c2)

        // Cartão 3: resultado (aparece depois de comprimir).
        resultCard = card()
        resultCard.addView(label("3 · Pronto"))
        resultText = TextView(this).apply {
            textSize = 16f; setTextColor(TEXT)
            setPadding(0, dp(10), 0, dp(14))
        }
        resultCard.addView(resultText)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(pillButton("Salvar", accent = true, weight = 1f) { saveOutput() })
        row.addView(pillButton("Compartilhar", accent = false, weight = 1f) { shareOutput() })
        resultCard.addView(row)
        resultCard.addView(pillButton("Escolher outro", accent = false) { pickVideo() })
        resultCard.visibility = View.GONE
        root.addView(resultCard)

        // Rodapé discreto: log copiável.
        root.addView(TextView(this).apply {
            text = "Log de erros"
            textSize = 13f; setTextColor(SUB); gravity = Gravity.CENTER
            setPadding(0, dp(22), 0, 0)
            setOnClickListener { showLog() }
        })
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(CARD); cornerRadius = dp(18).toFloat()
            setStroke(dp(1), CARD_LINE)
        }
        setPadding(dp(20), dp(18), dp(20), dp(18))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(16)
        }
    }

    private fun label(t: String) = TextView(this).apply {
        text = t.uppercase()
        textSize = 12f; setTextColor(ACCENT); setTypeface(typeface, Typeface.BOLD)
        letterSpacing = 0.12f
    }

    private fun pillButton(
        text: String, accent: Boolean = true, enabled: Boolean = true,
        weight: Float = 0f, onClick: () -> Unit
    ): TextView {
        val bg = GradientDrawable().apply {
            setColor(if (accent) ACCENT else Color.parseColor("#22303C"))
            cornerRadius = dp(26).toFloat()
        }
        val tv = TextView(this).apply {
            this.text = text
            textSize = 16f
            setTextColor(if (accent) ACCENT_TEXT else TEXT)
            if (!accent) setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dp(56)
            setPadding(dp(20), 0, dp(20), 0)
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.45f
            this.background = RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF), bg, bg
            )
            layoutParams = LinearLayout.LayoutParams(
                if (weight > 0) 0 else -1,
                -2
            ).apply {
                if (weight > 0) { this.weight = weight; width = 0 }
                topMargin = dp(10)
            }
            setOnClickListener { if (isEnabled) onClick() }
        }
        return tv
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun fmtSize(b: Long): String = when {
        b >= 1_000_000 -> "%.1f MB".format(b / 1_000_000.0)
        b >= 1_000 -> "%.0f KB".format(b / 1_000.0)
        else -> "$b B"
    }

    // ---------- escolher vídeo ----------

    private fun pickVideo() {
        if (compressing || loading) return
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "video/*"
        startActivityForResult(i, REQ_PICK)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        when (requestCode) {
            REQ_PICK -> loadPicked(data.data!!)
            REQ_SAVE -> savePickedTo(data.data!!)
        }
    }

    private fun loadPicked(uri: Uri) {
        if (loading || compressing) return
        loading = true
        pickBtn.alpha = 0.45f; pickBtn.isEnabled = false
        compressBtn.alpha = 0.45f; compressBtn.isEnabled = false
        statusText.text = "Abrindo vídeo…"
        thread {
            try {
                var name = "video.mp4"
                var size = 0L
                contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sidx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (c.moveToFirst()) {
                        if (idx >= 0) name = c.getString(idx) ?: name
                        if (sidx >= 0 && !c.isNull(sidx)) size = c.getLong(sidx)
                    }
                }
                // Espaço: cópia do original + resultado precisam caber.
                if (size > 0 && cacheDir.usableSpace < size + size / 2) {
                    runOnUiThread {
                        loading = false
                        pickBtn.alpha = 1f; pickBtn.isEnabled = true
                        statusText.text = "Sem espaço livre no celular para esse vídeo."
                        Toast.makeText(this, "Sem espaço livre no celular.", Toast.LENGTH_LONG).show()
                    }
                    return@thread
                }
                val dir = File(cacheDir, "work"); dir.mkdirs()
                // Limpa trabalho anterior para o cache não crescer sem parar.
                dir.listFiles()?.forEach { it.delete() }
                val rawExt = if (name.contains('.')) name.substringAfterLast('.') else "mp4"
                val ext = rawExt.lowercase().filter { it.isLetterOrDigit() }
                    .take(5).ifEmpty { "mp4" }
                val f = File(dir, "input.$ext")
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(f).use { out -> input.copyTo(out) }
                } ?: throw Exception("não consegui ler o vídeo")
                if (f.length() <= 0) throw Exception("vídeo vazio")
                if (size <= 0) size = f.length()

                var dims = ""
                var dur = ""
                var r: MediaMetadataRetriever? = null
                try {
                    r = MediaMetadataRetriever()
                    r.setDataSource(f.absolutePath)
                    val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    if (w != null && h != null) dims = "${w}×${h}"
                    if (d > 0) dur = " · " + fmtDur(d)
                } catch (ignored: Exception) {
                } finally {
                    try { r?.release() } catch (ignored: Exception) {}
                }
                val finalSize = size; val finalName = name
                runOnUiThread {
                    loading = false
                    pickedFile = f; pickedName = finalName; pickedSize = finalSize
                    outputFile = null
                    resultCard.visibility = View.GONE
                    videoInfo.text = "$finalName · ${fmtSize(finalSize)}${if (dims.isNotEmpty()) " · $dims" else ""}$dur"
                    videoInfo.setTextColor(TEXT)
                    estInfo.text = "Sai em até 720p com som mantido. Costuma ficar 60–90% menor."
                    pickBtn.alpha = 1f; pickBtn.isEnabled = true
                    compressBtn.alpha = 1f; compressBtn.isEnabled = true
                    statusText.text = ""
                    progress.visibility = View.GONE; progress.progress = 0
                }
            } catch (e: Exception) {
                AppLog.log(this, "pick", e)
                runOnUiThread {
                    loading = false
                    pickBtn.alpha = 1f; pickBtn.isEnabled = true
                    statusText.text = "Não consegui abrir esse vídeo."
                    Toast.makeText(this, "Não consegui abrir esse vídeo.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun fmtDur(ms: Long): String {
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }

    // ---------- comprimir ----------

    private fun startCompress() {
        val input = pickedFile ?: return
        if (compressing || loading) return
        if (!input.exists() || input.length() <= 0) {
            Toast.makeText(this, "Escolha o vídeo de novo.", Toast.LENGTH_LONG).show(); return
        }
        compressing = true
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val out = File(cacheDir, "work/result.mp4")
        if (out.exists()) out.delete()
        outputFile = out
        compressBtn.alpha = 0.45f; compressBtn.isEnabled = false
        pickBtn.alpha = 0.45f; pickBtn.isEnabled = false
        cancelBtn.visibility = View.VISIBLE
        progress.visibility = View.VISIBLE; progress.progress = 0
        statusText.text = "Comprimindo… 0%"
        resultCard.visibility = View.GONE

        thread {
            val comp = VideoCompressor(this)
            compressor = comp
            comp.run(input, out, object : VideoCompressor.Listener {
                override fun onProgress(pct: Int) {
                    runOnUiThread {
                        progress.progress = pct
                        statusText.text = "Comprimindo… $pct%"
                    }
                }
                override fun onDone(outFile: File, inBytes: Long, outBytes: Long) {
                    runOnUiThread {
                        compressing = false; compressor = null
                        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        progress.visibility = View.GONE
                        cancelBtn.visibility = View.GONE
                        pickBtn.alpha = 1f; pickBtn.isEnabled = true
                        compressBtn.alpha = 1f; compressBtn.isEnabled = true
                        if (outBytes >= inBytes) {
                            // Já estava leve: não fingir economia nem mostrar % negativa.
                            statusText.text = "Esse vídeo já está bem leve: " +
                                "${fmtSize(inBytes)} → ${fmtSize(outBytes)}. " +
                                "Melhor ficar com o original."
                            resultText.text = "${fmtSize(inBytes)} → ${fmtSize(outBytes)}\n" +
                                "Ficou igual ou maior. Use o original.\n" + pickedName
                        } else {
                            val pct = ((inBytes - outBytes) * 100 / inBytes.coerceAtLeast(1)).toInt()
                            statusText.text = "Pronto! ${fmtSize(inBytes)} → ${fmtSize(outBytes)} (−$pct%)"
                            resultText.text = "${fmtSize(inBytes)} → ${fmtSize(outBytes)} (−$pct%)\n" +
                                pickedName
                        }
                        resultCard.visibility = View.VISIBLE
                    }
                }
                override fun onError(msg: String) {
                    runOnUiThread {
                        compressing = false; compressor = null
                        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        progress.visibility = View.GONE
                        cancelBtn.visibility = View.GONE
                        pickBtn.alpha = 1f; pickBtn.isEnabled = true
                        statusText.text = msg
                        compressBtn.alpha = 1f; compressBtn.isEnabled = true
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                    }
                }
            })
        }
    }

    // ---------- salvar / compartilhar ----------

    private fun saveOutput() {
        val f = outputFile
        if (f == null || !f.exists() || f.length() <= 0) {
            Toast.makeText(this, "Comprima o vídeo de novo.", Toast.LENGTH_LONG).show(); return
        }
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "video/mp4"
        i.putExtra(Intent.EXTRA_TITLE, "ReduzVideo-${System.currentTimeMillis() / 1000}.mp4")
        startActivityForResult(i, REQ_SAVE)
    }

    private fun savePickedTo(uri: Uri) {
        val f = outputFile ?: return
        statusText.text = "Salvando…"
        thread {
            try {
                if (!f.exists() || f.length() <= 0) throw Exception("resultado sumiu")
                contentResolver.openOutputStream(uri)?.use { out ->
                    f.inputStream().use { it.copyTo(out) }
                } ?: throw Exception("sem saída")
                runOnUiThread {
                    statusText.text = "Vídeo salvo!"
                    Toast.makeText(this, "Vídeo salvo!", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                AppLog.log(this, "save", e)
                runOnUiThread {
                    statusText.text = "Não consegui salvar."
                    Toast.makeText(this, "Não consegui salvar.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun shareOutput() {
        val f = outputFile
        if (f == null || !f.exists() || f.length() <= 0) {
            Toast.makeText(this, "Comprima o vídeo de novo.", Toast.LENGTH_LONG).show(); return
        }
        try {
            val uri = ApkFileProvider.uriForFile(this, f)
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("video", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(i, "Enviar vídeo"))
        } catch (e: Exception) {
            AppLog.log(this, "share", e)
            Toast.makeText(this, "Não consegui compartilhar.", Toast.LENGTH_LONG).show()
        }
    }

    // ---------- log ----------

    private fun showLog() {
        val tv = EditText(this).apply {
            setText(AppLog.read(this@MainActivity))
            isFocusable = true; isClickable = true
            setTextColor(TEXT); setBackgroundColor(CARD)
            textSize = 11f
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        AlertDialog.Builder(this)
            .setTitle("Log de erros")
            .setView(tv)
            .setPositiveButton("Copiar") { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("log", tv.text))
                Toast.makeText(this, "Log copiado!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    // ---------- tutorial e permissões ----------

    private fun showTutorialIfFirstTime(): Boolean {
        val ui = getSharedPreferences("reduzvideo_ui", MODE_PRIVATE)
        if (ui.getBoolean("tutorialSeen", false)) return false
        ui.edit().putBoolean("tutorialSeen", true).apply()
        AlertDialog.Builder(this)
            .setTitle("Bem-vindo ao ReduzVídeo")
            .setMessage(
                "1. Toque em Escolher vídeo e mande o arquivo.\n\n" +
                "2. Toque em Comprimir agora — sai bem menor, com som.\n\n" +
                "3. Salve ou compartilhe o vídeo pronto."
            )
            .setPositiveButton("Entendi") { _, _ -> askPermissions() }
            .setOnCancelListener { askPermissions() }
            .show()
        return true
    }

    private fun askPermissions() {
        // Só notificação (para avisar de versão nova). Nada de bateria sem
        // restrições: a checagem roda por alarme do Android, sem serviço fixo.
        val prefs = getSharedPreferences("reduzvideo_ui", MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("notifAsked", false) &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            prefs.edit().putBoolean("notifAsked", true).apply()
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
        }
        UpdateChecker.schedule(this)
    }

    // ---------- atualização ----------

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("showUpdate", false)) checkUpdate(true)
    }

    override fun onResume() {
        super.onResume()
        // Voltou da tela de permitir instalar: instala o que já baixou,
        // sem baixar os 47 MB de novo.
        val pending = pendingUpdateApk
        if (pending != null && pending.exists() && pending.length() > 0 &&
            (Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls())
        ) {
            pendingUpdateApk = null
            install(pending)
        }
        updateHandler.removeCallbacks(updateTick)
        updateHandler.post(updateTick)
    }

    override fun onPause() {
        updateHandler.removeCallbacks(updateTick)
        super.onPause()
    }

    private fun installedCode(): Int = UpdateChecker.installedCode(this)

    private fun checkUpdate(force: Boolean) {
        if (updateDialogShowing) return
        val now = System.currentTimeMillis()
        if (!force && now - lastUpdateCheckMs < 60_000) return
        lastUpdateCheckMs = now
        thread {
            try {
                val c = URL("${Env.BASE}/version.json?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
                c.useCaches = false
                c.setRequestProperty("Cache-Control", "no-cache")
                c.connectTimeout = 8000; c.readTimeout = 8000
                if (c.responseCode != 200) {
                    AppLog.log(this, "update check", Exception("HTTP ${c.responseCode}"))
                    return@thread
                }
                val sb = StringBuilder()
                BufferedReader(InputStreamReader(c.inputStream, StandardCharsets.UTF_8)).use { r ->
                    var line: String?
                    while (r.readLine().also { line = it } != null) sb.append(line)
                }
                val j = JSONObject(sb.toString())
                val remote = j.optInt("versionCode", 0)
                val rawApkUrl = j.optString("apkUrl", "")
                val apkUrl = if (rawApkUrl.startsWith("https://")) rawApkUrl
                    else "${Env.BASE}/ReduzVideo.apk"
                if (remote <= installedCode()) {
                    try {
                        val nm = getSystemService(NotificationManager::class.java)
                        nm?.cancel(UpdateChecker.ID_OLD_FOREGROUND)
                        nm?.cancel(UpdateChecker.ID_UPDATE)
                    } catch (ignored: Exception) {}
                    return@thread
                }
                val notes = j.optString("notes", "")
                runOnUiThread {
                    if (isFinishing || updateDialogShowing) return@runOnUiThread
                    // Não interrompe compressão em andamento: pergunta de novo
                    // na próxima checagem, um minuto depois.
                    if (compressing) { lastUpdateCheckMs = 0L; return@runOnUiThread }
                    updateDialogShowing = true
                    AlertDialog.Builder(this)
                        .setTitle("Atualização do ReduzVídeo")
                        .setMessage("Tem versão nova do aplicativo. $notes Toque em Atualizar agora pra continuar usando.")
                        .setCancelable(false)
                        .setPositiveButton("Atualizar agora") { _, _ ->
                            updateDialogShowing = false
                            download(apkUrl)
                        }
                        .show()
                }
            } catch (e: Exception) {
                AppLog.log(this, "update check", e)
            }
        }
    }

    private fun download(apkUrl: String) {
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(ACCENT)
            setPadding(dp(24), dp(16), dp(24), dp(8))
        }
        val label = TextView(this).apply {
            text = "Baixando atualização… 0%"
            setTextColor(TEXT); textSize = 15f
            setPadding(dp(24), dp(8), dp(24), dp(16))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar); addView(label)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Atualização do ReduzVídeo")
            .setView(box)
            .setCancelable(false)
            .show()
        thread {
            try {
                val dir = File(cacheDir, "updates"); dir.mkdirs()
                val apk = File(dir, "ReduzVideo.apk")
                val tmp = File(dir, "ReduzVideo.apk.part")
                if (tmp.exists()) tmp.delete()
                val c = URL(apkUrl).openConnection() as HttpURLConnection
                c.connectTimeout = 15000; c.readTimeout = 60000
                c.instanceFollowRedirects = true
                if (c.responseCode != 200) throw Exception("HTTP ${c.responseCode} ao baixar")
                val total = c.contentLengthLong
                var done = 0L
                c.inputStream.use { input ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(65536); var n: Int
                        while (input.read(buf).also { n = it } > 0) {
                            out.write(buf, 0, n); done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt().coerceIn(0, 100)
                                runOnUiThread {
                                    bar.progress = pct
                                    label.text = "Baixando atualização… $pct%"
                                }
                            }
                        }
                    }
                }
                if (tmp.length() < 1_000_000 || (total > 0 && tmp.length() != total)) {
                    tmp.delete()
                    throw Exception("download incompleto (${tmp.length()} de $total bytes)")
                }
                if (apk.exists()) apk.delete()
                if (!tmp.renameTo(apk)) throw Exception("não consegui guardar a atualização")
                runOnUiThread {
                    dialog.dismiss()
                    install(apk)
                }
            } catch (e: Exception) {
                AppLog.log(this, "update download", e)
                runOnUiThread {
                    dialog.dismiss()
                    Toast.makeText(this, "Não consegui baixar a atualização.", Toast.LENGTH_LONG).show()
                    lastUpdateCheckMs = 0L
                }
            }
        }
    }

    private fun install(apk: File) {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            pendingUpdateApk = apk
            Toast.makeText(this, "Permita instalar aplicativos por aqui para concluir a atualização.", Toast.LENGTH_LONG).show()
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                AppLog.log(this, "install permission", e)
            }
            return
        }
        try {
            val uri = ApkFileProvider.uriForFile(this, apk)
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(uri, "application/vnd.android.package-archive")
            i.clipData = ClipData.newRawUri("apk", uri)
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
        } catch (e: Exception) {
            AppLog.log(this, "install", e)
            Toast.makeText(this, "Não consegui abrir o instalador.", Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        private const val REQ_PICK = 11
        private const val REQ_SAVE = 12
    }
}

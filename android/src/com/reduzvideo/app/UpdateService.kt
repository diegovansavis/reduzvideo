package com.reduzvideo.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * Vigia atualizações em segundo plano: confere version.json a cada 1 minuto
 * e avisa por notificação até a pessoa tocar e atualizar. Serviço em
 * primeiro plano para o Android não matar no POCO/Xiaomi.
 */
class UpdateService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var checking = false

    private val tick = object : Runnable {
        override fun run() {
            checkOnce()
            handler.postDelayed(this, 60_000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm?.createNotificationChannel(
                NotificationChannel(CHANNEL, "Atualizações", NotificationManager.IMPORTANCE_LOW)
            )
        }
        startForeground(ID_FOREGROUND, buildForegroundNotif())
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }

    private fun checkOnce() {
        if (checking) return
        checking = true
        Thread {
            try {
                val url = "${Env.BASE}/version.json?t=${System.currentTimeMillis()}"
                val c = URL(url).openConnection() as HttpURLConnection
                c.useCaches = false
                c.setRequestProperty("Cache-Control", "no-cache")
                c.connectTimeout = 8000; c.readTimeout = 8000
                if (c.responseCode == 200) {
                    val sb = StringBuilder()
                    BufferedReader(InputStreamReader(c.inputStream, StandardCharsets.UTF_8)).use { r ->
                        var line: String?
                        while (r.readLine().also { line = it } != null) sb.append(line)
                    }
                    val j = JSONObject(sb.toString())
                    val remote = j.optInt("versionCode", 0)
                    if (remote > installedCode()) notifyUpdate()
                }
            } catch (e: Exception) {
                AppLog.log(this, "update check", e)
            } finally {
                checking = false
            }
        }.start()
    }

    private fun installedCode(): Int = try {
        val p = packageManager.getPackageInfo(packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) p.longVersionCode.toInt() else @Suppress("DEPRECATION") p.versionCode
    } catch (e: Exception) { 1 }

    private fun notifyUpdate() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val open = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra("showUpdate", true)
        val pi = PendingIntent.getActivity(
            this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("ReduzVídeo")
            .setContentText("Versão nova disponível. Toque para atualizar.")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try { nm.notify(ID_UPDATE, n) } catch (ignored: Exception) {}
    }

    private fun buildForegroundNotif(): Notification {
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("ReduzVídeo")
            .setContentText("Verificando atualizações")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val CHANNEL = "updates"
        private const val ID_FOREGROUND = 41
        private const val ID_UPDATE = 42

        fun start(ctx: Context) {
            val i = Intent(ctx, UpdateService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
    }
}

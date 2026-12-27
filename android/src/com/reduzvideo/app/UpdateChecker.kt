package com.reduzvideo.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * Confere atualização em segundo plano SEM notificação fixa.
 *
 * Antes era um serviço em primeiro plano: o Android exige notificação
 * permanente ("Verificando atualizações") enquanto ele roda, e ela ficava
 * presa na tela de bloqueio. Agora quem acorda a checagem é o AlarmManager:
 * nada aparece enquanto está tudo atualizado; notificação só quando há
 * versão nova, repetindo a cada 1 minuto até a pessoa atualizar.
 * Sem versão nova, confere de novo em 15 minutos (gasto de bateria mínimo:
 * uma leitura rápida de um arquivo pequeno).
 */
object UpdateChecker {

    const val CHANNEL = "updates_v2"
    const val ID_OLD_FOREGROUND = 41 // notificação fixa da versão 1.0
    const val ID_UPDATE = 42

    private const val REQ_ALARM = 43
    private const val CHECK_EVERY_MS = 15 * 60_000L
    private const val REMIND_EVERY_MS = 60_000L

    fun schedule(ctx: Context, delayMs: Long = CHECK_EVERY_MS) {
        try {
            val am = ctx.getSystemService(AlarmManager::class.java) ?: return
            val pi = PendingIntent.getBroadcast(
                ctx, REQ_ALARM,
                Intent(ctx, UpdateReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val at = System.currentTimeMillis() + delayMs
            if (Build.VERSION.SDK_INT >= 23) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                am.set(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (e: Exception) {
            AppLog.log(ctx, "update schedule", e)
        }
    }

    /** Roda fora da tela principal; devolve true se há versão nova. */
    fun checkNow(ctx: Context): Boolean {
        var hasUpdate = false
        try {
            val c = URL("${Env.BASE}/version.json?t=${System.currentTimeMillis()}")
                .openConnection() as HttpURLConnection
            c.useCaches = false
            c.setRequestProperty("Cache-Control", "no-cache")
            c.connectTimeout = 8000; c.readTimeout = 8000
            if (c.responseCode != 200) {
                AppLog.log(ctx, "update check", Exception("HTTP ${c.responseCode}"))
            } else {
                val sb = StringBuilder()
                BufferedReader(InputStreamReader(c.inputStream, StandardCharsets.UTF_8)).use { r ->
                    var line: String?
                    while (r.readLine().also { line = it } != null) sb.append(line)
                }
                val remote = JSONObject(sb.toString()).optInt("versionCode", 0)
                hasUpdate = remote > installedCode(ctx)
            }
        } catch (e: Exception) {
            AppLog.log(ctx, "update check", e)
        }
        val nm = ctx.getSystemService(NotificationManager::class.java)
        // Some com a notificação fixa antiga e, estando atualizado, com o aviso.
        try { nm?.cancel(ID_OLD_FOREGROUND) } catch (ignored: Exception) {}
        if (hasUpdate) notifyUpdate(ctx) else {
            try { nm?.cancel(ID_UPDATE) } catch (ignored: Exception) {}
        }
        schedule(ctx, if (hasUpdate) REMIND_EVERY_MS else CHECK_EVERY_MS)
        return hasUpdate
    }

    fun installedCode(ctx: Context): Int = try {
        val p = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) p.longVersionCode.toInt()
        else @Suppress("DEPRECATION") p.versionCode
    } catch (e: Exception) { 1 }

    private fun notifyUpdate(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            // Canal antigo era IMPORTANCE_LOW e o Android não deixa subir a
            // importância de canal já criado: apaga e usa o canal novo.
            try { nm.deleteNotificationChannel("updates") } catch (ignored: Exception) {}
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Atualizações", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val open = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra("showUpdate", true)
        val pi = PendingIntent.getActivity(
            ctx, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("ReduzVídeo")
            .setContentText("Versão nova disponível. Toque para atualizar.")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .build()
        try { nm.notify(ID_UPDATE, n) } catch (ignored: Exception) {}
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pending = goAsync()
        Thread {
            try {
                AppLog.clearIfUpdated(ctx)
                UpdateChecker.checkNow(ctx)
            } finally {
                pending.finish()
            }
        }.start()
    }
}

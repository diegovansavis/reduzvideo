package com.reduzvideo.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Ao reiniciar o celular, agenda a checagem de atualização (sem notificação fixa). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (Intent.ACTION_BOOT_COMPLETED == intent.action) {
            UpdateChecker.schedule(ctx, 60_000)
        }
    }
}

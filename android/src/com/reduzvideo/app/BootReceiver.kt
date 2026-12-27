package com.reduzvideo.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Religa a verificação de atualizações quando o celular reinicia. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (Intent.ACTION_BOOT_COMPLETED == intent.action) {
            try { UpdateService.start(ctx) } catch (ignored: Exception) {}
        }
    }
}

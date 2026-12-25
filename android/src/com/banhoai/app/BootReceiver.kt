package com.banhoai.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Religa o aviso de novos agendamentos quando o celular reinicia. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (Intent.ACTION_BOOT_COMPLETED != intent.action) return
        val token = ctx.getSharedPreferences(NotifyService.PREFS, Context.MODE_PRIVATE)
            .getString("token", null)
        if (!token.isNullOrEmpty()) {
            try { NotifyService.start(ctx) } catch (ignored: Exception) {}
        }
    }
}

package com.sp.dialer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts the call listener again after the phone restarts. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && Store.code(context) != null) {
            try {
                context.startForegroundService(Intent(context, DialerService::class.java))
            } catch (e: Exception) {
                // Android may refuse; opening the app once starts it again.
            }
        }
    }
}

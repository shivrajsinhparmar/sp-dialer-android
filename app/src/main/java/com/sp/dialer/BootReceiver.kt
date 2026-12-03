package com.sp.dialer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.firebase.auth.FirebaseAuth

/** Starts the call listener again after the phone restarts (only for a signed-in user). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (FirebaseAuth.getInstance().currentUser == null || Store.role(context) != "user") return
        try {
            context.startForegroundService(Intent(context, DialerService::class.java))
        } catch (e: Exception) {
            // Android may refuse; opening the app once starts it again.
        }
    }
}

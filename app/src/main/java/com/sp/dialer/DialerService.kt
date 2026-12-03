package com.sp.dialer

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.telecom.TelecomManager
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

/**
 * Keeps listening for call requests from the user's PC (Chrome extension) and starts the call.
 * Runs as a foreground service so Android does not stop it.
 */
class DialerService : Service() {

    private var callReg: ListenerRegistration? = null
    private var profileReg: ListenerRegistration? = null
    private var listeningUid: String? = null
    private var firstSnapshot = true
    private val handled = HashSet<String>()

    private val handler = Handler(Looper.getMainLooper())

    // Checks the phone's call history for finished calls (to learn how long they lasted).
    private val checker = object : Runnable {
        override fun run() {
            if (Tracker.processPending(this@DialerService)) handler.postDelayed(this, 20000L)
        }
    }

    // Tells the PC "this phone is alive" every 15 minutes.
    private val heartbeat = object : Runnable {
        override fun run() {
            beat()
            handler.postDelayed(this, 15 * 60 * 1000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(CHANNEL, "SP Dialer", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, notification("Waiting for calls from your PC"))
        listen()
        scheduleCheck(5000L)
        handler.removeCallbacks(heartbeat)
        handler.post(heartbeat)
        return START_STICKY
    }

    private fun scheduleCheck(delayMs: Long) {
        handler.removeCallbacks(checker)
        handler.postDelayed(checker, delayMs)
    }

    private fun beat() {
        val me = FirebaseAuth.getInstance().currentUser?.uid ?: return
        FirebaseFirestore.getInstance().collection("users").document(me)
            .update("phoneSeenAt", FieldValue.serverTimestamp())
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle("SP Dialer")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(text))
    }

    private fun listen() {
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null || Store.role(this) != "user") {
            stopSelf()
            return
        }
        val me = user.uid
        if (callReg != null && listeningUid == me) return
        callReg?.remove()
        profileReg?.remove()
        listeningUid = me
        firstSnapshot = true
        val db = FirebaseFirestore.getInstance()

        callReg = db.collection("users").document(me).collection("calls")
            .whereEqualTo("status", "pending")
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    Log.e(TAG, "listen failed", error)
                    return@addSnapshotListener
                }
                if (snap == null) return@addSnapshotListener

                if (firstSnapshot) {
                    // Wait for the real server answer. Requests that were already waiting before this
                    // phone started listening are old, so they are cancelled, not dialed.
                    if (snap.metadata.isFromCache) return@addSnapshotListener
                    firstSnapshot = false
                    for (doc in snap.documents) doc.reference.update("status", "expired")
                    return@addSnapshotListener
                }
                for (change in snap.documentChanges) {
                    if (change.type == DocumentChange.Type.ADDED) handle(change.document)
                }
            }

        // Stop when the admin disables this user, or when the user signs in on another phone.
        profileReg = db.collection("users").document(me)
            .addSnapshotListener { d, error ->
                if (error != null || d == null) return@addSnapshotListener
                if (!d.exists()) {
                    endSession("Your account was removed by your admin.")
                    return@addSnapshotListener
                }
                if (d.getBoolean("active") != true) {
                    endSession("Your account was disabled by your admin.")
                    return@addSnapshotListener
                }
                val remote = d.getString("phoneId")
                if (!d.metadata.hasPendingWrites() && remote != null && remote.isNotEmpty() && remote != Store.deviceId(this)) {
                    endSession("You signed in on another phone.")
                }
            }
    }

    private fun endSession(reason: String) {
        Store.setLogoutReason(this, reason)
        callReg?.remove()
        profileReg?.remove()
        callReg = null
        profileReg = null
        Auth.logout(this)
        stopSelf()
    }

    private fun handle(doc: DocumentSnapshot) {
        if (!handled.add(doc.id)) return
        val number = (doc.getString("number") ?: "").filter { it.isDigit() || it == '+' }
        if (number.length < 6 || number.length > 16) {
            doc.reference.update("status", "invalid")
            return
        }
        doc.reference.update("status", "dialing").addOnSuccessListener {
            placeCall(doc, number)
        }
    }

    private fun placeCall(doc: DocumentSnapshot, number: String) {
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            doc.reference.update("status", "no_permission")
            updateNotification("Open SP Dialer and allow phone calls")
            return
        }
        // Keep the phone awake for a moment so the call can be placed even when the screen is off.
        val wake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "spdialer:call")
        wake.acquire(60000L)
        try {
            val started = System.currentTimeMillis()
            if (!dial(number)) throw IllegalStateException("could not start the call")
            doc.reference.update("status", "done")
            Tracker.addPending(this, doc.id, number, started)
            scheduleCheck(20000L)
            updateNotification("Last call: $number")
        } catch (e: Exception) {
            Log.e(TAG, "call failed", e)
            doc.reference.update("status", "failed")
            updateNotification("Could not start the call. Open SP Dialer and check the permissions.")
        }
    }

    // Places the call. TelecomManager does not open a screen, so Android's rule "apps in the
    // background cannot open screens" does not block it. Opening the dialer screen is the backup.
    private fun dial(number: String): Boolean {
        try {
            val telecom = getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            telecom.placeCall(Uri.fromParts("tel", number, null), Bundle())
            return true
        } catch (e: Exception) {
            Log.e(TAG, "telecom call failed, trying the dialer screen", e)
        }
        return try {
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "dialer screen failed", e)
            false
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(checker)
        handler.removeCallbacks(heartbeat)
        callReg?.remove()
        profileReg?.remove()
        callReg = null
        profileReg = null
        listeningUid = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "sp_dialer"
        private const val NOTIF_ID = 1
        private const val TAG = "SPDialer"
    }
}

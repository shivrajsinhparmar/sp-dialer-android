package com.sp.dialer

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.IBinder
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

/**
 * Keeps listening for call requests from the Chrome extension and starts the call.
 * Runs as a foreground service so Android does not stop it.
 */
class DialerService : Service() {

    private var registration: ListenerRegistration? = null
    private var listeningCode: String? = null
    private var firstSnapshot = true
    private val handled = HashSet<String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(CHANNEL, "SP Dialer", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, notification("Waiting for calls from your PC"))
        listen()
        return START_STICKY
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
        val code = Store.code(this)
        if (code == null || FirebaseAuth.getInstance().currentUser == null) {
            stopSelf()
            return
        }
        if (registration != null && listeningCode == code) return
        registration?.remove()
        listeningCode = code
        firstSnapshot = true

        registration = FirebaseFirestore.getInstance()
            .collection("pairCodes").document(code).collection("calls")
            .whereEqualTo("status", "pending")
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    Log.e(TAG, "listen failed", error)
                    return@addSnapshotListener
                }
                if (snap == null) return@addSnapshotListener

                if (firstSnapshot) {
                    // Wait for the real server answer. Requests that were already waiting
                    // before this phone was listening are old, so they are cancelled, not dialed.
                    if (snap.metadata.isFromCache) return@addSnapshotListener
                    firstSnapshot = false
                    for (doc in snap.documents) doc.reference.update("status", "expired")
                    return@addSnapshotListener
                }
                for (change in snap.documentChanges) {
                    if (change.type == DocumentChange.Type.ADDED) handle(change.document)
                }
            }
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
        try {
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            doc.reference.update("status", "done")
            updateNotification("Last call: $number")
        } catch (e: Exception) {
            Log.e(TAG, "call failed", e)
            doc.reference.update("status", "failed")
            updateNotification("Could not start the call. Open SP Dialer and check the permissions.")
        }
    }

    override fun onDestroy() {
        registration?.remove()
        registration = null
        listeningCode = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "sp_dialer"
        private const val NOTIF_ID = 1
        private const val TAG = "SPDialer"
    }
}

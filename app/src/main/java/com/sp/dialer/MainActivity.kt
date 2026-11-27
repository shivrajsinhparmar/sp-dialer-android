package com.sp.dialer

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException

class MainActivity : Activity() {

    private val bg = Color.parseColor("#F6F8FB")
    private val ink = Color.parseColor("#14213D")
    private val green = Color.parseColor("#1A9D57")
    private val muted = Color.parseColor("#5B6B82")
    private val line = Color.parseColor("#D3DBE6")
    private val danger = Color.parseColor("#B3261E")

    private lateinit var root: LinearLayout

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(bg)
        scroll.isFillViewport = true
        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(24), dp(48), dp(24), dp(24))
        scroll.addView(root)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        render()
    }

    private fun render() {
        root.removeAllViews()
        if (Store.code(this) == null) renderConnect() else renderConnected()
    }

    /* ---------- small view helpers ---------- */

    private fun label(text: String, sizeSp: Float, color: Int, bold: Boolean = false, top: Int = 0): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        tv.setTextColor(color)
        if (bold) tv.setTypeface(tv.typeface, Typeface.BOLD)
        val lp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        lp.topMargin = dp(top)
        tv.layoutParams = lp
        return tv
    }

    private fun button(text: String, fill: Int?, textColor: Int, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = text
        b.isAllCaps = false
        b.setTextColor(textColor)
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        b.setTypeface(b.typeface, Typeface.BOLD)
        b.stateListAnimator = null
        val shape = GradientDrawable()
        shape.cornerRadius = dp(12).toFloat()
        if (fill != null) {
            shape.setColor(fill)
        } else {
            shape.setColor(Color.TRANSPARENT)
            shape.setStroke(dp(1), line)
        }
        b.background = shape
        val lp = LinearLayout.LayoutParams(MATCH_PARENT, dp(52))
        lp.topMargin = dp(12)
        b.layoutParams = lp
        b.setOnClickListener { onClick() }
        return b
    }

    /* ---------- screen 1: enter the code ---------- */

    private fun renderConnect() {
        root.addView(label("SP Dialer", 28f, ink, true))
        root.addView(label("Open SP Dialer in Chrome on your PC and enter the 6-digit code shown there.", 15f, muted, top = 8))

        val field = EditText(this)
        field.hint = "6-digit code"
        field.inputType = InputType.TYPE_CLASS_NUMBER
        field.filters = arrayOf(InputFilter.LengthFilter(8))
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
        field.gravity = Gravity.CENTER
        field.letterSpacing = 0.1f
        field.setTextColor(ink)
        field.setPadding(dp(12), dp(16), dp(12), dp(16))
        val shape = GradientDrawable()
        shape.cornerRadius = dp(12).toFloat()
        shape.setColor(Color.WHITE)
        shape.setStroke(dp(1), line)
        field.background = shape
        val lp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        lp.topMargin = dp(24)
        field.layoutParams = lp
        root.addView(field)

        val status = label("", 14f, muted, top = 12)
        val connect = button("Connect", green, Color.WHITE) {}
        connect.setOnClickListener { connectWith(field.text.toString(), status, connect) }
        root.addView(connect)
        root.addView(status)
    }

    private fun showStatus(view: TextView, text: String, isError: Boolean) {
        view.text = text
        view.setTextColor(if (isError) danger else muted)
    }

    private fun connectWith(raw: String, status: TextView, btn: Button) {
        val code = raw.filter { it.isDigit() }
        if (code.length != 6) {
            showStatus(status, "Enter the 6-digit code shown in Chrome.", true)
            return
        }
        btn.isEnabled = false
        showStatus(status, "Connecting...", false)

        val fail = { msg: String ->
            btn.isEnabled = true
            showStatus(status, msg, true)
        }

        val claim = { uid: String ->
            FirebaseFirestore.getInstance().collection("pairCodes").document(code)
                .update("phoneUid", uid)
                .addOnSuccessListener {
                    Store.setCode(this, code)
                    startForegroundService(Intent(this, DialerService::class.java))
                    render()
                }
                .addOnFailureListener { e ->
                    val rejected = e is FirebaseFirestoreException &&
                        (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                            e.code == FirebaseFirestoreException.Code.NOT_FOUND)
                    if (rejected) {
                        fail("Wrong, expired or already used code. Get a new code in Chrome and try again.")
                    } else {
                        fail("Could not connect. Check your internet and try again.")
                    }
                }
        }

        val auth = FirebaseAuth.getInstance()
        val user = auth.currentUser
        if (user != null) {
            claim(user.uid)
        } else {
            signInWithRetry(1, { uid -> claim(uid) }) { e ->
                val msg = when (e) {
                    is FirebaseNetworkException ->
                        "No internet connection. Check Wi-Fi or mobile data and try again."
                    is FirebaseTooManyRequestsException ->
                        "Too many tries from this network. Wait a few minutes and try again."
                    else -> "Could not sign in: " + (e.message ?: e.javaClass.simpleName)
                }
                fail(msg)
            }
        }
    }

    // Signing in can fail for a moment (weak network). Try up to 3 times before giving up.
    private fun signInWithRetry(attempt: Int, onOk: (String) -> Unit, onFail: (Exception) -> Unit) {
        FirebaseAuth.getInstance().signInAnonymously()
            .addOnSuccessListener { result -> onOk(result.user!!.uid) }
            .addOnFailureListener { e ->
                if (attempt < 3 && e !is FirebaseTooManyRequestsException) {
                    Handler(Looper.getMainLooper()).postDelayed(
                        { signInWithRetry(attempt + 1, onOk, onFail) }, 1500
                    )
                } else {
                    onFail(e)
                }
            }
    }

    /* ---------- screen 2: connected ---------- */

    private fun renderConnected() {
        try {
            startForegroundService(Intent(this, DialerService::class.java))
        } catch (e: Exception) {
            // Android can refuse in rare cases; the screen below still shows what to fix.
        }
        root.addView(label("SP Dialer", 28f, ink, true))
        root.addView(label("Connected to your PC", 16f, green, true, top = 8))
        root.addView(
            label(
                "Calls you start in Chrome will begin on this phone automatically. Keep this app installed.",
                15f, muted, top = 8
            )
        )
        root.addView(label("Allow these so calls can start", 16f, ink, true, top = 28))

        addPermissionRow(
            "Phone calls",
            checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        ) { requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), 1) }

        if (Build.VERSION.SDK_INT >= 33) {
            addPermissionRow(
                "Notifications",
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            ) { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2) }
        }

        addPermissionRow("Display over other apps", Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        addPermissionRow("Battery: no restrictions", pm.isIgnoringBatteryOptimizations(packageName)) {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }

        root.addView(button("Disconnect this phone", null, danger) {
            AlertDialog.Builder(this)
                .setMessage("Disconnect this phone from your PC?")
                .setPositiveButton("Disconnect") { _, _ ->
                    stopService(Intent(this, DialerService::class.java))
                    Store.setCode(this, null)
                    FirebaseAuth.getInstance().signOut()
                    render()
                }
                .setNegativeButton("Cancel", null)
                .show()
        })
    }

    private fun addPermissionRow(title: String, granted: Boolean, onAllow: () -> Unit) {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val rowLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        rowLp.topMargin = dp(12)
        row.layoutParams = rowLp

        val name = TextView(this)
        name.text = title
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        name.setTextColor(ink)
        name.layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        row.addView(name)

        if (granted) {
            val ok = TextView(this)
            ok.text = "Allowed"
            ok.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            ok.setTextColor(green)
            ok.setTypeface(ok.typeface, Typeface.BOLD)
            row.addView(ok)
        } else {
            val allow = Button(this)
            allow.text = "Allow"
            allow.isAllCaps = false
            allow.setOnClickListener { onAllow() }
            row.addView(allow)
        }
        root.addView(row)
    }
}

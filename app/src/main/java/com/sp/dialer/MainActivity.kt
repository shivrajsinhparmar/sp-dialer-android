package com.sp.dialer

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Login screen (User / Admin tabs) and the home screen of a normal user. Admins go to AdminActivity. */
class MainActivity : Activity() {

    private lateinit var root: LinearLayout
    private var period = 0          // 0 today, 1 yesterday, 2 last 7 days, 3 last 30 days
    private var showSetup = false
    private var showHelp = false
    private var loginAdmin = false
    private var typedUser = ""
    private var pendingMsg: String? = null

    private fun dp(v: Int): Int = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val frame = FrameLayout(this)
        frame.addView(MeshBackground(this), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(18), dp(36), dp(18), dp(28))
        scroll.addView(root)
        frame.addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        setContentView(frame)
    }

    override fun onResume() {
        super.onResume()
        val user = FirebaseAuth.getInstance().currentUser
        if (user != null && Store.role(this) == "user") {
            Tracker.processPending(this)
            verifyAccount(user.uid)
        }
        render()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        render()
    }

    private fun applyBars() {
        val dark = Theme.isDark(this)
        window.statusBarColor = Ui.base(this)
        window.navigationBarColor = Ui.base(this)
        window.decorView.systemUiVisibility = if (dark) {
            0
        } else {
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }

    private fun render() {
        applyBars()
        root.removeAllViews()
        val user = FirebaseAuth.getInstance().currentUser
        val role = Store.role(this)
        if (user == null || role == null) {
            if (pendingMsg == null) pendingMsg = Store.takeLogoutReason(this)
            renderLogin()
        } else if (role == "admin") {
            startActivity(Intent(this, AdminActivity::class.java))
            finish()
        } else {
            renderHome()
        }
    }

    // If the admin disabled or removed this user, sign out here too.
    private fun verifyAccount(uid: String) {
        FirebaseFirestore.getInstance().collection("users").document(uid).get()
            .addOnSuccessListener { d ->
                if (!d.exists()) {
                    signOutWith("Your account was removed by your admin.")
                } else if (d.getBoolean("active") != true) {
                    signOutWith("Your account was disabled by your admin.")
                }
            }
    }

    private fun signOutWith(reason: String) {
        stopService(Intent(this, DialerService::class.java))
        Auth.logout(this)
        Store.setLogoutReason(this, reason)
        render()
    }

    private fun themeName(): String {
        return when (Theme.mode(this)) {
            1 -> "Light"
            2 -> "Dark"
            else -> "Auto"
        }
    }

    private fun header() {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val title = Ui.label(this, "SP Dialer", 30f, Ui.ink(this), true)
        title.layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        row.addView(title)
        val chip = Ui.chip(this, "Theme: " + themeName(), Ui.ink(this))
        chip.setOnClickListener {
            Theme.setMode(this, (Theme.mode(this) + 1) % 3)
            render()
        }
        Ui.pressable(chip)
        row.addView(chip)
        root.addView(row)
    }

    private fun versionLabel() {
        val v = Ui.label(this, "Version " + versionName(), 12f, Ui.muted(this), topDp = 18)
        v.gravity = Gravity.CENTER
        root.addView(v)
    }

    /* ---------- login ---------- */

    private fun renderLogin() {
        header()
        val card = Ui.card(this, root, 20)
        card.addView(Ui.segmented(this, listOf("User", "Admin"), if (loginAdmin) 1 else 0) { i ->
            loginAdmin = i == 1
            render()
        })
        val intro = if (loginAdmin) "Admin sign in." else "Sign in with the username and password your admin gave you."
        card.addView(Ui.label(this, intro, 14f, Ui.muted(this), topDp = 14))

        val userField = Ui.input(this, "Username")
        userField.setText(typedUser)
        val passField = Ui.input(this, "Password", true)
        card.addView(userField)
        card.addView(passField)

        val msg = pendingMsg
        pendingMsg = null
        val status = Ui.label(this, msg ?: "", 14f, if (msg != null) Ui.danger(this) else Ui.muted(this), topDp = 12)
        val btn = Ui.button(this, "Sign in", 0) {}
        btn.setOnClickListener { doLogin(userField, passField, status, btn) }
        card.addView(btn)
        card.addView(status)
        versionLabel()
    }

    private fun doLogin(userField: EditText, passField: EditText, status: TextView, btn: Button) {
        typedUser = userField.text.toString().trim()
        btn.isEnabled = false
        status.setTextColor(Ui.muted(this))
        status.text = "Signing in..."
        Auth.login(this, typedUser, passField.text.toString(), loginAdmin) { profile, error ->
            btn.isEnabled = true
            if (profile == null) {
                status.setTextColor(Ui.danger(this))
                status.text = error ?: "Could not sign in."
            } else {
                if (profile.role == "user") {
                    registerPhone(profile.uid)
                    try {
                        startForegroundService(Intent(this, DialerService::class.java))
                    } catch (e: Exception) {
                        // the home screen shows what to fix
                    }
                }
                typedUser = ""
                render()
            }
        }
    }

    // "This phone is the phone of this user" (the last phone that signs in wins).
    private fun registerPhone(uid: String) {
        val upd = hashMapOf<String, Any>(
            "phoneId" to Store.deviceId(this),
            "phoneSeenAt" to FieldValue.serverTimestamp()
        )
        FirebaseFirestore.getInstance().collection("users").document(uid).update(upd)
    }

    /* ---------- home (user) ---------- */

    private fun displayName(): String {
        val n = Store.name(this)
        return if (n.isNotEmpty()) n else Store.username(this)
    }

    private fun renderHome() {
        try {
            startForegroundService(Intent(this, DialerService::class.java))
        } catch (e: Exception) {
            // Android can refuse in rare cases; the setup card below shows what to fix.
        }
        header()
        root.addView(Ui.label(this, "Hi, " + displayName(), 16f, Ui.accent(this), true, 6))

        val updateSlot = LinearLayout(this)
        updateSlot.orientation = LinearLayout.VERTICAL
        root.addView(updateSlot)
        checkForUpdate(updateSlot)

        addReportCard()
        addSetupCard()
        addHelpCard()
        addSettingsCard()
        versionLabel()
    }

    private fun dayStart(daysAgo: Int): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        cal.add(Calendar.DAY_OF_MONTH, -daysAgo)
        return cal.timeInMillis
    }

    /** from, to (exclusive) and a readable date label for the chosen period. */
    private fun rangeFor(p: Int): Triple<Long, Long, String> {
        val fmt = SimpleDateFormat("d MMM yyyy", Locale.ENGLISH)
        return when (p) {
            0 -> Triple(dayStart(0), dayStart(-1), fmt.format(Date(dayStart(0))))
            1 -> Triple(dayStart(1), dayStart(0), fmt.format(Date(dayStart(1))))
            2 -> Triple(dayStart(6), dayStart(-1), fmt.format(Date(dayStart(6))) + " - " + fmt.format(Date(dayStart(0))))
            else -> Triple(dayStart(29), dayStart(-1), fmt.format(Date(dayStart(29))) + " - " + fmt.format(Date(dayStart(0))))
        }
    }

    private fun addTileRow(parent: LinearLayout, a: View, b: View?) {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val rowLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        rowLp.topMargin = dp(10)
        row.layoutParams = rowLp
        if (b == null) {
            a.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            row.addView(a)
        } else {
            a.layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            val lpB = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            lpB.leftMargin = dp(10)
            b.layoutParams = lpB
            row.addView(a)
            row.addView(b)
        }
        parent.addView(row)
    }

    private fun addReportCard() {
        val card = Ui.card(this, root, 16)
        card.addView(Ui.segmented(this, listOf("Today", "Yesterday", "7 days", "30 days"), period) { i ->
            period = i
            render()
        })

        val range = rangeFor(period)
        val s = Tracker.summary(this, range.first, range.second)
        card.addView(Ui.label(this, range.third, 14f, Ui.muted(this), topDp = 12))

        addTileRow(card, Ui.tile(this, s.total.toString(), "Total calls"), Ui.tile(this, s.connected.toString(), "Connected"))
        addTileRow(card, Ui.tile(this, s.m1.toString(), "1+ min"), Ui.tile(this, s.m5.toString(), "5+ min"))
        addTileRow(card, Ui.tile(this, s.m10.toString(), "10+ min"), Ui.tile(this, s.m15.toString(), "15+ min"))
        addTileRow(card, Ui.tile(this, Tracker.talk(s.talkSec), "Talk time"), null)

        val unknown = Tracker.history(this).count { it.start >= range.first && it.start < range.second && it.dur < 0 }
        if (unknown > 0) {
            card.addView(
                Ui.label(
                    this,
                    "$unknown call(s) could not be measured. Allow \"Call history\" below to count them.",
                    12f, Ui.danger(this), topDp = 10
                )
            )
        }

        val nameField = Ui.input(this, "Your name (for the report)")
        nameField.setText(Tracker.name(this))
        nameField.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        card.addView(nameField)

        card.addView(Ui.button(this, "Copy report", 0) { copyReport(nameField) })
        card.addView(Ui.button(this, "Share on WhatsApp", 1) { shareReport(nameField) })
        card.addView(Ui.label(this, "Only calls started from SP Dialer are counted.", 12f, Ui.muted(this), topDp = 10))
    }

    private fun currentReport(nameField: EditText): String {
        val name = nameField.text.toString().trim()
        Tracker.setName(this, name)
        val range = rangeFor(period)
        return Tracker.reportText(name, range.third, Tracker.summary(this, range.first, range.second))
    }

    private fun copyReport(nameField: EditText) {
        val text = currentReport(nameField)
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("SP Dialer report", text))
        Toast.makeText(this, "Report copied. Paste it in WhatsApp.", Toast.LENGTH_SHORT).show()
    }

    private fun shareReport(nameField: EditText) {
        val text = currentReport(nameField)
        val send = Intent(Intent.ACTION_SEND)
        send.type = "text/plain"
        send.putExtra(Intent.EXTRA_TEXT, text)
        try {
            send.setPackage("com.whatsapp")
            startActivity(send)
        } catch (e: Exception) {
            send.setPackage(null)
            startActivity(Intent.createChooser(send, "Share report"))
        }
    }

    /* ---------- help for phones that stop background apps ---------- */

    private fun addHelpCard() {
        val card = Ui.card(this, root, 16)
        card.addView(Ui.label(this, "Calls not starting when the screen is off?", 16f, Ui.ink(this), true))
        card.addView(
            Ui.label(
                this,
                "Some phones (" + OemGuide.brandName() + ") stop background apps. These steps fix it.",
                13f, Ui.muted(this), topDp = 4
            )
        )
        card.addView(Ui.button(this, if (showHelp) "Hide steps" else "Show steps", 1) {
            showHelp = !showHelp
            render()
        })
        if (!showHelp) return
        card.addView(Ui.label(this, OemGuide.steps(), 14f, Ui.ink(this), topDp = 12))
        card.addView(Ui.button(this, "Open phone settings", 0) { OemGuide.open(this) })
    }

    /* ---------- setup (permissions): shown only when something is missing ---------- */

    private fun addSetupCard() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val callOk = checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val logOk = checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED
        val notifOk = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val overlayOk = Settings.canDrawOverlays(this)
        val batteryOk = pm.isIgnoringBatteryOptimizations(packageName)
        val missing = listOf(callOk, logOk, notifOk, overlayOk, batteryOk).count { !it }
        if (missing == 0) return

        val card = Ui.card(this, root, 16)
        card.addView(Ui.label(this, "$missing setting(s) need your attention", 16f, Ui.ink(this), true))
        card.addView(Ui.label(this, "Calls from your PC may not start until these are allowed.", 13f, Ui.muted(this), topDp = 4))
        card.addView(Ui.button(this, if (showSetup) "Hide" else "Review", 1) {
            showSetup = !showSetup
            render()
        })
        if (!showSetup) return

        addPermissionRow(card, "Phone calls", callOk, null) {
            requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), 1)
        }
        addPermissionRow(card, "Call history", logOk, "Used only to measure how long calls started from SP Dialer lasted.") {
            requestPermissions(arrayOf(Manifest.permission.READ_CALL_LOG), 3)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            addPermissionRow(card, "Notifications", notifOk, null) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            }
        }
        addPermissionRow(card, "Display over other apps", overlayOk, null) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        addPermissionRow(card, "Battery: no restrictions", batteryOk, null) {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
    }

    private fun addPermissionRow(parent: LinearLayout, title: String, granted: Boolean, note: String?, onAllow: () -> Unit) {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val rowLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        rowLp.topMargin = dp(12)
        row.layoutParams = rowLp

        val text = LinearLayout(this)
        text.orientation = LinearLayout.VERTICAL
        text.layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        text.addView(Ui.label(this, title, 15f, Ui.ink(this)))
        if (note != null) text.addView(Ui.label(this, note, 12f, Ui.muted(this), topDp = 2))
        row.addView(text)

        if (granted) {
            val ok = TextView(this)
            ok.text = "Allowed"
            ok.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            ok.setTextColor(Ui.accent(this))
            row.addView(ok)
        } else {
            val allow = Button(this)
            allow.text = "Allow"
            allow.isAllCaps = false
            allow.stateListAnimator = null
            allow.setTextColor(android.graphics.Color.WHITE)
            allow.background = Ui.greenGlass(this, 16)
            allow.setOnClickListener { onAllow() }
            Ui.pressable(allow)
            row.addView(allow)
        }
        parent.addView(row)
    }

    /* ---------- settings: appearance + log out ---------- */

    private fun addSettingsCard() {
        val card = Ui.card(this, root, 16)
        card.addView(Ui.label(this, "Appearance", 16f, Ui.ink(this), true))
        val seg = Ui.segmented(this, listOf("Auto", "Light", "Dark"), Theme.mode(this)) { i ->
            Theme.setMode(this, i)
            render()
        }
        val lp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        lp.topMargin = dp(12)
        seg.layoutParams = lp
        card.addView(seg)

        card.addView(Ui.button(this, "Log out", 2) {
            AlertDialog.Builder(this)
                .setMessage("Log out from this phone? Calls from your PC will stop.")
                .setPositiveButton("Log out") { _, _ ->
                    stopService(Intent(this, DialerService::class.java))
                    Auth.logout(this)
                    render()
                }
                .setNegativeButton("Cancel", null)
                .show()
        })
    }

    /* ---------- updates ---------- */

    @Suppress("DEPRECATION")
    private fun currentVersionCode(): Int {
        val info = packageManager.getPackageInfo(packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else info.versionCode
    }

    private fun versionName(): String =
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""

    // Reads the "config/app" document (the admin edits it in the Settings tab).
    private fun checkForUpdate(slot: LinearLayout) {
        FirebaseFirestore.getInstance().collection("config").document("app").get()
            .addOnSuccessListener { doc ->
                val latest = (doc.getLong("versionCode") ?: 0L).toInt()
                val url = doc.getString("apkUrl")
                if (url != null && url.startsWith("https://") && latest > currentVersionCode()) {
                    showUpdateBanner(slot, doc.getString("versionName") ?: "", doc.getString("notes") ?: "", url)
                }
            }
    }

    private fun showUpdateBanner(slot: LinearLayout, version: String, notes: String, url: String) {
        slot.removeAllViews()
        val card = Ui.card(this, slot, 16)
        val title = if (version.isNotEmpty()) "Update available: v$version" else "Update available"
        card.addView(Ui.label(this, title, 16f, Ui.ink(this), true))
        if (notes.isNotEmpty()) card.addView(Ui.label(this, notes, 14f, Ui.muted(this), topDp = 4))
        card.addView(Ui.label(this, "Tap Update now, open the downloaded file and tap Install. You stay signed in.", 13f, Ui.muted(this), topDp = 6))
        card.addView(Ui.button(this, "Update now", 0) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        })
    }
}

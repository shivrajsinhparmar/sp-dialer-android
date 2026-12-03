package com.sp.dialer

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private class UserRow(
    val uid: String,
    val username: String,
    val name: String,
    val role: String,
    val active: Boolean,
    val seenAt: Long
)

private class ReportRow(val user: UserRow, val s: Summary)

/** The admin area: team reports, user management and settings. Only admin accounts get here. */
class AdminActivity : Activity() {

    private lateinit var content: LinearLayout
    private lateinit var bar: LinearLayout
    private val db = FirebaseFirestore.getInstance()

    private var tab = 0                 // 0 Reports, 1 Users, 2 Settings
    private var period = 0              // 0 today, 1 yesterday, 2 last 7 days, 3 this month
    private var users: List<UserRow> = emptyList()
    private var rows: List<ReportRow> = emptyList()
    private var total = Summary()
    private var reportLabel = ""
    private var reportMsg = "Loading..."
    private var addStatus = ""
    private var cfg: Map<String, Any>? = null
    private var cfgLoading = false

    private fun dp(v: Int): Int = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val frame = FrameLayout(this)
        frame.addView(MeshBackground(this), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(18), dp(36), dp(18), dp(120))
        scroll.addView(content)
        frame.addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        bar = LinearLayout(this)
        bar.orientation = LinearLayout.VERTICAL
        bar.setPadding(dp(8), dp(8), dp(8), dp(8))
        val barLp = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM)
        barLp.setMargins(dp(16), 0, dp(16), dp(16))
        frame.addView(bar, barLp)
        setContentView(frame)
    }

    override fun onResume() {
        super.onResume()
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null || Store.role(this) != "admin") {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        render()
        loadForTab()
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
        bar.background = Ui.glass(this, 30, true)
        bar.removeAllViews()
        bar.addView(Ui.segmented(this, listOf("Reports", "Users", "Settings"), tab) { i ->
            tab = i
            render()
            loadForTab()
        })
        content.removeAllViews()
        when (tab) {
            0 -> drawReports()
            1 -> drawUsers()
            else -> drawSettings()
        }
    }

    private fun loadForTab() {
        when (tab) {
            0 -> loadReports()
            1 -> loadUsers { render() }
            else -> loadConfig()
        }
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun heading(text: String) {
        content.addView(Ui.label(this, text, 30f, Ui.ink(this), true))
    }

    /* ---------- loading data ---------- */

    private fun loadUsers(then: () -> Unit) {
        db.collection("users").get()
            .addOnSuccessListener { q ->
                users = q.documents.map { d ->
                    UserRow(
                        d.id,
                        d.getString("username") ?: "",
                        d.getString("name") ?: "",
                        d.getString("role") ?: "user",
                        d.getBoolean("active") ?: false,
                        d.getTimestamp("phoneSeenAt")?.toDate()?.time ?: 0L
                    )
                }.sortedBy { it.name.lowercase(Locale.ROOT) }
                then()
            }
            .addOnFailureListener { e ->
                toast("Could not load users: " + (e.message ?: ""))
                then()
            }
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

    /** first day, last day (as yyyy-MM-dd) and a readable label. */
    private fun rangeKeys(p: Int): Triple<String, String, String> {
        val fmt = SimpleDateFormat("d MMM yyyy", Locale.ENGLISH)
        val today = dayStart(0)
        return when (p) {
            0 -> Triple(Tracker.dayKey(today), Tracker.dayKey(today), fmt.format(Date(today)))
            1 -> Triple(Tracker.dayKey(dayStart(1)), Tracker.dayKey(dayStart(1)), fmt.format(Date(dayStart(1))))
            2 -> Triple(
                Tracker.dayKey(dayStart(6)), Tracker.dayKey(today),
                fmt.format(Date(dayStart(6))) + " - " + fmt.format(Date(today))
            )
            else -> {
                val cal = Calendar.getInstance()
                cal.timeInMillis = today
                cal.set(Calendar.DAY_OF_MONTH, 1)
                Triple(
                    Tracker.dayKey(cal.timeInMillis), Tracker.dayKey(today),
                    fmt.format(Date(cal.timeInMillis)) + " - " + fmt.format(Date(today))
                )
            }
        }
    }

    private fun loadReports() {
        val r = rangeKeys(period)
        reportLabel = r.third
        reportMsg = "Loading..."
        render()
        loadUsers {
            db.collection("reports")
                .whereGreaterThanOrEqualTo("day", r.first)
                .whereLessThanOrEqualTo("day", r.second)
                .get()
                .addOnSuccessListener { q ->
                    val byUid = HashMap<String, Summary>()
                    for (d in q.documents) {
                        val uid = d.getString("uid") ?: continue
                        val s = byUid.getOrPut(uid) { Summary() }
                        s.total += (d.getLong("total") ?: 0L).toInt()
                        s.connected += (d.getLong("connected") ?: 0L).toInt()
                        s.m1 += (d.getLong("m1") ?: 0L).toInt()
                        s.m5 += (d.getLong("m5") ?: 0L).toInt()
                        s.m10 += (d.getLong("m10") ?: 0L).toInt()
                        s.m15 += (d.getLong("m15") ?: 0L).toInt()
                        s.talkSec += d.getLong("talkSec") ?: 0L
                    }
                    rows = users.filter { it.role == "user" }.map { ReportRow(it, byUid[it.uid] ?: Summary()) }
                    val t = Summary()
                    for (row in rows) {
                        t.total += row.s.total
                        t.connected += row.s.connected
                        t.m1 += row.s.m1
                        t.m5 += row.s.m5
                        t.m10 += row.s.m10
                        t.m15 += row.s.m15
                        t.talkSec += row.s.talkSec
                    }
                    total = t
                    reportMsg = ""
                    render()
                }
                .addOnFailureListener { e ->
                    reportMsg = "Could not load reports: " + (e.message ?: "")
                    render()
                }
        }
    }

    private fun loadConfig() {
        if (cfg != null || cfgLoading) return
        cfgLoading = true
        db.collection("config").document("app").get()
            .addOnSuccessListener { d ->
                cfg = d.data ?: HashMap<String, Any>()
                cfgLoading = false
                if (tab == 2) render()
            }
            .addOnFailureListener {
                cfgLoading = false
            }
    }

    /* ---------- tab 0: reports ---------- */

    private fun block(s: Summary): String {
        return "Total " + s.total + " | Connected " + s.connected + "\n" +
            "1+ min " + s.m1 + " | 5+ min " + s.m5 + " | 10+ min " + s.m10 + " | 15+ min " + s.m15 + "\n" +
            "Talk time " + Tracker.talk(s.talkSec)
    }

    private fun teamText(): String {
        val sb = StringBuilder()
        sb.append("*SP Dialer Team Report*\n")
        sb.append("Period: ").append(reportLabel).append("\n\n")
        for (r in rows) {
            sb.append("*").append(r.user.name).append("*\n").append(block(r.s)).append("\n\n")
        }
        sb.append("*Team total*\n").append(block(total))
        return sb.toString()
    }

    private fun drawReports() {
        heading("Team report")
        val seg = Ui.segmented(this, listOf("Today", "Yesterday", "7 days", "Month"), period) { i ->
            period = i
            loadReports()
        }
        val segLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        segLp.topMargin = dp(14)
        seg.layoutParams = segLp
        content.addView(seg)
        content.addView(Ui.label(this, reportLabel, 14f, Ui.muted(this), topDp = 10))

        if (reportMsg.isNotEmpty()) {
            content.addView(Ui.label(this, reportMsg, 14f, Ui.muted(this), topDp = 14))
            return
        }

        val sum = Ui.card(this, content, 14)
        sum.addView(Ui.label(this, "Team total", 16f, Ui.ink(this), true))
        sum.addView(Ui.label(this, block(total), 14f, Ui.ink(this), topDp = 6))
        sum.addView(Ui.button(this, "Copy team report", 0) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("SP Dialer team report", teamText()))
            toast("Report copied. Paste it in WhatsApp.")
        })

        if (rows.isEmpty()) {
            content.addView(Ui.label(this, "No employees yet. Add them in the Users tab.", 14f, Ui.muted(this), topDp = 14))
        }
        for (r in rows) {
            val card = Ui.card(this, content, 12)
            val title = if (r.user.active) r.user.name else r.user.name + " (disabled)"
            card.addView(Ui.label(this, title, 16f, Ui.ink(this), true))
            card.addView(Ui.label(this, "@" + r.user.username, 12f, Ui.muted(this)))
            card.addView(Ui.label(this, block(r.s), 14f, Ui.ink(this), topDp = 8))
        }
    }

    /* ---------- tab 1: users ---------- */

    private fun ago(ms: Long): String {
        val minutes = (System.currentTimeMillis() - ms) / 60000L
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            minutes < 1440 -> (minutes / 60).toString() + " h ago"
            else -> (minutes / 1440).toString() + " d ago"
        }
    }

    private fun phoneLine(u: UserRow): String {
        if (u.seenAt == 0L) return "Phone: never connected"
        val minutes = (System.currentTimeMillis() - u.seenAt) / 60000L
        return if (minutes <= 20) "Phone: online" else "Phone: last seen " + ago(u.seenAt)
    }

    private fun drawUsers() {
        heading("Users")

        val add = Ui.card(this, content, 14)
        add.addView(Ui.label(this, "Add user", 16f, Ui.ink(this), true))
        add.addView(Ui.label(this, "Only you can add users. Tell the employee their username and password.", 13f, Ui.muted(this), topDp = 4))
        val nameField = Ui.input(this, "Employee name")
        val userField = Ui.input(this, "Username (letters, numbers)")
        val passField = Ui.input(this, "Password (at least 6)")
        add.addView(nameField)
        add.addView(userField)
        add.addView(passField)
        val status = Ui.label(this, addStatus, 13f, Ui.muted(this), topDp = 10)
        val addBtn = Ui.button(this, "Add user", 0) {}
        addBtn.setOnClickListener {
            addBtn.isEnabled = false
            addStatus = ""
            status.setTextColor(Ui.muted(this))
            status.text = "Adding..."
            Auth.addUser(this, nameField.text.toString(), userField.text.toString(), passField.text.toString()) { error ->
                addBtn.isEnabled = true
                if (error == null) {
                    addStatus = "Added " + Auth.normalize(userField.text.toString()) + ". Give them the username and password."
                    loadUsers { render() }
                } else {
                    status.setTextColor(Ui.danger(this))
                    status.text = error
                }
            }
        }
        add.addView(addBtn)
        add.addView(status)

        if (users.isEmpty()) {
            content.addView(Ui.label(this, "No users yet.", 14f, Ui.muted(this), topDp = 14))
        }
        for (u in users) {
            val card = Ui.card(this, content, 12)
            card.addView(Ui.label(this, u.name, 16f, Ui.ink(this), true))
            val role = if (u.role == "admin") "Admin" else "User"
            card.addView(Ui.label(this, "@" + u.username + "  |  " + role, 12f, Ui.muted(this)))
            val state = if (u.active) "Active" else "Disabled"
            card.addView(
                Ui.label(
                    this, state + "  |  " + phoneLine(u), 13f,
                    if (u.active) Ui.accent(this) else Ui.danger(this), topDp = 6
                )
            )
            if (u.role != "admin") {
                val actions = LinearLayout(this)
                actions.orientation = LinearLayout.HORIZONTAL
                val toggle = Ui.button(this, if (u.active) "Disable" else "Enable", 1) { confirmToggle(u) }
                val remove = Ui.button(this, "Remove", 2) { confirmRemove(u) }
                val lpA = LinearLayout.LayoutParams(0, dp(48), 1f)
                lpA.topMargin = dp(12)
                toggle.layoutParams = lpA
                val lpB = LinearLayout.LayoutParams(0, dp(48), 1f)
                lpB.topMargin = dp(12)
                lpB.leftMargin = dp(8)
                remove.layoutParams = lpB
                actions.addView(toggle)
                actions.addView(remove)
                card.addView(actions)
            }
        }
    }

    private fun confirmToggle(u: UserRow) {
        val enabling = !u.active
        val text = if (enabling) "Enable " + u.name + "?" else "Disable " + u.name + "? They will be signed out and cannot use SP Dialer."
        AlertDialog.Builder(this)
            .setMessage(text)
            .setPositiveButton(if (enabling) "Enable" else "Disable") { _, _ ->
                Auth.setActive(u.uid, u.username, enabling) { error ->
                    if (error != null) toast(error)
                    loadUsers { render() }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmRemove(u: UserRow) {
        AlertDialog.Builder(this)
            .setMessage("Remove " + u.name + "? They lose all access. Their old reports stay in the database.")
            .setPositiveButton("Remove") { _, _ ->
                Auth.removeUser(u.uid, u.username) { error ->
                    if (error != null) toast(error)
                    loadUsers { render() }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /* ---------- tab 2: settings ---------- */

    private fun drawSettings() {
        heading("Settings")

        val look = Ui.card(this, content, 14)
        look.addView(Ui.label(this, "Appearance", 16f, Ui.ink(this), true))
        val seg = Ui.segmented(this, listOf("Auto", "Light", "Dark"), Theme.mode(this)) { i ->
            Theme.setMode(this, i)
            render()
        }
        val segLp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        segLp.topMargin = dp(12)
        seg.layoutParams = segLp
        look.addView(seg)

        val upd = Ui.card(this, content, 14)
        upd.addView(Ui.label(this, "Update notice", 16f, Ui.ink(this), true))
        upd.addView(
            Ui.label(
                this,
                "When you raise the version code, every phone shows \"Update available\" with your APK link.",
                13f, Ui.muted(this), topDp = 4
            )
        )
        val current = cfg
        val codeField = Ui.input(this, "Version code (a number, for example 7)")
        val nameField = Ui.input(this, "Version name (for example 3.1)")
        val urlField = Ui.input(this, "APK link (https://...)")
        val notesField = Ui.input(this, "What is new (short)")
        if (current != null) {
            val code = current["versionCode"]
            if (code is Number) codeField.setText(code.toLong().toString())
            nameField.setText((current["versionName"] as? String) ?: "")
            urlField.setText((current["apkUrl"] as? String) ?: "")
            notesField.setText((current["notes"] as? String) ?: "")
        }
        upd.addView(codeField)
        upd.addView(nameField)
        upd.addView(urlField)
        upd.addView(notesField)
        upd.addView(Ui.button(this, "Save update notice", 0) {
            saveConfig(codeField, nameField, urlField, notesField)
        })

        val acct = Ui.card(this, content, 14)
        acct.addView(Ui.label(this, "Signed in as " + Store.name(this) + " (admin)", 15f, Ui.ink(this), true))
        acct.addView(Ui.button(this, "Log out", 2) {
            AlertDialog.Builder(this)
                .setMessage("Log out from the admin area?")
                .setPositiveButton("Log out") { _, _ ->
                    Auth.logout(this)
                    startActivity(Intent(this, MainActivity::class.java))
                    finish()
                }
                .setNegativeButton("Cancel", null)
                .show()
        })
        val v = Ui.label(this, "Version " + versionName(), 12f, Ui.muted(this), topDp = 18)
        v.gravity = Gravity.CENTER
        content.addView(v)
    }

    private fun versionName(): String = packageManager.getPackageInfo(packageName, 0).versionName ?: ""

    private fun saveConfig(codeField: EditText, nameField: EditText, urlField: EditText, notesField: EditText) {
        val code = codeField.text.toString().trim().toLongOrNull()
        if (code == null || code < 1) {
            toast("Version code must be a number like 7.")
            return
        }
        val url = urlField.text.toString().trim()
        if (url.isNotEmpty() && !url.startsWith("https://")) {
            toast("The APK link must start with https://")
            return
        }
        val data = hashMapOf<String, Any>(
            "versionCode" to code,
            "versionName" to nameField.text.toString().trim(),
            "apkUrl" to url,
            "notes" to notesField.text.toString().trim()
        )
        db.collection("config").document("app").set(data, SetOptions.merge())
            .addOnSuccessListener {
                cfg = data
                Auth.audit("config_saved", "config/app", "versionCode " + code)
                toast("Saved.")
            }
            .addOnFailureListener { e -> toast("Could not save: " + (e.message ?: "")) }
    }
}

package com.sp.dialer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.provider.CallLog
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** One finished call. dur: seconds talked, 0 = not connected, -1 = could not be measured. */
data class Rec(val id: String, val number: String, val start: Long, val dur: Int)

/** A call we started that is still waiting for its entry in the phone's call history. */
data class Pend(val id: String, val number: String, val start: Long)

class Summary {
    var total = 0
    var connected = 0
    var m1 = 0
    var m5 = 0
    var m10 = 0
    var m15 = 0
    var talkSec = 0L
}

/**
 * Remembers every call started from SP Dialer, measures how long it lasted from the phone's call
 * history, keeps a local history per user (for the report in the app) and sends a per-day report
 * to Firestore (for the extension and for the admin).
 */
object Tracker {
    private const val PREFS = "sp_tracker"
    private const val TAG = "SPDialerTracker"
    private const val KEEP_DAYS = 100

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun uid(): String = FirebaseAuth.getInstance().currentUser?.uid ?: ""

    // Each user gets their own history on this phone.
    private fun key(base: String): String = base + "_" + uid()

    /* ---------- storage ---------- */

    fun history(c: Context): MutableList<Rec> {
        val out = mutableListOf<Rec>()
        if (uid().isEmpty()) return out
        try {
            val arr = JSONArray(prefs(c).getString(key("history"), "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Rec(o.getString("id"), o.getString("n"), o.getLong("s"), o.getInt("d")))
            }
        } catch (e: Exception) {
            Log.e(TAG, "could not read history", e)
        }
        return out
    }

    private fun saveHistory(c: Context, list: List<Rec>) {
        val cutoff = System.currentTimeMillis() - KEEP_DAYS * 86400000L
        val arr = JSONArray()
        for (r in list) {
            if (r.start < cutoff) continue
            val o = JSONObject()
            o.put("id", r.id)
            o.put("n", r.number)
            o.put("s", r.start)
            o.put("d", r.dur)
            arr.put(o)
        }
        prefs(c).edit().putString(key("history"), arr.toString()).apply()
    }

    private fun pending(c: Context): MutableList<Pend> {
        val out = mutableListOf<Pend>()
        if (uid().isEmpty()) return out
        try {
            val arr = JSONArray(prefs(c).getString(key("pending"), "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Pend(o.getString("id"), o.getString("n"), o.getLong("s")))
            }
        } catch (e: Exception) {
            Log.e(TAG, "could not read pending", e)
        }
        return out
    }

    private fun savePending(c: Context, list: List<Pend>) {
        val arr = JSONArray()
        for (p in list) {
            val o = JSONObject()
            o.put("id", p.id)
            o.put("n", p.number)
            o.put("s", p.start)
            arr.put(o)
        }
        prefs(c).edit().putString(key("pending"), arr.toString()).apply()
    }

    /** The name written on the report: what the user typed, otherwise the name the admin gave. */
    fun name(c: Context): String = prefs(c).getString(key("name"), null) ?: Store.name(c)

    fun setName(c: Context, value: String) {
        prefs(c).edit().putString(key("name"), value).apply()
    }

    /* ---------- tracking ---------- */

    fun addPending(c: Context, id: String, number: String, start: Long) {
        if (uid().isEmpty()) return
        val list = pending(c)
        list.add(Pend(id, number, start))
        savePending(c, list)
    }

    private class LogEntry(val number: String, val date: Long, val duration: Int)

    private fun readOutgoing(c: Context, since: Long): List<LogEntry> {
        val out = mutableListOf<LogEntry>()
        var cursor: Cursor? = null
        try {
            cursor = c.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.DURATION),
                CallLog.Calls.TYPE + " = ? AND " + CallLog.Calls.DATE + " >= ?",
                arrayOf(CallLog.Calls.OUTGOING_TYPE.toString(), since.toString()),
                CallLog.Calls.DATE + " ASC"
            )
            val cur = cursor
            if (cur != null) {
                while (cur.moveToNext()) {
                    out.add(LogEntry(cur.getString(0) ?: "", cur.getLong(1), cur.getInt(2)))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "could not read call log", e)
        } finally {
            cursor?.close()
        }
        return out
    }

    private fun digits(s: String): String = s.filter { it.isDigit() }

    private fun sameNumber(a: String, b: String): Boolean {
        val x = digits(a)
        val y = digits(b)
        if (x.isEmpty() || y.isEmpty()) return false
        val n = minOf(10, minOf(x.length, y.length))
        return x.takeLast(n) == y.takeLast(n)
    }

    /** Returns true while some calls are still waiting for their call-history entry. */
    fun processPending(c: Context): Boolean {
        if (uid().isEmpty()) return false
        val pend = pending(c)
        if (pend.isEmpty()) return false
        val now = System.currentTimeMillis()
        val canRead = c.checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED
        val log = if (canRead) readOutgoing(c, pend.minOf { it.start } - 15000L) else emptyList()

        val used = HashSet<Long>()
        val remaining = mutableListOf<Pend>()
        val finished = mutableListOf<Rec>()
        for (p in pend.sortedBy { it.start }) {
            val match = log.firstOrNull {
                it.date >= p.start - 15000L && !used.contains(it.date) && sameNumber(it.number, p.number)
            }
            if (match != null) {
                used.add(match.date)
                finished.add(Rec(p.id, p.number, p.start, match.duration))
            } else if (!canRead && now - p.start > 60000L) {
                finished.add(Rec(p.id, p.number, p.start, -1))
            } else if (now - p.start > 4 * 3600000L) {
                finished.add(Rec(p.id, p.number, p.start, -1))
            } else {
                remaining.add(p)
            }
        }
        if (finished.isNotEmpty()) {
            val all = history(c)
            all.addAll(finished)
            saveHistory(c, all)
            savePending(c, remaining)
            push(c, finished)
        }
        return remaining.isNotEmpty()
    }

    /* ---------- sending to Firestore ---------- */

    private fun push(c: Context, finished: List<Rec>) {
        val me = uid()
        if (me.isEmpty()) return
        val db = FirebaseFirestore.getInstance()
        for (r in finished) {
            val upd = hashMapOf<String, Any>("duration" to r.dur, "connected" to (r.dur > 0))
            db.collection("users").document(me).collection("calls").document(r.id).update(upd)
        }
        val days = finished.map { dayKey(it.start) }.toSet()
        for (d in days) uploadDay(c, me, d)
    }

    fun dayKey(ms: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))

    private fun dayRange(day: String): Pair<Long, Long> {
        val cal = Calendar.getInstance()
        cal.time = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(day) ?: Date()
        val start = cal.timeInMillis
        cal.add(Calendar.DAY_OF_MONTH, 1)
        return Pair(start, cal.timeInMillis)
    }

    private fun uploadDay(c: Context, me: String, day: String) {
        val range = dayRange(day)
        val s = summary(c, range.first, range.second)
        val data = hashMapOf<String, Any>(
            "uid" to me,
            "day" to day,
            "orgId" to Store.orgId(c),
            "total" to s.total,
            "connected" to s.connected,
            "m1" to s.m1,
            "m5" to s.m5,
            "m10" to s.m10,
            "m15" to s.m15,
            "talkSec" to s.talkSec,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        FirebaseFirestore.getInstance().collection("reports").document(me + "_" + day)
            .set(data, SetOptions.merge())
    }

    /* ---------- reports ---------- */

    fun summary(c: Context, from: Long, to: Long): Summary {
        val s = Summary()
        for (r in history(c)) {
            if (r.start < from || r.start >= to) continue
            s.total++
            if (r.dur > 0) {
                s.connected++
                s.talkSec += r.dur.toLong()
                if (r.dur >= 60) s.m1++
                if (r.dur >= 300) s.m5++
                if (r.dur >= 600) s.m10++
                if (r.dur >= 900) s.m15++
            }
        }
        return s
    }

    fun talk(sec: Long): String {
        if (sec < 60) return sec.toString() + "s"
        val h = sec / 3600
        val m = (sec % 3600) / 60
        return if (h > 0) h.toString() + "h " + m + "m" else m.toString() + "m"
    }

    /** WhatsApp friendly text (*bold* works in WhatsApp). */
    fun reportText(name: String, label: String, s: Summary): String {
        val sb = StringBuilder()
        sb.append("*SP Dialer Report*\n")
        if (name.isNotBlank()) sb.append("Name: ").append(name.trim()).append("\n")
        sb.append("Date: ").append(label).append("\n\n")
        sb.append("Total calls: ").append(s.total).append("\n")
        sb.append("Connected: ").append(s.connected).append("\n")
        sb.append("1+ min: ").append(s.m1).append("\n")
        sb.append("5+ min: ").append(s.m5).append("\n")
        sb.append("10+ min: ").append(s.m10).append("\n")
        sb.append("15+ min: ").append(s.m15).append("\n")
        sb.append("Talk time: ").append(talk(s.talkSec))
        return sb.toString()
    }
}

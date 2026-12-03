package com.sp.dialer

import android.content.Context
import java.util.UUID

/** Small things this phone remembers: who is signed in (for quick screens) and a device id. */
object Store {
    private fun prefs(c: Context) = c.getSharedPreferences("sp_dialer", Context.MODE_PRIVATE)

    fun deviceId(c: Context): String {
        val saved = prefs(c).getString("deviceId", null)
        if (saved != null) return saved
        val fresh = UUID.randomUUID().toString()
        prefs(c).edit().putString("deviceId", fresh).apply()
        return fresh
    }

    fun setProfile(c: Context, p: Auth.Profile) {
        prefs(c).edit()
            .putString("uid", p.uid)
            .putString("username", p.username)
            .putString("name", p.name)
            .putString("role", p.role)
            .putString("orgId", p.orgId)
            .apply()
    }

    fun uid(c: Context): String? = prefs(c).getString("uid", null)
    fun username(c: Context): String = prefs(c).getString("username", "") ?: ""
    fun name(c: Context): String = prefs(c).getString("name", "") ?: ""
    fun role(c: Context): String? = prefs(c).getString("role", null)
    fun orgId(c: Context): String = prefs(c).getString("orgId", "default") ?: "default"

    fun clearProfile(c: Context) {
        prefs(c).edit().remove("uid").remove("username").remove("name").remove("role").remove("orgId").apply()
    }

    fun setLogoutReason(c: Context, reason: String) {
        prefs(c).edit().putString("logoutReason", reason).apply()
    }

    fun takeLogoutReason(c: Context): String? {
        val r = prefs(c).getString("logoutReason", null)
        if (r != null) prefs(c).edit().remove("logoutReason").apply()
        return r
    }
}

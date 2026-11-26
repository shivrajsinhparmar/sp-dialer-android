package com.sp.dialer

import android.content.Context

/** Remembers the pairing code this phone is connected with. */
object Store {
    private fun prefs(c: Context) = c.getSharedPreferences("sp_dialer", Context.MODE_PRIVATE)

    fun code(c: Context): String? = prefs(c).getString("code", null)

    fun setCode(c: Context, value: String?) {
        val edit = prefs(c).edit()
        if (value == null) edit.remove("code") else edit.putString("code", value)
        edit.apply()
    }
}

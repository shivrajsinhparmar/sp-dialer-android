package com.sp.dialer

import android.content.Context
import android.content.res.Configuration

/** Light / dark choice. Mode: 0 = follow the phone (Auto), 1 = Light, 2 = Dark. */
object Theme {
    private fun prefs(c: Context) = c.getSharedPreferences("sp_theme", Context.MODE_PRIVATE)

    fun mode(c: Context): Int = prefs(c).getInt("mode", 0)

    fun setMode(c: Context, mode: Int) {
        prefs(c).edit().putInt("mode", mode).apply()
    }

    fun isDark(c: Context): Boolean {
        return when (mode(c)) {
            1 -> false
            2 -> true
            else -> (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
    }
}

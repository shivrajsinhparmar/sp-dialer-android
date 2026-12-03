package com.sp.dialer

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.util.Locale

/** Help for phones that stop background apps (Xiaomi, Oppo, Vivo, Samsung ...). */
object OemGuide {

    private fun brand(): String = Build.MANUFACTURER.lowercase(Locale.ROOT)

    private fun isXiaomi(): Boolean = brand().let { it.contains("xiaomi") || it.contains("redmi") || it.contains("poco") }
    private fun isOppo(): Boolean = brand().let { it.contains("oppo") || it.contains("realme") }
    private fun isVivo(): Boolean = brand().let { it.contains("vivo") || it.contains("iqoo") }
    private fun isHuawei(): Boolean = brand().let { it.contains("huawei") || it.contains("honor") }
    private fun isSamsung(): Boolean = brand().contains("samsung")
    private fun isOnePlus(): Boolean = brand().contains("oneplus")

    fun brandName(): String {
        val m = Build.MANUFACTURER
        return if (m.isEmpty()) "your phone" else m.substring(0, 1).uppercase(Locale.ROOT) + m.substring(1)
    }

    fun steps(): String {
        val common = "Do not swipe SP Dialer away from recent apps. "
        return when {
            isXiaomi() ->
                common + "\n\n1. Settings > Apps > Manage apps > SP Dialer > Autostart: ON.\n" +
                    "2. Same page > Other permissions: \"Display pop-up windows while running in the background\": Allow.\n" +
                    "3. Same page > Battery saver: No restrictions.\n" +
                    "4. In recent apps, lock SP Dialer (long press the card > Lock)."
            isOppo() ->
                common + "\n\n1. Settings > Apps > App management > SP Dialer > Allow auto-launch: ON.\n" +
                    "2. Same page > Battery usage: Allow background activity: ON.\n" +
                    "3. Allow \"Pop-ups while running in the background\" if you see it.\n" +
                    "4. Lock SP Dialer in recent apps."
            isVivo() ->
                common + "\n\n1. Settings > Apps > Autostart > SP Dialer: ON.\n" +
                    "2. Settings > Battery > Background power consumption: SP Dialer > Allow high background power use.\n" +
                    "3. Allow \"Display pop-up windows while running in the background\".\n" +
                    "4. Lock SP Dialer in recent apps."
            isSamsung() ->
                common + "\n\n1. Settings > Apps > SP Dialer > Battery: Unrestricted.\n" +
                    "2. Settings > Battery > Background usage limits: remove SP Dialer from \"Sleeping apps\" and add it to \"Never sleeping apps\".\n" +
                    "3. Settings > Apps > SP Dialer > Appear on top: ON."
            isHuawei() ->
                common + "\n\n1. Settings > Battery > App launch > SP Dialer: Manage manually.\n" +
                    "2. Turn ON Auto-launch, Secondary launch and Run in background."
            isOnePlus() ->
                common + "\n\n1. Settings > Apps > SP Dialer > Battery usage: Don't optimize.\n" +
                    "2. Settings > Battery > Battery optimization: SP Dialer > Don't optimize.\n" +
                    "3. Lock SP Dialer in recent apps."
            else ->
                common + "\n\n1. Settings > Apps > SP Dialer > Battery: Unrestricted.\n" +
                    "2. Allow Autostart / Run in background if your phone has such an option.\n" +
                    "3. Allow \"Display over other apps\" (the Allow buttons in this app)."
        }
    }

    /** Opens the brand's own autostart / battery screen if we know it, otherwise the app info page. */
    fun open(ctx: Context) {
        val list = mutableListOf<ComponentName>()
        when {
            isXiaomi() -> list.add(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
            isOppo() -> {
                list.add(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"))
                list.add(ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"))
            }
            isVivo() -> {
                list.add(ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"))
                list.add(ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"))
            }
            isHuawei() -> list.add(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"))
            isOnePlus() -> list.add(ComponentName("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"))
            isSamsung() -> list.add(ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"))
        }
        for (c in list) {
            try {
                val i = Intent()
                i.component = c
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
                return
            } catch (e: Exception) {
                // this phone does not have that screen, try the next one
            }
        }
        try {
            val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        } catch (e: Exception) {
            // nothing more we can open
        }
    }
}

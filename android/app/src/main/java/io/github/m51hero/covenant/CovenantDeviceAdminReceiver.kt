package io.github.m51hero.covenant

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class CovenantDeviceAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) = record(context, "device_admin_enabled")
    override fun onDisabled(context: Context, intent: Intent) = record(context, "device_admin_disabled")

    private fun record(context: Context, event: String) {
        Log.i(TAG, event)
        val prefs = context.getSharedPreferences(MainActivity.STATE_PREFS, Context.MODE_PRIVATE)
        val old = prefs.getString(MainActivity.KEY_EVENTS, "") ?: ""
        val recent = (old.lines().filter(String::isNotBlank) + event).takeLast(MAX_EVENTS)
        prefs.edit().putString(MainActivity.KEY_EVENTS, recent.joinToString("\n")).apply()
    }

    companion object {
        private const val TAG = "CovenantDeviceAdmin"
        private const val MAX_EVENTS = 40
    }
}

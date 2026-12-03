package com.bro.assistant

import android.content.Context
import android.content.Intent
import android.os.BatteryManager

object DeviceTools {
    @JvmStatic
    fun battery(context: Context): String {
        val manager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return if (level >= 0) "$level%" else "Unavailable"
    }

    @JvmStatic
    fun openSettings(context: Context) {
        context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

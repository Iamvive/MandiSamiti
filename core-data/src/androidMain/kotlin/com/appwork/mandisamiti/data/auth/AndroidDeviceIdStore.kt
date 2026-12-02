package com.appwork.mandisamiti.data.auth

import android.content.Context
import java.util.UUID

/** One id per install. It survives logout, and a reinstall makes a new one (that phone then verifies by OTP again). */
class AndroidDeviceIdStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("mandisamiti_device", Context.MODE_PRIVATE)

    fun get(): String = synchronized(LOCK) {
        prefs.getString(KEY, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY, it).commit()
        }
    }

    private companion object {
        val LOCK = Any()
        const val KEY = "device_id"
    }
}

package com.aacharyashri.medpulsesms

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Encrypted on-device storage for the sign-in and a short activity log. */
class Store(context: Context) {
    private val prefs: SharedPreferences = run {
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            context, "medpulse_sms_secure", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    var loginEmail: String
        get() = prefs.getString("email", "") ?: ""
        set(v) = prefs.edit().putString("email", v).apply()
    var password: String
        get() = prefs.getString("password", "") ?: ""
        set(v) = prefs.edit().putString("password", v).apply()
    var token: String
        get() = prefs.getString("token", "") ?: ""
        set(v) = prefs.edit().putString("token", v).apply()
    var displayName: String
        get() = prefs.getString("name", "") ?: ""
        set(v) = prefs.edit().putString("name", v).apply()

    /** Auto-create "tomorrow's appointment" reminders. */
    var autoAppointmentReminders: Boolean
        get() = prefs.getBoolean("auto_appt", true)
        set(v) = prefs.edit().putBoolean("auto_appt", v).apply()
    /** Auto-text staff when their leave / HR request is actioned. */
    var autoStaffUpdates: Boolean
        get() = prefs.getBoolean("auto_staff", true)
        set(v) = prefs.edit().putBoolean("auto_staff", v).apply()
    /** Auto-text patients when their record changes on the website. */
    var autoPatientUpdates: Boolean
        get() = prefs.getBoolean("auto_patient", true)
        set(v) = prefs.edit().putBoolean("auto_patient", v).apply()
    /** Only changes made after this phone signed in are ever texted. */
    var sinceMillis: Long
        get() = prefs.getLong("since", 0L)
        set(v) = prefs.edit().putLong("since", v).apply()
    /** Hour of day (0-23) after which tomorrow's reminders are queued. */
    var reminderHour: Int
        get() = prefs.getInt("reminder_hour", 17)
        set(v) = prefs.edit().putInt("reminder_hour", v).apply()

    val isSignedIn: Boolean get() = loginEmail.isNotBlank() && password.isNotBlank()

    fun signOut() { prefs.edit().clear().apply() }

    fun log(line: String) {
        val stamp = SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault()).format(Date())
        val all = (prefs.getString("log", "") ?: "").lines().filter { it.isNotBlank() }
        val next = (listOf("$stamp  $line") + all).take(120).joinToString("\n")
        prefs.edit().putString("log", next).apply()
    }
    fun logText(): String = prefs.getString("log", "") ?: ""
    fun clearLog() { prefs.edit().remove("log").apply() }

    var lastSync: String
        get() = prefs.getString("last_sync", "never") ?: "never"
        set(v) = prefs.edit().putString("last_sync", v).apply()
    var sentToday: Int
        get() = prefs.getInt("sent_today_${today()}", 0)
        set(v) = prefs.edit().putInt("sent_today_${today()}", v).apply()

    private fun today() = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
}

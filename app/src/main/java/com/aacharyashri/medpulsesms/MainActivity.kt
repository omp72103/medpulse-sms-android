package com.aacharyashri.medpulsesms

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private lateinit var store: Store

    private val askSms = registerForActivityResult(ActivityResultContracts.RequestPermission()) { render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = Store(this)

        findViewById<Button>(R.id.btnLogin).setOnClickListener { signIn() }
        findViewById<Button>(R.id.btnPermission).setOnClickListener { askSms.launch(Manifest.permission.SEND_SMS) }
        findViewById<Button>(R.id.btnBattery).setOnClickListener {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        findViewById<Button>(R.id.btnSync).setOnClickListener {
            SyncWorker.syncNow(this)
            store.log("Manual sync started")
            Toast.makeText(this, "Syncing…", Toast.LENGTH_SHORT).show()
            findViewById<TextView>(R.id.txtLog).postDelayed({ render() }, 4000)
        }
        findViewById<Button>(R.id.btnTest).setOnClickListener { sendTest() }
        findViewById<Button>(R.id.btnCheck).setOnClickListener {
            toast("Checking connection…")
            lifecycleScope.launch {
                val lines = withContext(Dispatchers.IO) { Api(store).diagnose() }
                lines.forEach { store.log(it) }
                android.app.AlertDialog.Builder(this@MainActivity).setTitle("Connection check")
                    .setMessage(lines.joinToString("\n\n")).setPositiveButton("OK", null).show()
                render()
            }
        }
        findViewById<Button>(R.id.btnLogout).setOnClickListener {
            SyncWorker.cancel(this); store.signOut(); render()
        }
        findViewById<CheckBox>(R.id.chkAppt).setOnCheckedChangeListener { _, v -> store.autoAppointmentReminders = v }
        findViewById<CheckBox>(R.id.chkPatient).setOnCheckedChangeListener { _, v -> store.autoPatientUpdates = v }
        findViewById<CheckBox>(R.id.chkStaff).setOnCheckedChangeListener { _, v -> store.autoStaffUpdates = v }
        findViewById<EditText>(R.id.inputHour).setOnFocusChangeListener { v, focused ->
            if (!focused) (v as EditText).text.toString().toIntOrNull()?.takeIf { it in 0..23 }?.let { store.reminderHour = it }
        }
    }

    override fun onResume() { super.onResume(); render(); if (store.isSignedIn) SyncWorker.syncNow(this) }

    private fun signIn() {
        val id = findViewById<EditText>(R.id.inputId).text.toString().trim()
        val pwd = findViewById<EditText>(R.id.inputPassword).text.toString()
        if (id.isEmpty() || pwd.isEmpty()) return toast("Enter your mobile / email and password")
        val btn = findViewById<Button>(R.id.btnLogin)
        btn.isEnabled = false
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val api = Api(store)
                    val email = if (id.contains("@")) id else api.emailForMobile(id) ?: throw ApiException(404, "No staff login found for that mobile number")
                    api.login(email, pwd)
                    if (store.sinceMillis == 0L) store.sinceMillis = System.currentTimeMillis()
                    runCatching { store.displayName = api.me().optString("full_name") }
                }
            }
            btn.isEnabled = true
            result.onSuccess {
                SyncWorker.schedule(this@MainActivity)
                store.log("Signed in")
                render()
            }.onFailure { toast(it.message ?: "Sign-in failed") }
        }
    }

    private fun sendTest() {
        val input = EditText(this).apply { hint = "10-digit mobile"; inputType = android.text.InputType.TYPE_CLASS_PHONE }
        android.app.AlertDialog.Builder(this).setTitle("Send a test SMS").setView(input)
            .setPositiveButton("Send") { _, _ ->
                val number = input.text.toString()
                lifecycleScope.launch {
                    val err = withContext(Dispatchers.IO) { SmsSender.send(this@MainActivity, number, "Test message from the Aacharyashri Chikitsalay SMS app. SMS sending works.") }
                    toast(err ?: "Test SMS sent")
                    store.log(if (err == null) "Test SMS sent to $number" else "Test failed: $err")
                    render()
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun render() {
        val signedIn = store.isSignedIn
        findViewById<LinearLayout>(R.id.loginBox).visibility = if (signedIn) android.view.View.GONE else android.view.View.VISIBLE
        findViewById<LinearLayout>(R.id.dashBox).visibility = if (signedIn) android.view.View.VISIBLE else android.view.View.GONE
        if (!signedIn) return

        val smsOk = ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
        val pm = getSystemService(PowerManager::class.java)
        val batteryOk = pm.isIgnoringBatteryOptimizations(packageName)

        findViewById<TextView>(R.id.txtWho).text = "Signed in: ${store.displayName.ifBlank { store.loginEmail }}"
        findViewById<TextView>(R.id.txtStatus).text = "Last sync: ${store.lastSync}  ·  Sent today: ${store.sentToday}\nChecks the website every 15 minutes."
        findViewById<TextView>(R.id.txtPermission).text = buildString {
            if (!smsOk) append("SMS permission is OFF — no messages can be sent.\n")
            if (!batteryOk) append("Battery saver may pause syncing — tap 'Keep running in background'.")
        }
        findViewById<Button>(R.id.btnPermission).visibility = if (smsOk) android.view.View.GONE else android.view.View.VISIBLE
        findViewById<Button>(R.id.btnBattery).visibility = if (batteryOk) android.view.View.GONE else android.view.View.VISIBLE
        findViewById<CheckBox>(R.id.chkAppt).isChecked = store.autoAppointmentReminders
        findViewById<CheckBox>(R.id.chkPatient).isChecked = store.autoPatientUpdates
        findViewById<CheckBox>(R.id.chkStaff).isChecked = store.autoStaffUpdates
        findViewById<EditText>(R.id.inputHour).setText(store.reminderHour.toString())
        findViewById<TextView>(R.id.txtLog).text = store.logText().ifBlank { "Nothing yet." }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}

package com.aacharyashri.medpulsesms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

private const val HOSPITAL = "Aacharyashri Chikitsalay"
private const val MAX_PER_RUN = 40
private const val MAX_ATTEMPTS = 3

/**
 * One sync pass:
 *  1. queue tomorrow's appointment reminders (patients) and leave / HR-request
 *     updates (staff) straight from the web app's data,
 *  2. send everything waiting in the web app's SMS queue (SmsOutbox) from this
 *     phone's SIM, marking each message sent / failed so the website sees it.
 */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val store = Store(applicationContext)
        if (!store.isSignedIn) return@withContext Result.success()
        if (ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            store.log("SMS permission missing — open the app and allow it")
            return@withContext Result.success()
        }
        val api = Api(store)
        try {
            runCatching { if (store.token.isBlank()) api.login(store.loginEmail, store.password) }
            if (store.autoAppointmentReminders) queueAppointmentReminders(api, store)
            val rules = EventRules(api, store)
            if (store.autoPatientUpdates) rules.runPatientRules()
            if (store.autoStaffUpdates) rules.runStaffRules()
            sendPending(api, store)
            store.lastSync = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(Date())
            Result.success()
        } catch (e: ApiException) {
            store.log("Sync error: ${e.message}")
            if (e.code == 401 || e.code == 403) Result.success() else Result.retry()
        } catch (e: Exception) {
            store.log("Sync error: ${e.message}")
            Result.retry()
        }
    }

    private fun isoNow(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())

    private fun alreadyQueued(api: Api, relatedId: String, category: String): Boolean =
        api.list("SmsOutbox", JSONObject().put("related_id", relatedId).put("category", category), limit = 1).isNotEmpty()

    private fun enqueue(api: Api, to: String, name: String, type: String, category: String, text: String, relEntity: String, relId: String) {
        api.create("SmsOutbox", JSONObject()
            .put("to_mobile", to).put("recipient_name", name).put("recipient_type", type)
            .put("category", category).put("message", text).put("status", "pending")
            .put("related_entity", relEntity).put("related_id", relId).put("queued_by_name", "Android app"))
    }

    /** Tomorrow's scheduled appointments → one reminder per patient, after the configured hour. */
    private fun queueAppointmentReminders(api: Api, store: Store) {
        val now = Calendar.getInstance()
        if (now.get(Calendar.HOUR_OF_DAY) < store.reminderHour) return
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val tomorrow = fmt.format(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }.time)
        val appts = api.list("Appointment", JSONObject().put("date", tomorrow).put("status", "scheduled"), limit = 200)
        for (a in appts) {
            val id = a.optString("id")
            if (id.isBlank() || alreadyQueued(api, id, "appointment_reminder")) continue
            val patientId = a.optString("patient_id")
            val phone = if (patientId.isBlank()) "" else
                api.list("Patient", JSONObject().put("id", patientId), limit = 1).firstOrNull()?.optString("phone").orEmpty()
            if (phone.isBlank()) continue
            val time = a.optString("time").let { if (it.isBlank()) "" else " at $it" }
            val text = "Dear ${a.optString("patient_name")}, reminder: your appointment with ${a.optString("doctor_name")} " +
                "is tomorrow ($tomorrow)$time at $HOSPITAL. Please carry your previous reports. To reschedule, call the hospital."
            enqueue(api, phone, a.optString("patient_name"), "patient", "appointment_reminder", text, "Appointment", id)
            store.log("Queued reminder for ${a.optString("patient_name")}")
        }
    }

    /** Send what's waiting in the queue; mark each message so the website shows the result. */
    private suspend fun sendPending(api: Api, store: Store) {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (hour >= 21 || hour < 7) { store.log("Quiet hours (9 pm - 7 am) — messages wait until morning"); return }
        val pending = api.list("SmsOutbox", JSONObject().put("status", "pending"), sort = "created_date", limit = MAX_PER_RUN)
        val nowIso = isoNow()
        var sent = 0
        for (m in pending) {
            val after = m.optString("send_after")
            if (after.isNotBlank() && after != "null" && after > nowIso) continue
            val id = m.optString("id")
            val attempts = m.optInt("attempts", 0) + 1
            // Claim it first so a second phone / overlapping run can't double-send.
            api.update("SmsOutbox", id, JSONObject().put("status", "sending").put("attempts", attempts))
            val err = SmsSender.send(applicationContext, m.optString("to_mobile"), m.optString("message"))
            if (err == null) {
                api.update("SmsOutbox", id, JSONObject().put("status", "sent").put("sent_at", isoNow()).put("error", ""))
                store.sentToday = store.sentToday + 1
                sent++
                store.log("Sent to ${m.optString("recipient_name").ifBlank { m.optString("to_mobile") }}")
            } else {
                val isFinal = attempts >= MAX_ATTEMPTS
                api.update("SmsOutbox", id, JSONObject().put("status", if (isFinal) "failed" else "pending").put("error", err))
                store.log("${if (isFinal) "FAILED" else "Retry later"}: ${m.optString("to_mobile")} — $err")
            }
            delay(1500) // be gentle with the carrier's rate limit
        }
        if (sent > 0) store.log("Sync done — $sent sent")
    }

    companion object {
        private const val PERIODIC = "medpulse_sms_periodic"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        fun syncNow(context: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("medpulse_sms_now", ExistingWorkPolicy.REPLACE, req)
        }

        fun cancel(context: Context) = WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
    }
}

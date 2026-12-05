package com.aacharyashri.medpulsesms

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

private const val HOSPITAL = "Aacharyashri Chikitsalay"

/**
 * Turns changes made in the website into text messages for the number on the
 * affected record. Each rule watches one entity; the message is keyed by
 * record id + the fields that matter, so a change is texted exactly once and a
 * later change (e.g. rescheduled again) is texted again with the latest values.
 *
 * Only records changed since this phone signed in (and within 3 days) are
 * considered, so old history is never blasted out.
 */
class EventRules(private val api: Api, private val store: Store) {

    private val utc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    private val cutoff = maxOf(store.sinceMillis, System.currentTimeMillis() - 3L * 24 * 3600 * 1000)
    private val phoneCache = HashMap<String, String>()

    private fun recent(r: JSONObject): Boolean {
        val s = r.optString("updated_date").ifBlank { r.optString("created_date") }.take(19)
        return runCatching { utc.parse(s)!!.time >= cutoff }.getOrDefault(false)
    }

    private fun queued(relatedId: String, category: String) =
        api.list("SmsOutbox", JSONObject().put("related_id", relatedId).put("category", category), limit = 1).isNotEmpty()

    private fun enqueue(phone: String, name: String, type: String, category: String, text: String, entity: String, key: String) {
        api.create("SmsOutbox", JSONObject()
            .put("to_mobile", phone).put("recipient_name", name).put("recipient_type", type)
            .put("category", category).put("message", text).put("status", "pending")
            .put("related_entity", entity).put("related_id", key).put("queued_by_name", "Android app"))
        store.log("Queued $category for ${name.ifBlank { phone }}")
    }

    private fun patientPhone(patientId: String): String {
        if (patientId.isBlank()) return ""
        return phoneCache.getOrPut(patientId) {
            val p = api.list("Patient", JSONObject().put("id", patientId), limit = 1).firstOrNull()
            p?.optString("phone").orEmpty().ifBlank { p?.optString("phone_secondary").orEmpty() }.let { if (it == "null") "" else it }
        }
    }

    private fun staffPhone(staffId: String): String {
        if (staffId.isBlank()) return ""
        return phoneCache.getOrPut("staff:$staffId") {
            api.list("Staff", JSONObject().put("id", staffId), limit = 1).firstOrNull()?.optString("phone").orEmpty().let { if (it == "null") "" else it }
        }
    }

    private fun changed(entity: String, status: JSONObject? = null, limit: Int = 60): List<JSONObject> =
        api.list(entity, status ?: JSONObject(), sort = "-updated_date", limit = limit).filter { recent(it) }

    private fun str(o: JSONObject, k: String) = o.optString(k).let { if (it == "null") "" else it }

    // ---- Patients -------------------------------------------------------

    /** New patient registered → welcome with the UHID. */
    fun patientRegistrations() {
        for (p in api.list("Patient", JSONObject(), sort = "-created_date", limit = 40).filter { r ->
            runCatching { utc.parse(str(r, "created_date").take(19))!!.time >= cutoff }.getOrDefault(false)
        }) {
            val key = "${p.optString("id")}:registered"
            if (queued(key, "patient_registered")) continue
            val phone = str(p, "phone").ifBlank { str(p, "phone_secondary") }
            if (phone.isBlank()) continue
            val name = "${str(p, "first_name")} ${str(p, "last_name")}".trim()
            enqueue(phone, name, "patient", "patient_registered",
                "Dear $name, you are registered at $HOSPITAL. Your patient ID (UHID) is ${str(p, "patient_id")}. Please quote it on every visit.",
                "Patient", key)
        }
    }

    /** Appointment booked / rescheduled / cancelled / completed. */
    fun appointments() {
        for (a in changed("Appointment")) {
            val status = str(a, "status")
            val date = str(a, "date"); val time = str(a, "time")
            val key = "${a.optString("id")}:$status:$date:$time"
            if (queued(key, "appointment_update")) continue
            val phone = patientPhone(str(a, "patient_id")); if (phone.isBlank()) continue
            val name = str(a, "patient_name")
            val doctor = str(a, "doctor_name")
            val when_ = if (time.isBlank()) date else "$date at $time"
            val text = when (status) {
                "scheduled" -> "Dear $name, your appointment with $doctor is confirmed for $when_" +
                    (str(a, "token_number").takeIf { it.isNotBlank() }?.let { " (token $it)" } ?: "") + ". — $HOSPITAL"
                "cancelled" -> "Dear $name, your appointment with $doctor on $when_ has been cancelled. Please call $HOSPITAL to rebook."
                "completed" -> "Dear $name, thank you for visiting $HOSPITAL today. Wishing you good health."
                else -> continue // checked_in / in_consultation are in-hospital steps, no text
            }
            enqueue(phone, name, "patient", "appointment_update", text, "Appointment", key)
        }
    }

    /** Lab / radiology report finished. */
    fun labReports() {
        for (t in changed("LabTest", JSONObject().put("status", "completed"))) {
            val key = "${t.optString("id")}:completed"
            if (queued(key, "lab_report_ready")) continue
            val phone = str(t, "phone").ifBlank { patientPhone(str(t, "patient_id")) }; if (phone.isBlank()) continue
            val name = str(t, "patient_name")
            enqueue(phone, name, "patient", "lab_report_ready",
                "Dear $name, your ${str(t, "test_name")} report is ready. Please collect it from $HOSPITAL or ask your doctor.",
                "LabTest", key)
        }
    }

    /** Prescription finalised → tell the patient, including the follow-up date. */
    fun prescriptions() {
        for (rx in changed("Prescription", JSONObject().put("status", JSONObject().put("\$in", JSONArray(listOf("finalized", "shared")))))) {
            val key = "${rx.optString("id")}:${str(rx, "status")}"
            if (queued(key, "prescription")) continue
            val phone = patientPhone(str(rx, "patient_id")); if (phone.isBlank()) continue
            val name = str(rx, "patient_name")
            val follow = str(rx, "follow_up_date").let { if (it.isBlank()) "" else " Your follow-up is on $it." }
            val link = str(rx, "pdf_url").let { if (it.isBlank()) "" else " Prescription: $it" }
            enqueue(phone, name, "patient", "prescription",
                "Dear $name, your prescription from ${str(rx, "doctor_name")} is ready.$follow$link — $HOSPITAL",
                "Prescription", key)
        }
    }

    /** IPD admitted / discharged. */
    fun admissions() {
        for (a in changed("Admission")) {
            val status = str(a, "status")
            if (status != "admitted" && status != "discharged") continue
            val key = "${a.optString("id")}:$status"
            val category = if (status == "admitted") "admission" else "discharge"
            if (queued(key, category)) continue
            val phone = patientPhone(str(a, "patient_id")); if (phone.isBlank()) continue
            val name = str(a, "patient_name")
            val text = if (status == "admitted")
                "Dear $name, you have been admitted to $HOSPITAL (ward ${str(a, "ward")}, bed ${str(a, "bed_number")}). Admission no: ${str(a, "admission_number")}."
            else
                "Dear $name, you have been discharged from $HOSPITAL. " +
                    (str(a, "after_discharge_notes").takeIf { it.isNotBlank() }?.let { "Advice: ${it.take(180)} " } ?: "") + "Get well soon."
            enqueue(phone, name, "patient", category, text, "Admission", key)
        }
    }

    // ---- Staff ----------------------------------------------------------

    fun leaveDecisions() {
        for (l in changed("LeaveRequest", JSONObject().put("status", JSONObject().put("\$in", JSONArray(listOf("approved", "rejected")))))) {
            val key = "${l.optString("id")}:${str(l, "status")}"
            if (queued(key, "leave_update")) continue
            val phone = staffPhone(str(l, "staff_id")); if (phone.isBlank()) continue
            enqueue(phone, str(l, "staff_name"), "staff", "leave_update",
                "Hello ${str(l, "staff_name")}, your leave request (${str(l, "from_date")} to ${str(l, "to_date")}) has been ${str(l, "status").uppercase()} by HR. — $HOSPITAL",
                "LeaveRequest", key)
        }
    }

    fun hrRequests() {
        val open = JSONObject().put("status", JSONObject().put("\$in", JSONArray(listOf("in_review", "approved", "rejected", "resolved"))))
        for (h in changed("HRRequest", open)) {
            val key = "${h.optString("id")}:${str(h, "status")}"
            if (queued(key, "hr_request_update")) continue
            val phone = staffPhone(str(h, "staff_id")); if (phone.isBlank()) continue
            val note = str(h, "hr_response").let { if (it.isBlank()) "" else " HR note: $it" }
            enqueue(phone, str(h, "staff_name"), "staff", "hr_request_update",
                "Hello ${str(h, "staff_name")}, your HR request \"${str(h, "subject")}\" is now ${str(h, "status").replace('_', ' ').uppercase()}.$note — $HOSPITAL",
                "HRRequest", key)
        }
    }

    fun runPatientRules() {
        patientRegistrations(); appointments(); labReports(); prescriptions(); admissions()
    }
    fun runStaffRules() { leaveDecisions(); hrRequests() }
}

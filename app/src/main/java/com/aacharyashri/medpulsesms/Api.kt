package com.aacharyashri.medpulsesms

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class ApiException(val code: Int, message: String) : Exception(message)

/**
 * Minimal client for the hospital web app's Base44 backend — the same data the
 * website uses, so both stay in sync. Plain HttpURLConnection, no extra libs.
 */
class Api(private val store: Store) {
    private val base = "${BuildConfig.BASE44_URL}/api/apps/${BuildConfig.BASE44_APP_ID}"

    private fun request(method: String, path: String, body: JSONObject? = null, auth: Boolean = true): String {
        val conn = URL(base + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 20000
        conn.readTimeout = 30000
        conn.setRequestProperty("Accept", "application/json")
        if (auth && store.token.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer ${store.token}")
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use(BufferedReader::readText) ?: ""
        if (code !in 200..299) throw ApiException(code, "HTTP $code: ${text.take(200)}")
        return text
    }

    /** Runs [block]; on 401 signs in again once and retries. */
    private fun <T> withAuth(block: () -> T): T = try {
        block()
    } catch (e: ApiException) {
        if (e.code == 401 && store.isSignedIn) { login(store.loginEmail, store.password); block() } else throw e
    }

    fun login(email: String, password: String) {
        val res = JSONObject(request("POST", "/auth/login", JSONObject().put("email", email).put("password", password), auth = false))
        val token = res.optString("access_token").ifBlank { res.optString("token") }
        if (token.isBlank()) throw ApiException(401, "Sign-in failed")
        store.token = token
        store.loginEmail = email
        store.password = password
    }

    /** Staff sign in with mobile + password: look the login email up from the mobile number. */
    fun emailForMobile(mobile: String): String? {
        val digits = mobile.filter { it.isDigit() }.takeLast(10)
        val rows = list("StaffLogin", JSONObject().put("mobile", digits), limit = 1, auth = false)
        val row = rows.firstOrNull() ?: return null
        if (!row.optBoolean("is_active", true)) throw ApiException(403, "This login has been disabled")
        return row.optString("email").ifBlank { null }
    }

    fun me(): JSONObject = JSONObject(withAuth { request("GET", "/entities/User/me") })

    fun list(entity: String, query: JSONObject = JSONObject(), sort: String = "-created_date", limit: Int = 100, auth: Boolean = true): List<JSONObject> {
        val q = URLEncoder.encode(query.toString(), "UTF-8")
        val path = "/entities/$entity?q=$q&sort=${URLEncoder.encode(sort, "UTF-8")}&limit=$limit"
        fun get(pth: String) = if (auth) withAuth { request("GET", pth) } else request("GET", pth, auth = false)
        // Older/newer Base44 deployments expose the list route at either path.
        val text = try { get(path) } catch (e: ApiException) {
            if (e.code == 404 || e.code == 405) get(path.replaceFirst("?", "/v2/list?")) else throw e
        }
        val trimmed = text.trim()
        val arr = if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed).optJSONArray("items") ?: JSONArray()
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    fun create(entity: String, data: JSONObject): JSONObject =
        JSONObject(withAuth { request("POST", "/entities/$entity", data) })

    fun update(entity: String, id: String, data: JSONObject): JSONObject =
        JSONObject(withAuth { request("PUT", "/entities/$entity/$id", data) })

    /** One-tap health check shown in the app: sign-in, read and write access to the queue. */
    fun diagnose(): List<String> {
        val out = ArrayList<String>()
        fun step(name: String, block: () -> String) {
            out.add(try { "OK    $name — ${block()}" } catch (e: Exception) { "FAIL  $name — ${e.message}" })
        }
        step("Sign in") { if (store.token.isBlank()) login(store.loginEmail, store.password); "token received" }
        step("Read SmsOutbox") { "${list("SmsOutbox", limit = 1).size} row(s) visible" }
        step("Read Patient") { "${list("Patient", limit = 1).size} row(s) visible" }
        step("Read Appointment") { "${list("Appointment", limit = 1).size} row(s) visible" }
        step("Write SmsOutbox") {
            val r = create("SmsOutbox", JSONObject().put("to_mobile", "0000000000").put("message", "connection test").put("status", "cancelled").put("category", "other"))
            "created ${r.optString("id")}"
        }
        return out
    }
}

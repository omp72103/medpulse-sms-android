package com.aacharyashri.medpulsesms

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Sends real SMS through the phone's own SIM and reports whether every part was accepted. */
object SmsSender {
    fun normalize(number: String): String {
        val digits = number.filter { it.isDigit() }
        return when {
            digits.length == 10 -> "+91$digits"
            digits.length == 12 && digits.startsWith("91") -> "+$digits"
            digits.length > 10 -> "+$digits"
            else -> ""
        }
    }

    /** Blocking — call from a background thread. Returns null on success, or an error message. */
    fun send(context: Context, number: String, message: String): String? {
        val to = normalize(number)
        if (to.isEmpty()) return "Invalid mobile number"
        val manager: SmsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            context.getSystemService(SmsManager::class.java) else @Suppress("DEPRECATION") SmsManager.getDefault()

        val parts = manager.divideMessage(message)
        val action = "com.aacharyashri.medpulsesms.SENT.${UUID.randomUUID()}"
        val latch = CountDownLatch(parts.size)
        val failed = AtomicBoolean(false)
        var failReason = ""

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (resultCode != Activity.RESULT_OK) {
                    failed.set(true)
                    failReason = when (resultCode) {
                        SmsManager.RESULT_ERROR_NO_SERVICE -> "No mobile network"
                        SmsManager.RESULT_ERROR_RADIO_OFF -> "Airplane mode / radio off"
                        SmsManager.RESULT_ERROR_NULL_PDU -> "Bad message"
                        else -> "Carrier refused the message (code $resultCode)"
                    }
                }
                latch.countDown()
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            val sentIntents = ArrayList<PendingIntent>()
            repeat(parts.size) {
                sentIntents.add(
                    PendingIntent.getBroadcast(
                        context, it, Intent(action).setPackage(context.packageName),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                )
            }
            manager.sendMultipartTextMessage(to, null, parts, sentIntents, null)
            if (!latch.await(45, TimeUnit.SECONDS)) return "Timed out waiting for the carrier"
            return if (failed.get()) failReason else null
        } catch (e: SecurityException) {
            return "SMS permission not granted"
        } catch (e: Exception) {
            return e.message ?: "Could not send"
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }
}

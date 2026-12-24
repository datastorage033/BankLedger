package com.personal.bankledger

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class ReportWorker(
    context: Context,
    params: WorkerParameters
) : Worker(context, params) {

    companion object {
        private const val WORK_NAME = "bank_ledger_schedule_work"
        private const val PREFS_NAME = "bank_ledger_prefs"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<ReportWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }

        fun sendTelegramMessage(token: String, chatId: String, text: String): Pair<Boolean, String> {
            val cleanToken = token.trim()
            val cleanChatId = chatId.trim()
            if (cleanToken.isEmpty() || cleanChatId.isEmpty()) {
                return Pair(false, "Bot Token বা Chat ID দেওয়া নেই।")
            }

            return try {
                val base = "https" + "://api.telegram.org/bot"
                val url = URL("$base$cleanToken/sendMessage")
                val payload = JSONObject()
                    .put("chat_id", cleanChatId)
                    .put("text", text)

                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 12000
                    readTimeout = 15000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }
                conn.outputStream.use { os ->
                    os.write(payload.toString().toByteArray(Charsets.UTF_8))
                }

                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                conn.disconnect()

                if (code in 200..299) {
                    Pair(true, "টেলিগ্রামে সফলভাবে পাঠানো হয়েছে।")
                } else {
                    val desc = try {
                        JSONObject(body).optString("description", body.take(120))
                    } catch (_: Exception) {
                        body.take(120)
                    }
                    Pair(false, "Telegram এরর (HTTP $code): $desc")
                }
            } catch (e: Exception) {
                Pair(false, "নেটওয়ার্ক এরর: ${e.message ?: "অজানা সমস্যা"}")
            }
        }
    }

    override fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("auto_enabled", true)) return Result.success()

        val hasSmsPerm = ContextCompat.checkSelfPermission(
            applicationContext,
            Manifest.permission.READ_SMS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasSmsPerm) return Result.success()

        val token = prefs.getString("bot_token", "").orEmpty().trim()
        val chatId = prefs.getString("chat_id", "").orEmpty().trim()
        if (token.isEmpty() || chatId.isEmpty()) return Result.success()

        val now = Calendar.getInstance()
        val year = now.get(Calendar.YEAR)
        val month = now.get(Calendar.MONTH) + 1
        val day = now.get(Calendar.DAY_OF_MONTH)
        val hour = now.get(Calendar.HOUR_OF_DAY)

        val engine = SmsLedgerEngine(applicationContext)
        val stamp = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US).format(Date())

        // 1st of month (9 AM onward; catch-up window up to 3rd if offline)
        if ((day == 1 && hour >= 9) || day in 2..3) {
            val key = "sent_monthly_${year}_${month}"
            if (!prefs.getBoolean(key, false)) {
                val report = engine.buildMonthlyClosingReport(now)
                val (ok, msg) = sendTelegramMessage(token, chatId, report.text)
                if (ok) {
                    prefs.edit()
                        .putBoolean(key, true)
                        .putString("last_sent_info", "১ তারিখের রিপোর্ট পাঠানো হয়েছে: $stamp")
                        .apply()
                } else {
                    prefs.edit().putString("last_sent_info", "ব্যর্থ ($stamp): $msg").apply()
                    return Result.retry()
                }
            }
        }

        // 20th of month (8 PM onward; catch-up window up to 22nd if offline)
        if ((day == 20 && hour >= 20) || day in 21..22) {
            val key = "sent_mid_${year}_${month}"
            if (!prefs.getBoolean(key, false)) {
                val report = engine.buildMidMonthReport(now)
                val (ok, msg) = sendTelegramMessage(token, chatId, report.text)
                if (ok) {
                    prefs.edit()
                        .putBoolean(key, true)
                        .putString("last_sent_info", "২০ তারিখের রিপোর্ট পাঠানো হয়েছে: $stamp")
                        .apply()
                } else {
                    prefs.edit().putString("last_sent_info", "ব্যর্থ ($stamp): $msg").apply()
                    return Result.retry()
                }
            }
        }

        return Result.success()
    }
}

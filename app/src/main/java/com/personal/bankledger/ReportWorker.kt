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

    data class UpdateCheckResult(
        val status: String, // UP_TO_DATE, UPDATE_AVAILABLE, PRIVATE_OR_EMPTY, ERROR
        val message: String,
        val latestTag: String? = null,
        val downloadUrl: String? = null
    )

    companion object {
        private const val WORK_NAME = "bank_ledger_monthly_work"
        const val PREFS_NAME = "bank_ledger_prefs"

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
                return Pair(false, "সেটিংস ট্যাবে Telegram Bot Token ও Chat ID দেওয়া নেই।")
            }

            return try {
                val url = URL("https://api.telegram.org/bot$cleanToken/sendMessage")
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

        fun checkLatestGitHubRelease(repo: String, currentVersionCode: Int, currentVersionName: String): UpdateCheckResult {
            val cleanRepo = repo.trim().removePrefix("https://github.com/").trim('/')
            if (!cleanRepo.contains("/")) {
                return UpdateCheckResult("ERROR", "সঠিক GitHub Repo (username/repo) দিন।")
            }

            return try {
                val url = URL("https://api.github.com/repos/$cleanRepo/releases/latest")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10000
                    readTimeout = 12000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "BankLedger-Android")
                }
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                conn.disconnect()

                if (code == 404 || code == 401 || code == 403) {
                    return UpdateCheckResult(
                        "PRIVATE_OR_EMPTY",
                        "অটো-চেক বন্ধ (রিপো Private থাকলে বা Release না থাকলে Public করার পর লাইভ স্ট্যাটাস দেখাবে)।"
                    )
                }
                if (code !in 200..299) {
                    return UpdateCheckResult("ERROR", "আপডেট যাচাই ব্যর্থ (HTTP $code)।")
                }

                val json = JSONObject(body)
                val tag = json.optString("tag_name", "").trim()
                val htmlUrl = json.optString("html_url", "https://github.com/$cleanRepo/releases")

                var apkUrl: String? = null
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = a.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = a.optString("browser_download_url", "")
                            break
                        }
                    }
                }

                val remoteBuild = tag.substringAfterLast('.', "").filter { it.isDigit() }.toIntOrNull() ?: 0
                if (remoteBuild > currentVersionCode) {
                    UpdateCheckResult(
                        status = "UPDATE_AVAILABLE",
                        message = "🔔 নতুন আপডেট এসেছে: $tag — ওপরের বাটনে ট্যাপ করে আপডেট করুন।",
                        latestTag = tag,
                        downloadUrl = apkUrl?.ifBlank { htmlUrl } ?: htmlUrl
                    )
                } else {
                    UpdateCheckResult(
                        status = "UP_TO_DATE",
                        message = "✅ আপনি সর্বশেষ আপডেটেই আছেন (v$currentVersionName • Build $currentVersionCode)",
                        latestTag = tag,
                        downloadUrl = htmlUrl
                    )
                }
            } catch (_: Exception) {
                UpdateCheckResult("ERROR", "ইন্টারনেট সংযোগ না থাকায় আপডেট যাচাই করা যায়নি।")
            }
        }
    }

    override fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("telegram_auto_enabled", false)) return Result.success()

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

        if ((day == 1 && hour >= 9) || day in 2..3) {
            val key = "sent_monthly_v21_${year}_${month}"
            if (!prefs.getBoolean(key, false)) {
                val disabledAccounts = HashSet(prefs.getStringSet("disabled_accounts", emptySet()) ?: emptySet())
                val excludedTxIds = HashSet(prefs.getStringSet("excluded_tx_ids", emptySet()) ?: emptySet())
                val options = SmsLedgerEngine.FilterOptions(disabledAccounts, excludedTxIds)

                val engine = SmsLedgerEngine(applicationContext)
                val summary = engine.buildPreviousMonthSummary(options, now)
                val stamp = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US).format(Date())

                val (ok, msg) = sendTelegramMessage(token, chatId, summary.reportText)
                if (ok) {
                    prefs.edit()
                        .putBoolean(key, true)
                        .putString("last_sent_info", "১ তারিখের অটো রিপোর্ট পাঠানো হয়েছে: $stamp")
                        .apply()
                } else {
                    prefs.edit()
                        .putString("last_sent_info", "পাঠানো ব্যর্থ ($stamp): $msg")
                        .apply()
                    return Result.retry()
                }
            }
        }

        return Result.success()
    }
}

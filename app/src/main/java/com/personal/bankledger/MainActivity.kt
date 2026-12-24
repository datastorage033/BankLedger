package com.personal.bankledger

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private companion object {
        const val PREFS_NAME = "bank_ledger_prefs"
    }

    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var engine: SmsLedgerEngine
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var permBadge: TextView
    private lateinit var grantPermBtn: Button
    private lateinit var tokenInput: EditText
    private lateinit var chatIdInput: EditText
    private lateinit var autoSwitch: SwitchCompat
    private lateinit var statusView: TextView
    private lateinit var outputView: TextView

    private val smsPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshPermissionUi()
        if (granted) {
            toast("SMS পারমিশন চালু হয়েছে। এখন প্রিভিউ টেস্ট করুন।")
            if (prefs.getBoolean("auto_enabled", true)) {
                ReportWorker.schedule(this)
            }
        } else {
            toast("হিসাব করার জন্য READ_SMS পারমিশন প্রয়োজন।")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        engine = SmsLedgerEngine(this)

        val rootScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0B0E14"))
            isFillViewport = true
            fitsSystemWindows = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(28))
        }

        // Header
        root.addView(TextView(this).apply {
            text = "BankLedger"
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F3F4F6"))
        })
        root.addView(TextView(this).apply {
            text = "Prime Bank + EBL অফলাইন SMS হিসাব → Telegram"
            textSize = 12.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(2), 0, dp(14))
        })

        // Card 1: Permission & Schedule
        val statusCard = makeCard()
        permBadge = TextView(this).apply {
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
        }
        statusCard.addView(permBadge)

        grantPermBtn = makeButton("SMS পারমিশন দিন", "#2563EB").apply {
            setOnClickListener { smsPermLauncher.launch(Manifest.permission.READ_SMS) }
        }
        statusCard.addView(grantPermBtn, lpTop(8))

        val autoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        autoRow.addView(TextView(this).apply {
            text = "অটো রিপোর্ট (২০ তারিখ রাত ৮টা ও ১ তারিখ সকাল ৯টা)"
            textSize = 13f
            setTextColor(Color.parseColor("#E2E8F0"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        autoSwitch = SwitchCompat(this).apply {
            isChecked = prefs.getBoolean("auto_enabled", true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("auto_enabled", checked).apply()
                if (checked) {
                    ReportWorker.schedule(this@MainActivity)
                    toast("অটো শিডিউল চালু হয়েছে।")
                } else {
                    ReportWorker.cancel(this@MainActivity)
                    toast("অটো শিডিউল বন্ধ করা হয়েছে।")
                }
            }
        }
        autoRow.addView(autoSwitch)
        statusCard.addView(autoRow, lpTop(10))

        statusView = TextView(this).apply {
            textSize = 11.5f
            setTextColor(Color.parseColor("#60A5FA"))
            text = prefs.getString("last_sent_info", "সর্বশেষ স্ট্যাটাস: এখনো কোনো অটো রিপোর্ট পাঠানো হয়নি।")
        }
        statusCard.addView(statusView, lpTop(8))

        val batteryBtn = makeButton("OriginOS ব্যাটারি সেটিংস খুলুন", "#1E293B").apply {
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:$packageName")
                    })
                } catch (_: Exception) {
                }
            }
        }
        statusCard.addView(batteryBtn, lpTop(8))
        root.addView(statusCard, lpBottom(12))

        // Card 2: Telegram Credentials (Stored ONLY on phone)
        val tgCard = makeCard()
        tgCard.addView(sectionTitle("Telegram বট সেটআপ (শুধু ফোনেই সেভ থাকবে)"))

        tokenInput = makeInput("Telegram Bot Token (যেমন: 123456:ABC...)", isPassword = true).apply {
            setText(prefs.getString("bot_token", ""))
        }
        tgCard.addView(tokenInput, lpTop(6))

        chatIdInput = makeInput("আপনার Telegram Chat ID (যেমন: 123456789)", isPassword = false).apply {
            setText(prefs.getString("chat_id", ""))
        }
        tgCard.addView(chatIdInput, lpTop(8))

        val saveBtn = makeButton("Telegram তথ্য সেভ করুন", "#059669").apply {
            setOnClickListener {
                val t = tokenInput.text.toString().trim()
                val c = chatIdInput.text.toString().trim()
                if (t.isEmpty() || c.isEmpty()) {
                    toast("Bot Token এবং Chat ID দুটিই লিখুন।")
                    return@setOnClickListener
                }
                prefs.edit().putString("bot_token", t).putString("chat_id", c).apply()
                if (autoSwitch.isChecked) ReportWorker.schedule(this@MainActivity)
                toast("Telegram সেটিংস ফোনে সেভ হয়েছে।")
            }
        }
        tgCard.addView(saveBtn, lpTop(10))
        root.addView(tgCard, lpBottom(12))

        // Card 3: Preview & Manual Test
        val actionCard = makeCard()
        actionCard.addView(sectionTitle("হিসাব যাচাই ও ম্যানুয়াল টেস্ট"))

        val previewRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnPrevMid = makeButton("প্রিভিউ: ২০ তারিখ", "#1D4ED8").apply {
            setOnClickListener { runReportAction(isMonthly = false, sendToTelegram = false) }
        }
        val btnPrevMonth = makeButton("প্রিভিউ: ১ তারিখ", "#1D4ED8").apply {
            setOnClickListener { runReportAction(isMonthly = true, sendToTelegram = false) }
        }
        previewRow.addView(btnPrevMid, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        previewRow.addView(btnPrevMonth, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        actionCard.addView(previewRow, lpTop(8))

        val sendRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnSendMid = makeButton("টেলিগ্রামে পাঠান (২০)", "#0F766E").apply {
            setOnClickListener { runReportAction(isMonthly = false, sendToTelegram = true) }
        }
        val btnSendMonth = makeButton("টেলিগ্রামে পাঠান (১)", "#0F766E").apply {
            setOnClickListener { runReportAction(isMonthly = true, sendToTelegram = true) }
        }
        sendRow.addView(btnSendMid, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        sendRow.addView(btnSendMonth, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        actionCard.addView(sendRow, lpTop(8))

        val btnAudit = makeButton("অডিট লগ (কোন কোন SMS ধরা হয়েছে দেখুন)", "#334155").apply {
            setOnClickListener { runAuditAction() }
        }
        actionCard.addView(btnAudit, lpTop(8))
        root.addView(actionCard, lpBottom(12))

        // Card 4: Output Preview Box
        val outCard = makeCard()
        outCard.addView(sectionTitle("রিপোর্ট / অডিট আউটপুট"))
        outputView = TextView(this).apply {
            text = "ওপরের যেকোনো 'প্রিভিউ' বা 'অডিট লগ' বাটনে চাপলে এখানে ফলাফল দেখাবে।"
            textSize = 13f
            setTextColor(Color.parseColor("#E2E8F0"))
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextIsSelectable(true)
        }
        outCard.addView(outputView, lpTop(6))
        root.addView(outCard)

        rootScroll.addView(root)
        setContentView(rootScroll)

        refreshPermissionUi()
        if (prefs.getBoolean("auto_enabled", true)) {
            ReportWorker.schedule(this)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionUi()
        statusView.text = prefs.getString("last_sent_info", statusView.text.toString())
    }

    private fun hasSmsPerm(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    private fun refreshPermissionUi() {
        val ok = hasSmsPerm()
        permBadge.text = if (ok) "✅ SMS পারমিশন চালু আছে (মাত্র ২ পারমিশন: SMS + Internet)" else "⚠️ SMS পারমিশন দেওয়া হয়নি"
        permBadge.setTextColor(Color.parseColor(if (ok) "#34D399" else "#FBBF24"))
        grantPermBtn.visibility = if (ok) View.GONE else View.VISIBLE
    }

    private fun runReportAction(isMonthly: Boolean, sendToTelegram: Boolean) {
        if (!hasSmsPerm()) {
            toast("আগে SMS পারমিশন দিন।")
            smsPermLauncher.launch(Manifest.permission.READ_SMS)
            return
        }
        outputView.text = "SMS ইনবক্স পড়া হচ্ছে..."
        executor.execute {
            val report = if (isMonthly) engine.buildMonthlyClosingReport() else engine.buildMidMonthReport()
            if (!sendToTelegram) {
                mainHandler.post {
                    outputView.text = "${report.text}\n\n(মোট বিশ্লেষিত লেনদেন: ${report.txCount}টি)"
                }
                return@execute
            }

            val token = prefs.getString("bot_token", "").orEmpty().trim()
            val chatId = prefs.getString("chat_id", "").orEmpty().trim()
            val (ok, msg) = ReportWorker.sendTelegramMessage(token, chatId, report.text)
            mainHandler.post {
                outputView.text = "${report.text}\n\n──────────────\nTelegram স্ট্যাটাস: $msg"
                toast(msg)
                if (ok) {
                    statusView.text = "ম্যানুয়াল টেস্ট সফল হয়েছে।"
                }
            }
        }
    }

    private fun runAuditAction() {
        if (!hasSmsPerm()) {
            toast("আগে SMS পারমিশন দিন।")
            smsPermLauncher.launch(Manifest.permission.READ_SMS)
            return
        }
        outputView.text = "গত ৬০ দিনের ব্যাংক SMS যাচাই করা হচ্ছে..."
        executor.execute {
            val audit = engine.buildAuditLog(60)
            mainHandler.post { outputView.text = audit }
        }
    }

    private fun makeCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#131822"))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.parseColor("#252E40"))
        }
    }

    private fun sectionTitle(title: String): TextView = TextView(this).apply {
        text = title
        textSize = 13.5f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor("#F1F5F9"))
    }

    private fun makeInput(hintText: String, isPassword: Boolean): EditText = EditText(this).apply {
        hint = hintText
        setHintTextColor(Color.parseColor("#64748B"))
        setTextColor(Color.WHITE)
        textSize = 13.5f
        setPadding(dp(12), dp(10), dp(12), dp(10))
        inputType = if (isPassword) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        } else {
            InputType.TYPE_CLASS_TEXT
        }
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#0D1118"))
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), Color.parseColor("#252E40"))
        }
    }

    private fun makeButton(label: String, hexColor: String): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        setTextColor(Color.WHITE)
        setPadding(dp(10), dp(10), dp(10), dp(10))
        background = GradientDrawable().apply {
            setColor(Color.parseColor(hexColor))
            cornerRadius = dp(10).toFloat()
        }
    }

    private fun lpTop(topDp: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(topDp) }

    private fun lpBottom(bottomDp: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = dp(bottomDp) }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}

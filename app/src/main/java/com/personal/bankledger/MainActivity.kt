package com.personal.bankledger

import android.Manifest
import android.app.DatePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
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
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private companion object {
        const val DEFAULT_REPO = "datastorage033/BankLedger"
    }

    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var engine: SmsLedgerEngine
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val dateFmt = SimpleDateFormat("dd MMM yyyy", Locale.US)
    private val txTimeFmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.US)

    private var fromCal: Calendar = Calendar.getInstance()
    private var toCal: Calendar = Calendar.getInstance()
    private var currentSummary: SmsLedgerEngine.LedgerSummary? = null
    private var currentAuditFilter = "ALL"

    // Navigation pages & tabs
    private lateinit var pageDashboard: ScrollView
    private lateinit var pageAudit: ScrollView
    private lateinit var pageSettings: ScrollView
    private lateinit var navDash: LinearLayout
    private lateinit var navAudit: LinearLayout
    private lateinit var navSettings: LinearLayout

    // Dashboard Views
    private lateinit var permBanner: LinearLayout
    private lateinit var fromDateBtn: TextView
    private lateinit var toDateBtn: TextView
    private lateinit var heroPeriodText: TextView
    private lateinit var heroOpeningVal: TextView
    private lateinit var heroExpenseVal: TextView
    private lateinit var heroClosingVal: TextView
    private lateinit var heroCreditPill: TextView
    private lateinit var breakdownContainer: LinearLayout
    private lateinit var balancesContainer: LinearLayout
    private lateinit var reportPreviewText: TextView
    private lateinit var sendTgDashBtn: Button

    // Audit Views
    private lateinit var auditHeaderText: TextView
    private lateinit var auditListContainer: LinearLayout
    private val filterChipViews = LinkedHashMap<String, TextView>()

    // Settings Views
    private lateinit var mfsSwitch: SwitchCompat
    private lateinit var cardSwitch: SwitchCompat
    private lateinit var tgAutoSwitch: SwitchCompat
    private lateinit var tokenInput: EditText
    private lateinit var chatIdInput: EditText
    private lateinit var repoInput: EditText
    private lateinit var tgStatusView: TextView

    private val smsPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshPermissionBanner()
        if (granted) {
            toast("SMS পারমিশন চালু হয়েছে। হিসাব লোড হচ্ছে...")
            loadCurrentRangeData()
        } else {
            toast("হিসাব দেখার জন্য SMS পড়ার অনুমতি প্রয়োজন।")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        prefs = getSharedPreferences(ReportWorker.PREFS_NAME, Context.MODE_PRIVATE)
        engine = SmsLedgerEngine(this)
        setPresetCurrentMonth(reload = false)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A0E17"))
            fitsSystemWindows = true
        }

        root.addView(buildTopBar())

        val contentFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        pageDashboard = buildDashboardPage()
        pageAudit = buildAuditPage()
        pageSettings = buildSettingsPage()

        contentFrame.addView(pageDashboard)
        contentFrame.addView(pageAudit)
        contentFrame.addView(pageSettings)
        root.addView(contentFrame)

        root.addView(buildBottomNav())
        setContentView(root)

        switchTab(0)
        refreshPermissionBanner()
        syncTelegramSchedule()

        if (hasSmsPerm()) {
            loadCurrentRangeData()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionBanner()
        tgStatusView.text = prefs.getString("last_sent_info", "সর্বশেষ টেলিগ্রাম স্ট্যাটাস: এখনো কোনো অটো রিপোর্ট পাঠানো হয়নি।")
    }

    // ---- Top App Bar ----

    private fun buildTopBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0F1523"))
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }

        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = "BankLedger"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F8FAFC"))
        })
        titleRow.addView(TextView(this).apply {
            text = "v${BuildConfig.VERSION_NAME}"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = roundedBg("#1E3A5F", "#2563EB", 99)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
        })
        left.addView(titleRow)
        left.addView(TextView(this).apply {
            text = "সকল ব্যাংক, কার্ড ও MFS অফলাইন হিসাব"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
        })

        val refreshBtn = TextView(this).apply {
            text = "↻ রিফ্রেশ"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = roundedBg("#1B2436", "#2C3B55", 10)
            setOnClickListener {
                if (hasSmsPerm()) loadCurrentRangeData()
                else smsPermLauncher.launch(Manifest.permission.READ_SMS)
            }
        }

        bar.addView(left)
        bar.addView(refreshBtn)
        return bar
    }

    // ---- Tab 1: Dashboard ----

    private fun buildDashboardPage(): ScrollView {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(20))
        }

        // Permission Warning Banner
        permBanner = makeCard("#271A10", "#92400E").apply {
            addView(TextView(this@MainActivity).apply {
                text = "SMS পড়ার অনুমতি প্রয়োজন"
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#FBBF24"))
            })
            addView(TextView(this@MainActivity).apply {
                text = "আপনার ফোনের ব্যাংক ও MFS SMS সম্পূর্ণ অফলাইনে হিসাব করতে READ_SMS পারমিশন দিন।"
                textSize = 12f
                setTextColor(Color.parseColor("#FDE68A"))
                setPadding(0, dp(4), 0, dp(10))
            })
            addView(makeBtn("SMS পারমিশন চালু করুন", "#D97706") {
                smsPermLauncher.launch(Manifest.permission.READ_SMS)
            })
        }
        col.addView(permBanner, lpBottom(12))

        // Date Range Card
        val dateCard = makeCard()
        dateCard.addView(sectionLabel("সময়সীমা নির্বাচন (From – To Date)"))

        val pickerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fromDateBtn = makeDatePill { pickDate(isFrom = true) }
        toDateBtn = makeDatePill { pickDate(isFrom = false) }
        val arrow = TextView(this).apply {
            text = "→"
            textSize = 16f
            setTextColor(Color.parseColor("#64748B"))
            setPadding(dp(8), 0, dp(8), 0)
        }
        pickerRow.addView(fromDateBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        pickerRow.addView(arrow)
        pickerRow.addView(toDateBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        dateCard.addView(pickerRow, lpTop(8))

        // Quick Preset Chips
        val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chipRow.addView(makeQuickChip("চলতি মাস") { setPresetCurrentMonth(reload = true) })
        chipRow.addView(makeQuickChip("গত মাস") { setPresetLastMonth(reload = true) })
        chipRow.addView(makeQuickChip("শেষ ৭ দিন") { setPresetDays(7) })
        chipRow.addView(makeQuickChip("শেষ ৩০ দিন") { setPresetDays(30) })
        chipScroll.addView(chipRow)
        dateCard.addView(chipScroll, lpTop(10))
        col.addView(dateCard, lpBottom(12))

        // Hero Financial Summary Card
        val heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#172554"), Color.parseColor("#0F172A"))
            ).apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#2563EB"))
            }
        }
        heroPeriodText = TextView(this).apply {
            text = "হিসাব লোড হচ্ছে..."
            textSize = 11.5f
            setTextColor(Color.parseColor("#93C5FD"))
        }
        heroCard.addView(heroPeriodText)

        heroCard.addView(TextView(this).apply {
            text = "ওপেনিং ব্যালেন্স"
            textSize = 12f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, dp(8), 0, 0)
        })
        heroOpeningVal = TextView(this).apply {
            text = "0 টাকা"
            textSize = 26f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        heroCard.addView(heroOpeningVal)

        heroCreditPill = TextView(this).apply {
            textSize = 11.5f
            setTextColor(Color.parseColor("#34D399"))
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = roundedBg("#064E3B", "#059669", 99)
            visibility = View.GONE
        }
        heroCard.addView(heroCreditPill, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) })

        val metricsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val expBox = makeMetricSubCard("মোট খরচ", "#FCA5A5")
        heroExpenseVal = expBox.second
        val closeBox = makeMetricSubCard("ক্লোজিং নগদ ব্যালেন্স", "#6EE7B7")
        heroClosingVal = closeBox.second

        metricsRow.addView(expBox.first, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        metricsRow.addView(closeBox.first, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        heroCard.addView(metricsRow, lpTop(14))
        col.addView(heroCard, lpBottom(12))

        // Expense Breakdown Card
        val breakCard = makeCard()
        breakCard.addView(sectionLabel("খরচের খাতভিত্তিক ব্রেকডাউন"))
        breakdownContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        breakCard.addView(breakdownContainer, lpTop(8))
        col.addView(breakCard, lpBottom(12))

        // Account Balances Card
        val balCard = makeCard()
        balCard.addView(sectionLabel("অ্যাকাউন্ট ও কার্ড ব্যালেন্স (To Date পর্যন্ত)"))
        balancesContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        balCard.addView(balancesContainer, lpTop(8))
        col.addView(balCard, lpBottom(12))

        // Full Text Summary & Share/Telegram Actions
        val reportCard = makeCard()
        reportCard.addView(sectionLabel("টেক্সট রিপোর্ট প্রিভিউ"))
        reportPreviewText = TextView(this).apply {
            text = "তারিখ নির্বাচন করলে এখানে সম্পূর্ণ রিপোর্ট দেখাবে।"
            textSize = 12.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextIsSelectable(true)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = roundedBg("#0A0E17", "#1E293B", 12)
        }
        reportCard.addView(reportPreviewText, lpTop(8))

        val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val copyBtn = makeBtn("রিপোর্ট কপি", "#334155") { copyCurrentReport() }
        sendTgDashBtn = makeBtn("টেলিগ্রামে পাঠান", "#0F766E") { sendCurrentReportToTelegram() }
        actionRow.addView(copyBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        actionRow.addView(sendTgDashBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        reportCard.addView(actionRow, lpTop(10))
        col.addView(reportCard)

        scroll.addView(col)
        updateDateButtonsUi()
        return scroll
    }

    // ---- Tab 2: Transactions / Audit ----

    private fun buildAuditPage(): ScrollView {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(20))
        }

        val topCard = makeCard()
        auditHeaderText = TextView(this).apply {
            text = "লেনদেনের তালিকা ও অডিট"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F1F5F9"))
        }
        topCard.addView(auditHeaderText)
        topCard.addView(TextView(this).apply {
            text = "অটো ফিল্টার হওয়া ট্রান্সফার ও কার্ড বিল এখানে যাচাই করতে পারবেন।"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(2), 0, dp(8))
        })

        val fScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val fRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val filters = listOf(
            "ALL" to "সব",
            "EXPENSE" to "খরচ",
            "INCOME" to "নতুন জমা",
            "CARD" to "কার্ড",
            "FILTERED" to "ট্রান্সফার/কার্ড বিল"
        )
        for ((key, label) in filters) {
            val chip = TextView(this).apply {
                text = label
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                setOnClickListener {
                    currentAuditFilter = key
                    updateAuditFilterChips()
                    renderAuditList()
                }
            }
            filterChipViews[key] = chip
            fRow.addView(chip)
        }
        fScroll.addView(fRow)
        topCard.addView(fScroll)
        col.addView(topCard, lpBottom(10))

        auditListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(auditListContainer)

        updateAuditFilterChips()
        scroll.addView(col)
        return scroll
    }

    // ---- Tab 3: Settings ----

    private fun buildSettingsPage(): ScrollView {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(24))
        }

        // Card 1: Account & Channel Filters
        val filterCard = makeCard()
        filterCard.addView(sectionLabel("অ্যাকাউন্ট ও চ্যানেল ফিল্টার"))

        val mfsRow = makeSwitchRow("MFS যুক্ত রাখুন (bKash, Nagad, Rocket, Upay)", prefs.getBoolean("include_mfs", true)) { checked ->
            prefs.edit().putBoolean("include_mfs", checked).apply()
            if (hasSmsPerm()) loadCurrentRangeData()
        }
        mfsSwitch = mfsRow.second
        filterCard.addView(mfsRow.first, lpTop(6))

        val cardRow = makeSwitchRow("ক্রেডিট কার্ড খরচ যুক্ত রাখুন (বিল পে অটো বাদ)", prefs.getBoolean("include_cards", true)) { checked ->
            prefs.edit().putBoolean("include_cards", checked).apply()
            if (hasSmsPerm()) loadCurrentRangeData()
        }
        cardSwitch = cardRow.second
        filterCard.addView(cardRow.first, lpTop(6))
        col.addView(filterCard, lpBottom(12))

        // Card 2: Optional Telegram Settings
        val tgCard = makeCard()
        tgCard.addView(sectionLabel("Telegram অটো রিপোর্ট (সম্পূর্ণ ঐচ্ছিক)"))
        tgCard.addView(TextView(this).apply {
            text = "টেলিগ্রামে রিপোর্ট না চাইলে নিচের সুইচ বন্ধ রাখুন—অ্যাপের ভেতরেই সম্পূর্ণ অফলাইনে সব হিসাব দেখতে পারবেন।"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(3), 0, dp(8))
        })

        val autoRow = makeSwitchRow("প্রতি মাসের ১ তারিখ অটো রিপোর্ট পাঠান", prefs.getBoolean("telegram_auto_enabled", false)) { checked ->
            prefs.edit().putBoolean("telegram_auto_enabled", checked).apply()
            syncTelegramSchedule()
            toast(if (checked) "মাসের ১ তারিখের অটো টেলিগ্রাম রিপোর্ট চালু হয়েছে।" else "অটো টেলিগ্রাম রিপোর্ট বন্ধ করা হয়েছে।")
        }
        tgAutoSwitch = autoRow.second
        tgCard.addView(autoRow.first)

        tokenInput = makeInput("Telegram Bot Token (ঐচ্ছিক)", isPassword = true).apply {
            setText(prefs.getString("bot_token", ""))
        }
        tgCard.addView(tokenInput, lpTop(8))

        chatIdInput = makeInput("আপনার Telegram Chat ID (ঐচ্ছিক)", isPassword = false).apply {
            setText(prefs.getString("chat_id", ""))
        }
        tgCard.addView(chatIdInput, lpTop(8))

        val tgBtnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val saveTgBtn = makeBtn("সেভ করুন", "#059669") {
            val t = tokenInput.text.toString().trim()
            val c = chatIdInput.text.toString().trim()
            prefs.edit().putString("bot_token", t).putString("chat_id", c).apply()
            syncTelegramSchedule()
            toast("Telegram তথ্য শুধু আপনার ফোনে সেভ হয়েছে।")
        }
        val testTgBtn = makeBtn("গত মাস টেস্ট পাঠান", "#1D4ED8") { sendLastMonthTestToTelegram() }
        tgBtnRow.addView(saveTgBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        tgBtnRow.addView(testTgBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        tgCard.addView(tgBtnRow, lpTop(10))

        tgStatusView = TextView(this).apply {
            textSize = 11.5f
            setTextColor(Color.parseColor("#60A5FA"))
            text = prefs.getString("last_sent_info", "সর্বশেষ টেলিগ্রাম স্ট্যাটাস: এখনো কোনো অটো রিপোর্ট পাঠানো হয়নি।")
        }
        tgCard.addView(tgStatusView, lpTop(8))
        col.addView(tgCard, lpBottom(12))

        // Card 3: In-Place App Update & System
        val updateCard = makeCard()
        updateCard.addView(sectionLabel("অ্যাপ আপডেট ও সিস্টেম"))
        updateCard.addView(TextView(this).apply {
            text = "বর্তমান ভার্সন: v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})\nফিক্সড সাইনিং কি থাকায় নতুন APK ডাউনলোড করে ট্যাপ করলেই আগের অ্যাপ আনইনস্টল না করেই সরাসরি আপডেট হবে।"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(4), 0, dp(8))
        })

        repoInput = makeInput("GitHub Repo (username/BankLedger)", isPassword = false).apply {
            setText(prefs.getString("github_repo", DEFAULT_REPO))
        }
        updateCard.addView(repoInput)

        val updRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val openRelBtn = makeBtn("নতুন আপডেট আনুন", "#2563EB") {
            val repo = repoInput.text.toString().trim().ifEmpty { DEFAULT_REPO }
            prefs.edit().putString("github_repo", repo).apply()
            val url = "https" + "://github.com/$repo/releases"
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: Exception) {
                toast("ব্রাউজার খোলা যায়নি।")
            }
        }
        val batBtn = makeBtn("ব্যাটারি / Autostart", "#334155") {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                })
            } catch (_: Exception) {
            }
        }
        updRow.addView(openRelBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        updRow.addView(batBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        updateCard.addView(updRow, lpTop(10))
        col.addView(updateCard)

        scroll.addView(col)
        return scroll
    }

    // ---- Bottom Navigation ----

    private fun buildBottomNav(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#0F1523"))
            setPadding(dp(8), dp(6), dp(8), dp(8))
        }
        navDash = makeNavItem("📊", "ড্যাশবোর্ড") { switchTab(0) }
        navAudit = makeNavItem("🧾", "লেনদেন") { switchTab(1) }
        navSettings = makeNavItem("⚙", "সেটিংস") { switchTab(2) }
        bar.addView(navDash)
        bar.addView(navAudit)
        bar.addView(navSettings)
        return bar
    }

    private fun makeNavItem(icon: String, label: String, onClick: () -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(this@MainActivity).apply {
                text = icon
                textSize = 16f
                gravity = Gravity.CENTER
            })
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
            })
            setOnClickListener { onClick() }
        }
    }

    private fun switchTab(index: Int) {
        pageDashboard.visibility = if (index == 0) View.VISIBLE else View.GONE
        pageAudit.visibility = if (index == 1) View.VISIBLE else View.GONE
        pageSettings.visibility = if (index == 2) View.VISIBLE else View.GONE

        val tabs = listOf(navDash, navAudit, navSettings)
        tabs.forEachIndexed { i, tab ->
            val active = (i == index)
            tab.background = if (active) roundedBg("#1B2A4A", "#2563EB", 12) else null
            val textView = tab.getChildAt(1) as TextView
            textView.setTextColor(Color.parseColor(if (active) "#60A5FA" else "#94A3B8"))
        }
    }

    // ---- Date Presets & Pickers ----

    private fun setPresetCurrentMonth(reload: Boolean) {
        val now = Calendar.getInstance()
        fromCal = Calendar.getInstance().apply {
            set(now.get(Calendar.YEAR), now.get(Calendar.MONTH), 1, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        toCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59); set(Calendar.MILLISECOND, 999)
        }
        if (::fromDateBtn.isInitialized) updateDateButtonsUi()
        if (reload && hasSmsPerm()) loadCurrentRangeData()
    }

    private fun setPresetLastMonth(reload: Boolean) {
        val prev = Calendar.getInstance().apply { add(Calendar.MONTH, -1) }
        val y = prev.get(Calendar.YEAR)
        val m = prev.get(Calendar.MONTH)
        val lastDay = prev.getActualMaximum(Calendar.DAY_OF_MONTH)
        fromCal = Calendar.getInstance().apply { set(y, m, 1, 0, 0, 0); set(Calendar.MILLISECOND, 0) }
        toCal = Calendar.getInstance().apply { set(y, m, lastDay, 23, 59, 59); set(Calendar.MILLISECOND, 999) }
        updateDateButtonsUi()
        if (reload && hasSmsPerm()) loadCurrentRangeData()
    }

    private fun setPresetDays(days: Int) {
        toCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59); set(Calendar.MILLISECOND, 999)
        }
        fromCal = (toCal.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, -(days - 1))
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        updateDateButtonsUi()
        if (hasSmsPerm()) loadCurrentRangeData()
    }

    private fun pickDate(isFrom: Boolean) {
        val target = if (isFrom) fromCal else toCal
        DatePickerDialog(
            this,
            { _, year, month, day ->
                target.set(year, month, day)
                if (isFrom) {
                    target.set(Calendar.HOUR_OF_DAY, 0); target.set(Calendar.MINUTE, 0); target.set(Calendar.SECOND, 0); target.set(Calendar.MILLISECOND, 0)
                    if (fromCal.timeInMillis > toCal.timeInMillis) {
                        toCal.timeInMillis = fromCal.timeInMillis
                        toCal.set(Calendar.HOUR_OF_DAY, 23); toCal.set(Calendar.MINUTE, 59); toCal.set(Calendar.SECOND, 59)
                    }
                } else {
                    target.set(Calendar.HOUR_OF_DAY, 23); target.set(Calendar.MINUTE, 59); target.set(Calendar.SECOND, 59); target.set(Calendar.MILLISECOND, 999)
                    if (toCal.timeInMillis < fromCal.timeInMillis) {
                        fromCal.timeInMillis = toCal.timeInMillis
                        fromCal.set(Calendar.HOUR_OF_DAY, 0); fromCal.set(Calendar.MINUTE, 0); fromCal.set(Calendar.SECOND, 0)
                    }
                }
                updateDateButtonsUi()
                if (hasSmsPerm()) loadCurrentRangeData()
            },
            target.get(Calendar.YEAR),
            target.get(Calendar.MONTH),
            target.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun updateDateButtonsUi() {
        fromDateBtn.text = "📅 ${dateFmt.format(fromCal.time)}"
        toDateBtn.text = "📅 ${dateFmt.format(toCal.time)}"
    }

    // ---- Data Loading & Rendering ----

    private fun currentOptions() = SmsLedgerEngine.FilterOptions(
        includeMfs = prefs.getBoolean("include_mfs", true),
        includeCards = prefs.getBoolean("include_cards", true)
    )

    private fun loadCurrentRangeData() {
        heroPeriodText.text = "SMS ইনবক্স বিশ্লেষণ করা হচ্ছে..."
        val startMs = fromCal.timeInMillis
        val endMs = toCal.timeInMillis
        val opts = currentOptions()

        executor.execute {
            val summary = engine.buildCustomRangeSummary(startMs, endMs, opts)
            mainHandler.post {
                currentSummary = summary
                renderDashboard(summary)
                renderAuditList()
            }
        }
    }

    private fun renderDashboard(s: SmsLedgerEngine.LedgerSummary) {
        heroPeriodText.text = "সময়সীমা: ${s.periodLabel}  •  মোট ${s.transactions.size}টি SMS"
        heroOpeningVal.text = "${engine.fmt(s.openingTotal)} টাকা"
        heroExpenseVal.text = "${engine.fmt(s.totalExpense)} টাকা"
        heroClosingVal.text = "${engine.fmt(s.closingTotal)} টাকা"

        if (s.newCreditTotal > 0.0) {
            heroCreditPill.visibility = View.VISIBLE
            heroCreditPill.text = "+ নতুন জমা (ক্রেডিট): ${engine.fmt(s.newCreditTotal)} টাকা"
        } else {
            heroCreditPill.visibility = View.GONE
        }

        // Expense Breakdown with Progress Bars
        breakdownContainer.removeAllViews()
        if (s.totalExpense <= 0.0) {
            breakdownContainer.addView(emptyHint("এই সময়সীমায় কোনো খরচ পাওয়া যায়নি।"))
        } else {
            if (s.bankExpenseTotal > 0.0) {
                breakdownContainer.addView(
                    makeCategoryBlock("🏦 ব্যাংক অ্যাকাউন্ট", s.bankExpenseTotal, s.totalExpense, "#3B82F6", s.bankExpenseByAccount)
                )
            }
            if (s.cardExpenseTotal > 0.0) {
                breakdownContainer.addView(
                    makeCategoryBlock("💳 ক্রেডিট কার্ড", s.cardExpenseTotal, s.totalExpense, "#A855F7", s.cardExpenseByAccount)
                )
            }
            if (s.mfsExpenseTotal > 0.0) {
                breakdownContainer.addView(
                    makeCategoryBlock("📱 MFS (মোবাইল ব্যাংকিং)", s.mfsExpenseTotal, s.totalExpense, "#EC4899", s.mfsExpenseByAccount)
                )
            }
        }

        // Balances
        balancesContainer.removeAllViews()
        if (s.closingByAccount.isEmpty() && s.cardLimitsByAccount.isEmpty()) {
            balancesContainer.addView(emptyHint("ব্যালেন্স তথ্য পাওয়া যায়নি।"))
        } else {
            for ((acc, bal) in s.closingByAccount) {
                balancesContainer.addView(makeKeyValueRow(acc, "${engine.fmt(bal)} টাকা", "#6EE7B7"))
            }
            if (s.cardLimitsByAccount.isNotEmpty()) {
                balancesContainer.addView(TextView(this).apply {
                    text = "ক্রেডিট কার্ড অ্যাভেইলেবল লিমিট"
                    textSize = 11.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#C084FC"))
                    setPadding(0, dp(10), 0, dp(4))
                })
                for ((card, lim) in s.cardLimitsByAccount) {
                    balancesContainer.addView(makeKeyValueRow(card, "${engine.fmt(lim)} টাকা", "#D8B4FE"))
                }
            }
        }

        reportPreviewText.text = s.reportText
    }

    private fun renderAuditList() {
        auditListContainer.removeAllViews()
        val s = currentSummary
        if (s == null) {
            auditListContainer.addView(emptyHint("ডেটা লোড করা হয়নি।"))
            return
        }

        val filtered = s.transactions.filter { tx ->
            when (currentAuditFilter) {
                "EXPENSE" -> tx.category == SmsLedgerEngine.TxCategory.EXPENSE || tx.category == SmsLedgerEngine.TxCategory.CARD_SPEND
                "INCOME" -> tx.category == SmsLedgerEngine.TxCategory.INCOME
                "CARD" -> tx.channel == SmsLedgerEngine.Channel.CARD || tx.category == SmsLedgerEngine.TxCategory.CARD_BILL
                "FILTERED" -> tx.category == SmsLedgerEngine.TxCategory.TRANSFER || tx.category == SmsLedgerEngine.TxCategory.CARD_BILL
                else -> true
            }
        }

        auditHeaderText.text = "লেনদেন (${filtered.size}টি) • ${s.periodLabel}"
        if (filtered.isEmpty()) {
            auditListContainer.addView(emptyHint("এই ফিল্টারে কোনো লেনদেন নেই।"))
            return
        }

        for (tx in filtered.take(80)) {
            auditListContainer.addView(makeTransactionCard(tx), lpBottom(8))
        }
    }

    private fun makeTransactionCard(tx: SmsLedgerEngine.SmsTx): LinearLayout {
        val (tagLabel, tagBg, amtColor, sign) = when (tx.category) {
            SmsLedgerEngine.TxCategory.INCOME -> Quad("নতুন জমা", "#064E3B", "#34D399", "+")
            SmsLedgerEngine.TxCategory.EXPENSE -> Quad("খরচ", "#450A0A", "#F87171", "-")
            SmsLedgerEngine.TxCategory.CARD_SPEND -> Quad("কার্ড খরচ", "#3B0764", "#C084FC", "-")
            SmsLedgerEngine.TxCategory.TRANSFER -> Quad("নিজস্ব ট্রান্সফার", "#1E293B", "#94A3B8", "⇄")
            SmsLedgerEngine.TxCategory.CARD_BILL -> Quad("কার্ড বিল পে", "#422006", "#FBBF24", "✓")
        }

        val card = makeCard()
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(TextView(this).apply {
            text = tx.account
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F8FAFC"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        topRow.addView(TextView(this).apply {
            text = "$sign ${engine.fmt(tx.amount)} ৳"
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(amtColor))
        })
        card.addView(topRow)

        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        metaRow.addView(TextView(this).apply {
            text = tagLabel
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = roundedBg(tagBg, tagBg, 99)
        })
        val balPart = if (tx.balance != null) " • Bal: ${engine.fmt(tx.balance)}" else ""
        metaRow.addView(TextView(this).apply {
            text = "  ${txTimeFmt.format(Date(tx.timestamp))}$balPart"
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
        })
        card.addView(metaRow, lpTop(6))

        card.addView(TextView(this).apply {
            text = tx.body
            textSize = 11.5f
            setTextColor(Color.parseColor("#64748B"))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(6), 0, 0)
        })
        return card
    }

    private data class Quad(val a: String, val b: String, val c: String, val d: String)

    private fun updateAuditFilterChips() {
        for ((key, view) in filterChipViews) {
            val active = (key == currentAuditFilter)
            view.background = roundedBg(if (active) "#2563EB" else "#1E293B", if (active) "#3B82F6" else "#334155", 99)
            view.setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#CBD5E1"))
        }
    }

    // ---- Telegram & Clipboard Actions ----

    private fun copyCurrentReport() {
        val text = currentSummary?.reportText ?: return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("BankLedger Report", text))
        toast("রিপোর্ট ক্লিপবোর্ডে কপি হয়েছে।")
    }

    private fun sendCurrentReportToTelegram() {
        val text = currentSummary?.reportText ?: run {
            toast("আগে রিপোর্ট লোড হতে দিন।"); return
        }
        val token = prefs.getString("bot_token", "").orEmpty().trim()
        val chatId = prefs.getString("chat_id", "").orEmpty().trim()
        if (token.isEmpty() || chatId.isEmpty()) {
            toast("টেলিগ্রামে পাঠাতে সেটিংস ট্যাবে Bot Token ও Chat ID সেভ করুন।")
            switchTab(2)
            return
        }
        toast("টেলিগ্রামে পাঠানো হচ্ছে...")
        executor.execute {
            val (_, msg) = ReportWorker.sendTelegramMessage(token, chatId, text)
            mainHandler.post { toast(msg) }
        }
    }

    private fun sendLastMonthTestToTelegram() {
        if (!hasSmsPerm()) {
            toast("আগে SMS পারমিশন দিন।"); return
        }
        val token = tokenInput.text.toString().trim()
        val chatId = chatIdInput.text.toString().trim()
        if (token.isEmpty() || chatId.isEmpty()) {
            toast("Bot Token এবং Chat ID দুটিই লিখুন।"); return
        }
        prefs.edit().putString("bot_token", token).putString("chat_id", chatId).apply()
        toast("গত মাসের রিপোর্ট টেলিগ্রামে পাঠানো হচ্ছে...")
        val opts = currentOptions()
        executor.execute {
            val summary = engine.buildPreviousMonthSummary(opts)
            val (ok, msg) = ReportWorker.sendTelegramMessage(token, chatId, summary.reportText)
            mainHandler.post {
                toast(msg)
                if (ok) tgStatusView.text = "ম্যানুয়াল টেস্ট সফল হয়েছে (${summary.periodLabel})।"
            }
        }
    }

    private fun syncTelegramSchedule() {
        val auto = prefs.getBoolean("telegram_auto_enabled", false)
        val hasCreds = prefs.getString("bot_token", "").orEmpty().isNotBlank() &&
            prefs.getString("chat_id", "").orEmpty().isNotBlank()
        if (auto && hasCreds) ReportWorker.schedule(this) else ReportWorker.cancel(this)
    }

    // ---- UI Builders ----

    private fun makeCategoryBlock(
        title: String,
        amount: Double,
        total: Double,
        barColor: String,
        subMap: Map<String, Double>
    ): LinearLayout {
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(10))
        }
        val pct = ((amount / total) * 100.0).toInt().coerceIn(1, 100)

        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(TextView(this).apply {
            text = "$title ($pct%)"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E2E8F0"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(TextView(this).apply {
            text = "${engine.fmt(amount)} ৳"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        block.addView(head)

        // Visual progress bar
        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBg("#1E293B", "#1E293B", 99)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(7)).apply {
                topMargin = dp(5); bottomMargin = dp(6)
            }
        }
        track.addView(View(this).apply {
            background = roundedBg(barColor, barColor, 99)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, pct.toFloat())
        })
        if (pct < 100) {
            track.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, (100 - pct).toFloat())
            })
        }
        block.addView(track)

        for ((acc, valAmt) in subMap) {
            block.addView(makeKeyValueRow("• $acc", "${engine.fmt(valAmt)} টাকা", "#94A3B8"))
        }
        return block
    }

    private fun makeMetricSubCard(label: String, valueColor: String): Pair<LinearLayout, TextView> {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg("#0B1221", "#1E3A5F", 12)
        }
        box.addView(TextView(this).apply {
            text = label
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
        })
        val valView = TextView(this).apply {
            text = "0 টাকা"
            textSize = 15.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(valueColor))
            setPadding(0, dp(2), 0, 0)
        }
        box.addView(valView)
        return Pair(box, valView)
    }

    private fun makeKeyValueRow(k: String, v: String, vColor: String): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(3), 0, dp(3))
        }
        row.addView(TextView(this).apply {
            text = k
            textSize = 12.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(this).apply {
            text = v
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(vColor))
        })
        return row
    }

    private fun makeSwitchRow(label: String, initial: Boolean, onToggle: (Boolean) -> Unit): Pair<LinearLayout, SwitchCompat> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        row.addView(TextView(this).apply {
            text = label
            textSize = 12.5f
            setTextColor(Color.parseColor("#E2E8F0"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val sw = SwitchCompat(this).apply {
            isChecked = initial
            setOnCheckedChangeListener { _, checked -> onToggle(checked) }
        }
        row.addView(sw)
        return Pair(row, sw)
    }

    private fun makeCard(bgHex: String = "#111827", strokeHex: String = "#1F2937"): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = roundedBg(bgHex, strokeHex, 16)
        }

    private fun makeDatePill(onClick: () -> Unit): TextView = TextView(this).apply {
        textSize = 12.5f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor("#F1F5F9"))
        gravity = Gravity.CENTER
        setPadding(dp(10), dp(10), dp(10), dp(10))
        background = roundedBg("#0A0E17", "#334155", 10)
        setOnClickListener { onClick() }
    }

    private fun makeQuickChip(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 11.5f
        setTextColor(Color.parseColor("#CBD5E1"))
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = roundedBg("#1E293B", "#334155", 99)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun makeInput(hintText: String, isPassword: Boolean): EditText = EditText(this).apply {
        hint = hintText
        setHintTextColor(Color.parseColor("#64748B"))
        setTextColor(Color.WHITE)
        textSize = 13f
        setPadding(dp(12), dp(10), dp(12), dp(10))
        inputType = if (isPassword) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        } else {
            InputType.TYPE_CLASS_TEXT
        }
        background = roundedBg("#0A0E17", "#334155", 10)
    }

    private fun makeBtn(label: String, bgHex: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 12.5f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.WHITE)
        setPadding(dp(10), dp(10), dp(10), dp(10))
        background = roundedBg(bgHex, bgHex, 10)
        setOnClickListener { onClick() }
    }

    private fun sectionLabel(t: String): TextView = TextView(this).apply {
        text = t
        textSize = 13f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor("#F1F5F9"))
    }

    private fun emptyHint(t: String): TextView = TextView(this).apply {
        text = t
        textSize = 12.5f
        setTextColor(Color.parseColor("#64748B"))
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun roundedBg(fillHex: String, strokeHex: String, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(1), Color.parseColor(strokeHex))
        }

    private fun refreshPermissionBanner() {
        permBanner.visibility = if (hasSmsPerm()) View.GONE else View.VISIBLE
    }

    private fun hasSmsPerm(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    private fun lpTop(topDp: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(topDp) }

    private fun lpBottom(bottomDp: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = dp(bottomDp) }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}

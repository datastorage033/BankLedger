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
import androidx.appcompat.app.AlertDialog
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
    private var hideAmounts = false
    private var latestUpdateUrl: String? = null

    // 4 Pages & Bottom Navigation Tabs
    private lateinit var pageDashboard: ScrollView
    private lateinit var pageDetails: ScrollView
    private lateinit var pageAudit: ScrollView
    private lateinit var pageSettings: ScrollView
    private lateinit var navDash: LinearLayout
    private lateinit var navDetails: LinearLayout
    private lateinit var navAudit: LinearLayout
    private lateinit var navSettings: LinearLayout

    // Top Bar Views
    private lateinit var privacyBtn: TextView

    // Tab 1: Dashboard Views
    private lateinit var permBanner: LinearLayout
    private lateinit var fromDateBtn: TextView
    private lateinit var toDateBtn: TextView
    private lateinit var heroPeriodText: TextView
    private lateinit var heroExpenseVal: TextView
    private lateinit var heroOpeningVal: TextView
    private lateinit var heroCurrentVal: TextView
    private lateinit var heroCreditPill: TextView
    private lateinit var budgetBox: LinearLayout
    private lateinit var budgetLabel: TextView
    private lateinit var budgetFillView: View
    private lateinit var budgetRestView: View
    private lateinit var balancesContainer: LinearLayout

    // Tab 2: Details Views
    private lateinit var detailsPeriodText: TextView
    private lateinit var categoryContainer: LinearLayout
    private lateinit var channelBreakdownContainer: LinearLayout
    private lateinit var creditBreakdownContainer: LinearLayout
    private lateinit var reportPreviewText: TextView

    // Tab 3: Audit / Transactions Views
    private lateinit var auditHeaderText: TextView
    private lateinit var auditListContainer: LinearLayout
    private val filterChipViews = LinkedHashMap<String, TextView>()

    // Tab 4: Settings Views
    private lateinit var budgetInput: EditText
    private lateinit var accountsSwitchContainer: LinearLayout
    private lateinit var tgAutoSwitch: SwitchCompat
    private lateinit var tokenInput: EditText
    private lateinit var chatIdInput: EditText
    private lateinit var repoInput: EditText
    private lateinit var tgStatusView: TextView
    private lateinit var updateStatusText: TextView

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

    private val csvExportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        val summary = currentSummary
        if (uri != null && summary != null) {
            executor.execute {
                try {
                    val csv = engine.buildCsv(summary)
                    contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(csv.toByteArray(Charsets.UTF_8))
                    }
                    mainHandler.post { toast("CSV ফাইল সফলভাবে সেভ হয়েছে।") }
                } catch (e: Exception) {
                    mainHandler.post { toast("CSV সেভ ব্যর্থ: ${e.message}") }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        prefs = getSharedPreferences(ReportWorker.PREFS_NAME, Context.MODE_PRIVATE)
        hideAmounts = prefs.getBoolean("hide_amounts", false)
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
        pageDetails = buildDetailsPage()
        pageAudit = buildAuditPage()
        pageSettings = buildSettingsPage()

        contentFrame.addView(pageDashboard)
        contentFrame.addView(pageDetails)
        contentFrame.addView(pageAudit)
        contentFrame.addView(pageSettings)
        root.addView(contentFrame)

        root.addView(buildBottomNav())
        setContentView(root)

        switchTab(0)
        refreshPermissionBanner()
        syncTelegramSchedule()
        checkAppUpdateSilently()

        if (hasSmsPerm()) {
            loadCurrentRangeData()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionBanner()
        tgStatusView.text = prefs.getString("last_sent_info", "সর্বশেষ টেলিগ্রাম স্ট্যাটাস: এখনো কোনো অটো রিপোর্ট পাঠানো হয়নি।")
    }

    // ---- Top App Bar (with Privacy Toggle) ----

    private fun buildTopBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0F1523"))
            setPadding(dp(14), dp(12), dp(14), dp(12))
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
            textSize = 19.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F8FAFC"))
        })
        titleRow.addView(TextView(this).apply {
            text = "v${BuildConfig.VERSION_NAME}"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(dp(7), dp(2), dp(7), dp(2))
            background = roundedBg("#1E3A5F", "#2563EB", 99)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(7) }
        })
        left.addView(titleRow)
        left.addView(TextView(this).apply {
            text = "অফলাইন ব্যাংক, কার্ড ও MFS ম্যানেজার"
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
        })

        privacyBtn = TextView(this).apply {
            text = if (hideAmounts) "🙈" else "👁"
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = roundedBg("#1B2436", "#2C3B55", 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            setOnClickListener {
                hideAmounts = !hideAmounts
                prefs.edit().putBoolean("hide_amounts", hideAmounts).apply()
                text = if (hideAmounts) "🙈" else "👁"
                currentSummary?.let {
                    renderDashboard(it)
                    renderDetails(it)
                    renderAuditList()
                }
                toast(if (hideAmounts) "ব্যালেন্স হাইড করা হয়েছে" else "ব্যালেন্স দেখানো হচ্ছে")
            }
        }

        val refreshBtn = TextView(this).apply {
            text = "↻"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(11), dp(5), dp(11), dp(5))
            background = roundedBg("#1B2436", "#2C3B55", 10)
            setOnClickListener {
                if (hasSmsPerm()) loadCurrentRangeData()
                else smsPermLauncher.launch(Manifest.permission.READ_SMS)
            }
        }

        bar.addView(left)
        bar.addView(privacyBtn)
        bar.addView(refreshBtn)
        return bar
    }

    // ---- Tab 1: Dashboard (Clean Home) ----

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

        // Date Range Selector Card
        val dateCard = makeCard()
        dateCard.addView(sectionLabel("সময়সীমা (From – To Date)"))

        val pickerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fromDateBtn = makeDatePill { pickDate(isFrom = true) }
        toDateBtn = makeDatePill { pickDate(isFrom = false) }
        pickerRow.addView(fromDateBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        pickerRow.addView(TextView(this).apply {
            text = "→"
            textSize = 15f
            setTextColor(Color.parseColor("#64748B"))
            setPadding(dp(8), 0, dp(8), 0)
        })
        pickerRow.addView(toDateBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        dateCard.addView(pickerRow, lpTop(8))

        val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chipRow.addView(makeQuickChip("চলতি মাস") { setPresetCurrentMonth(reload = true) })
        chipRow.addView(makeQuickChip("গত মাস") { setPresetLastMonth(reload = true) })
        chipRow.addView(makeQuickChip("শেষ ৭ দিন") { setPresetDays(7) })
        chipRow.addView(makeQuickChip("শেষ ৩০ দিন") { setPresetDays(30) })
        chipScroll.addView(chipRow)
        dateCard.addView(chipScroll, lpTop(10))
        col.addView(dateCard, lpBottom(12))

        // Blue Gradient Hero Box: Center = Total Expense; Bottom Left = Opening; Bottom Right = Current Balance
        val heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(18), dp(16), dp(16))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#1D4ED8"), Color.parseColor("#172554"), Color.parseColor("#0F172A"))
            ).apply {
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.parseColor("#3B82F6"))
            }
        }

        heroPeriodText = TextView(this).apply {
            text = "হিসাব লোড হচ্ছে..."
            textSize = 11.5f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#BFDBFE"))
        }
        heroCard.addView(heroPeriodText)

        heroCard.addView(TextView(this).apply {
            text = "মোট খরচ"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#DBEAFE"))
            setPadding(0, dp(10), 0, dp(2))
        })

        heroExpenseVal = TextView(this).apply {
            text = "0 টাকা"
            textSize = 30f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        heroCard.addView(heroExpenseVal)

        heroCreditPill = TextView(this).apply {
            textSize = 11.5f
            setTextColor(Color.parseColor("#6EE7B7"))
            setPadding(dp(10), dp(3), dp(10), dp(3))
            background = roundedBg("#064E3B", "#10B981", 99)
            visibility = View.GONE
        }
        heroCard.addView(heroCreditPill, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) })

        // Optional Budget Limit Progress Bar inside Blue Box
        budgetBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        budgetLabel = TextView(this).apply {
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#E2E8F0"))
        }
        budgetBox.addView(budgetLabel)
        val bTrack = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBg("#0B1221", "#1E3A5F", 99)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(7)).apply {
                topMargin = dp(5)
            }
        }
        budgetFillView = View(this).apply {
            background = roundedBg("#34D399", "#34D399", 99)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }
        budgetRestView = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 99f)
        }
        bTrack.addView(budgetFillView)
        bTrack.addView(budgetRestView)
        budgetBox.addView(bTrack)
        heroCard.addView(budgetBox, lpTop(10))

        // Inside Blue Box: Left = Opening Balance, Right = Current Balance
        val bottomRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val openBox = makeMetricSubCard("ওপেনিং ব্যালেন্স", "#93C5FD")
        heroOpeningVal = openBox.second
        val currBox = makeMetricSubCard("বর্তমান ব্যালেন্স", "#6EE7B7")
        heroCurrentVal = currBox.second

        bottomRow.addView(openBox.first, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        bottomRow.addView(currBox.first, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        heroCard.addView(bottomRow, lpTop(16))
        col.addView(heroCard, lpBottom(12))

        // Directly Below Blue Box: Account & Card Balance Status
        val balCard = makeCard()
        val balHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        balHeaderRow.addView(sectionLabel("অ্যাকাউন্ট ও কার্ড ব্যালেন্স স্ট্যাটাস").apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        balHeaderRow.addView(TextView(this).apply {
            text = "বিস্তারিত →"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#60A5FA"))
            setOnClickListener { switchTab(1) }
        })
        balCard.addView(balHeaderRow)

        balancesContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        balCard.addView(balancesContainer, lpTop(8))
        col.addView(balCard)

        scroll.addView(col)
        updateDateButtonsUi()
        return scroll
    }

    // ---- Tab 2: Details (Right of Dashboard) ----

    private fun buildDetailsPage(): ScrollView {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(20))
        }

        detailsPeriodText = TextView(this).apply {
            text = "বিস্তারিত বিশ্লেষণ"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(dp(2), 0, 0, dp(10))
        }
        col.addView(detailsPeriodText)

        // Auto Expense Categories Card
        val catCard = makeCard()
        catCard.addView(sectionLabel("খরচের অটো ক্যাটাগরি"))
        categoryContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        catCard.addView(categoryContainer, lpTop(8))
        col.addView(catCard, lpBottom(12))

        // Channel & Account Breakdown Card
        val chCard = makeCard()
        chCard.addView(sectionLabel("ব্যাংক, কার্ড ও MFS অনুযায়ী খরচ"))
        channelBreakdownContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        chCard.addView(channelBreakdownContainer, lpTop(8))
        col.addView(chCard, lpBottom(12))

        // New Credits Card
        val credCard = makeCard()
        credCard.addView(sectionLabel("নতুন জমা (ক্রেডিট)"))
        creditBreakdownContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        credCard.addView(creditBreakdownContainer, lpTop(6))
        col.addView(credCard, lpBottom(12))

        // Text Report + Copy + CSV Export + Telegram Send
        val repCard = makeCard()
        repCard.addView(sectionLabel("সম্পূর্ণ রিপোর্ট ও এক্সপোর্ট"))
        reportPreviewText = TextView(this).apply {
            text = "রিপোর্ট লোড হচ্ছে..."
            textSize = 12.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextIsSelectable(true)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = roundedBg("#0A0E17", "#1E293B", 12)
        }
        repCard.addView(reportPreviewText, lpTop(8))

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val copyBtn = makeBtn("রিপোর্ট কপি", "#334155") { copyCurrentReport() }
        val csvBtn = makeBtn("CSV এক্সপোর্ট", "#1D4ED8") { exportCsvFile() }
        row1.addView(copyBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        row1.addView(csvBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        repCard.addView(row1, lpTop(10))

        val sendBtn = makeBtn("এই রিপোর্ট টেলিগ্রামে পাঠান", "#0F766E") { sendCurrentReportToTelegram() }
        repCard.addView(sendBtn, lpTop(8))
        col.addView(repCard)

        scroll.addView(col)
        return scroll
    }

    // ---- Tab 3: Transactions / Audit (with Tap-to-Exclude) ----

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
            text = "লেনদেনের তালিকা"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F1F5F9"))
        }
        topCard.addView(auditHeaderText)
        topCard.addView(TextView(this).apply {
            text = "যেকোনো লেনদেনে ট্যাপ করে হিসাব থেকে বাদ দিতে বা ফিরিয়ে আনতে পারবেন।"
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
            "FILTERED" to "ট্রান্সফার/বিল",
            "EXCLUDED" to "বাদ দেওয়া"
        )
        for ((key, label) in filters) {
            val chip = TextView(this).apply {
                text = label
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setPadding(dp(11), dp(6), dp(11), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(7) }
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

    // ---- Tab 4: Settings (Per-Bank Switches, Budget, Telegram, Live Update Check) ----

    private fun buildSettingsPage(): ScrollView {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(24))
        }

        // Card 1: Per-Account On/Off Switches
        val accCard = makeCard()
        accCard.addView(sectionLabel("ব্যাংক, কার্ড ও MFS কন্ট্রোল (আলাদা সুইচ)"))
        accCard.addView(TextView(this).apply {
            text = "যেসব ব্যাংক বা MFS-এর হিসাব রাখতে চান না (যেমন bKash বা অব্যবহৃত ব্যাংক), তার সুইচ অফ রাখুন।"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(3), 0, dp(8))
        })
        accountsSwitchContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        accountsSwitchContainer.addView(emptyHint("ইনবক্স স্ক্যান হলে এখানে সব ব্যাংক ও MFS-এর সুইচ চলে আসবে।"))
        accCard.addView(accountsSwitchContainer)
        col.addView(accCard, lpBottom(12))

        // Card 2: Monthly Budget Limit
        val budCard = makeCard()
        budCard.addView(sectionLabel("মাসিক বাজেট লিমিট (ঐচ্ছিক)"))
        budCard.addView(TextView(this).apply {
            text = "লিমিট সেট করলে ড্যাশবোর্ডের নীল বক্সে খরচের প্রোগ্রেস বার দেখাবে (০ দিলে বন্ধ থাকবে)।"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(3), 0, dp(8))
        })
        val budRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val savedBudget = prefs.getFloat("monthly_budget", 0f)
        budgetInput = makeInput("যেমন: 50000", isPassword = false).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            if (savedBudget > 0f) setText(savedBudget.toInt().toString())
        }
        val saveBudBtn = makeBtn("সেভ", "#059669") {
            val v = budgetInput.text.toString().trim().toFloatOrNull() ?: 0f
            prefs.edit().putFloat("monthly_budget", v.coerceAtLeast(0f)).apply()
            currentSummary?.let { renderDashboard(it) }
            toast(if (v > 0f) "মাসিক বাজেট ${engine.fmt(v.toDouble())} টাকা সেট হয়েছে।" else "বাজেট বার বন্ধ করা হয়েছে।")
        }
        budRow.addView(budgetInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        budRow.addView(saveBudBtn)
        budCard.addView(budRow)
        col.addView(budCard, lpBottom(12))

        // Card 3: Optional Telegram Settings
        val tgCard = makeCard()
        tgCard.addView(sectionLabel("Telegram অটো রিপোর্ট (ঐচ্ছিক)"))
        tgCard.addView(TextView(this).apply {
            text = "না চাইলে বন্ধ রাখুন—অ্যাপের ভেতরেই অফলাইনে সব রিপোর্ট দেখা যাবে। চালু করলে প্রতি মাসের ১ তারিখ গত মাসের রিপোর্ট যাবে।"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(3), 0, dp(8))
        })

        val autoRow = makeSwitchRow("প্রতি মাসের ১ তারিখ অটো রিপোর্ট পাঠান", prefs.getBoolean("telegram_auto_enabled", false)) { checked ->
            prefs.edit().putBoolean("telegram_auto_enabled", checked).apply()
            syncTelegramSchedule()
            toast(if (checked) "১ তারিখের অটো টেলিগ্রাম রিপোর্ট চালু হয়েছে।" else "অটো টেলিগ্রাম রিপোর্ট বন্ধ করা হয়েছে।")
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
            prefs.edit()
                .putString("bot_token", tokenInput.text.toString().trim())
                .putString("chat_id", chatIdInput.text.toString().trim())
                .apply()
            syncTelegramSchedule()
            toast("Telegram তথ্য শুধু আপনার ফোনে সেভ হয়েছে।")
        }
        val testTgBtn = makeBtn("গত মাস টেস্ট", "#1D4ED8") { sendLastMonthTestToTelegram() }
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

        // Card 4: App Update & Live Status
        val updateCard = makeCard()
        updateCard.addView(sectionLabel("অ্যাপ আপডেট ও সিস্টেম"))
        updateCard.addView(TextView(this).apply {
            text = "ইনস্টল করা ভার্সন: v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(3), 0, dp(8))
        })

        repoInput = makeInput("GitHub Repo (username/BankLedger)", isPassword = false).apply {
            setText(prefs.getString("github_repo", DEFAULT_REPO))
        }
        updateCard.addView(repoInput)

        val updRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val openRelBtn = makeBtn("নতুন আপডেট আনুন", "#2563EB") {
            val repo = repoInput.text.toString().trim().ifEmpty { DEFAULT_REPO }
            prefs.edit().putString("github_repo", repo).apply()
            val targetUrl = latestUpdateUrl ?: "https://github.com/$repo/releases"
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)))
            } catch (_: Exception) {
                toast("ব্রাউজার খোলা যায়নি।")
            }
        }
        val checkNowBtn = makeBtn("চেক করুন", "#334155") {
            val repo = repoInput.text.toString().trim().ifEmpty { DEFAULT_REPO }
            prefs.edit().putString("github_repo", repo).apply()
            checkAppUpdateSilently(showToast = true)
        }
        updRow.addView(openRelBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f).apply { marginEnd = dp(6) })
        updRow.addView(checkNowBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        updateCard.addView(updRow, lpTop(10))

        // Live Update Status right below the Update Button
        updateStatusText = TextView(this).apply {
            text = "আপডেট স্ট্যাটাস যাচাই করা হচ্ছে..."
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(2), dp(8), dp(2), dp(2))
        }
        updateCard.addView(updateStatusText)

        val batBtn = makeBtn("OriginOS ব্যাটারি / Autostart সেটিংস", "#1E293B") {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                })
            } catch (_: Exception) {
            }
        }
        updateCard.addView(batBtn, lpTop(10))
        col.addView(updateCard)

        scroll.addView(col)
        return scroll
    }

    // ---- 4-Tab Bottom Navigation ----

    private fun buildBottomNav(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#0F1523"))
            setPadding(dp(6), dp(6), dp(6), dp(8))
        }
        navDash = makeNavItem("📊", "ড্যাশবোর্ড") { switchTab(0) }
        navDetails = makeNavItem("📑", "বিস্তারিত") { switchTab(1) }
        navAudit = makeNavItem("🧾", "লেনদেন") { switchTab(2) }
        navSettings = makeNavItem("⚙", "সেটিংস") { switchTab(3) }
        bar.addView(navDash)
        bar.addView(navDetails)
        bar.addView(navAudit)
        bar.addView(navSettings)
        return bar
    }

    private fun makeNavItem(icon: String, label: String, onClick: () -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(6), dp(4), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(this@MainActivity).apply {
                text = icon
                textSize = 15f
                gravity = Gravity.CENTER
            })
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
            })
            setOnClickListener { onClick() }
        }
    }

    private fun switchTab(index: Int) {
        pageDashboard.visibility = if (index == 0) View.VISIBLE else View.GONE
        pageDetails.visibility = if (index == 1) View.VISIBLE else View.GONE
        pageAudit.visibility = if (index == 2) View.VISIBLE else View.GONE
        pageSettings.visibility = if (index == 3) View.VISIBLE else View.GONE

        val tabs = listOf(navDash, navDetails, navAudit, navSettings)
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

    private fun currentOptions(): SmsLedgerEngine.FilterOptions {
        val disabled = HashSet(prefs.getStringSet("disabled_accounts", emptySet()) ?: emptySet())
        val excluded = HashSet(prefs.getStringSet("excluded_tx_ids", emptySet()) ?: emptySet())
        return SmsLedgerEngine.FilterOptions(disabled, excluded)
    }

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
                renderDetails(summary)
                renderAuditList()
                renderAccountSwitches(summary.detectedAccounts)
            }
        }
    }

    private fun fmtMoney(v: Double, suffix: String = " টাকা"): String =
        if (hideAmounts) "৳ ••••••" else "${engine.fmt(v)}$suffix"

    private fun renderDashboard(s: SmsLedgerEngine.LedgerSummary) {
        heroPeriodText.text = "${s.periodLabel}  •  ${s.transactions.size}টি SMS"
        heroExpenseVal.text = fmtMoney(s.totalExpense)
        heroOpeningVal.text = fmtMoney(s.openingTotal)
        heroCurrentVal.text = fmtMoney(s.closingTotal)

        if (s.newCreditTotal > 0.0) {
            heroCreditPill.visibility = View.VISIBLE
            heroCreditPill.text = "+ নতুন জমা: ${fmtMoney(s.newCreditTotal)}"
        } else {
            heroCreditPill.visibility = View.GONE
        }

        // Budget Limit Bar inside Blue Box
        val budget = prefs.getFloat("monthly_budget", 0f).toDouble()
        if (budget > 0.0) {
            budgetBox.visibility = View.VISIBLE
            val rawPct = ((s.totalExpense / budget) * 100.0).toInt()
            val clamped = rawPct.coerceIn(1, 100)
            val barHex = when {
                rawPct >= 100 -> "#EF4444"
                rawPct >= 80 -> "#F59E0B"
                else -> "#34D399"
            }
            budgetLabel.text = if (hideAmounts) {
                "মাসিক বাজেট ব্যবহার: $rawPct%"
            } else {
                "বাজেট: $rawPct% (${engine.fmt(s.totalExpense)} / ${engine.fmt(budget)} ৳)"
            }
            budgetFillView.background = roundedBg(barHex, barHex, 99)
            (budgetFillView.layoutParams as LinearLayout.LayoutParams).weight = clamped.toFloat()
            (budgetRestView.layoutParams as LinearLayout.LayoutParams).weight = (100 - clamped).coerceAtLeast(0).toFloat()
            budgetFillView.requestLayout()
        } else {
            budgetBox.visibility = View.GONE
        }

        // Account & Card Balance Status right below Blue Box
        balancesContainer.removeAllViews()
        if (s.closingByAccount.isEmpty() && s.cardLimitsByAccount.isEmpty()) {
            balancesContainer.addView(emptyHint("চালু থাকা কোনো অ্যাকাউন্টের ব্যালেন্স পাওয়া যায়নি।"))
        } else {
            for ((acc, bal) in s.closingByAccount) {
                balancesContainer.addView(makeBalanceRow("🏦 $acc", fmtMoney(bal), "#6EE7B7"))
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
                    balancesContainer.addView(makeBalanceRow("💳 $card", fmtMoney(lim), "#D8B4FE"))
                }
            }
        }
    }

    private fun renderDetails(s: SmsLedgerEngine.LedgerSummary) {
        detailsPeriodText.text = "বিস্তারিত বিশ্লেষণ  •  ${s.periodLabel}"

        // 1. Auto Expense Categories
        categoryContainer.removeAllViews()
        if (s.expenseBySpendTag.isEmpty() || s.totalExpense <= 0.0) {
            categoryContainer.addView(emptyHint("এই সময়ে কোনো খরচ পাওয়া যায়নি।"))
        } else {
            val colors = listOf("#3B82F6", "#A855F7", "#EC4899", "#F59E0B", "#10B981", "#64748B")
            var idx = 0
            for ((catName, amt) in s.expenseBySpendTag) {
                val hex = colors[idx % colors.size]
                idx++
                categoryContainer.addView(makeProgressRow(catName, amt, s.totalExpense, hex))
            }
        }

        // 2. Channel & Bank Breakdown
        channelBreakdownContainer.removeAllViews()
        if (s.totalExpense <= 0.0) {
            channelBreakdownContainer.addView(emptyHint("খরচের কোনো তথ্য নেই।"))
        } else {
            if (s.bankExpenseTotal > 0.0) {
                channelBreakdownContainer.addView(
                    makeChannelBlock("🏦 ব্যাংক অ্যাকাউন্ট", s.bankExpenseTotal, s.totalExpense, "#3B82F6", s.bankExpenseByAccount)
                )
            }
            if (s.cardExpenseTotal > 0.0) {
                channelBreakdownContainer.addView(
                    makeChannelBlock("💳 ক্রেডিট কার্ড", s.cardExpenseTotal, s.totalExpense, "#A855F7", s.cardExpenseByAccount)
                )
            }
            if (s.mfsExpenseTotal > 0.0) {
                channelBreakdownContainer.addView(
                    makeChannelBlock("📱 MFS", s.mfsExpenseTotal, s.totalExpense, "#EC4899", s.mfsExpenseByAccount)
                )
            }
        }

        // 3. New Credits
        creditBreakdownContainer.removeAllViews()
        if (s.newCreditByAccount.isEmpty()) {
            creditBreakdownContainer.addView(emptyHint("এই সময়সীমায় নতুন কোনো ক্রেডিট নেই।"))
        } else {
            for ((acc, amt) in s.newCreditByAccount) {
                creditBreakdownContainer.addView(makeKeyValueRow("• $acc", fmtMoney(amt), "#34D399"))
            }
        }

        // 4. Text Report Preview
        reportPreviewText.text = if (hideAmounts) {
            "🔒 প্রাইভেসি মোড চালু আছে। টেক্সট রিপোর্ট দেখতে ওপরের 🙈 আইকনে ট্যাপ করুন।"
        } else {
            s.reportText
        }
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
                "EXPENSE" -> !tx.isManualExcluded && (tx.category == SmsLedgerEngine.TxCategory.EXPENSE || tx.category == SmsLedgerEngine.TxCategory.CARD_SPEND)
                "INCOME" -> !tx.isManualExcluded && tx.category == SmsLedgerEngine.TxCategory.INCOME
                "CARD" -> !tx.isManualExcluded && (tx.channel == SmsLedgerEngine.Channel.CARD || tx.category == SmsLedgerEngine.TxCategory.CARD_BILL)
                "FILTERED" -> !tx.isManualExcluded && (tx.category == SmsLedgerEngine.TxCategory.TRANSFER || tx.category == SmsLedgerEngine.TxCategory.CARD_BILL)
                "EXCLUDED" -> tx.isManualExcluded
                else -> true
            }
        }

        auditHeaderText.text = "লেনদেন (${filtered.size}টি) • ${s.periodLabel}"
        if (filtered.isEmpty()) {
            auditListContainer.addView(emptyHint("এই ফিল্টারে কোনো লেনদেন নেই।"))
            return
        }

        for (tx in filtered.take(100)) {
            auditListContainer.addView(makeTransactionCard(tx), lpBottom(8))
        }
    }

    private fun renderAccountSwitches(accounts: List<SmsLedgerEngine.AccountInfo>) {
        accountsSwitchContainer.removeAllViews()
        if (accounts.isEmpty()) {
            accountsSwitchContainer.addView(emptyHint("এখনো কোনো ব্যাংক, কার্ড বা MFS SMS পাওয়া যায়নি।"))
            return
        }

        val disabledSet = HashSet(prefs.getStringSet("disabled_accounts", emptySet()) ?: emptySet())
        val groups = listOf(
            SmsLedgerEngine.Channel.BANK to "🏦 ব্যাংক অ্যাকাউন্ট",
            SmsLedgerEngine.Channel.CARD to "💳 ক্রেডিট কার্ড",
            SmsLedgerEngine.Channel.MFS to "📱 মোবাইল ব্যাংকিং (MFS)"
        )

        for ((channel, header) in groups) {
            val items = accounts.filter { it.channel == channel }
            if (items.isEmpty()) continue

            accountsSwitchContainer.addView(TextView(this).apply {
                text = header
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#60A5FA"))
                setPadding(0, dp(8), 0, dp(2))
            })

            for (info in items) {
                val isEnabled = !disabledSet.contains(info.name)
                val row = makeSwitchRow(info.name, isEnabled) { checked ->
                    val current = HashSet(prefs.getStringSet("disabled_accounts", emptySet()) ?: emptySet())
                    if (checked) current.remove(info.name) else current.add(info.name)
                    prefs.edit().putStringSet("disabled_accounts", current).apply()
                    if (hasSmsPerm()) loadCurrentRangeData()
                }
                accountsSwitchContainer.addView(row.first)
            }
        }
    }

    // ---- Tap-to-Exclude Dialog ----

    private fun openTransactionDialog(tx: SmsLedgerEngine.SmsTx) {
        val statusText = if (tx.isManualExcluded) "হিসাব থেকে বাদ দেওয়া আছে" else "হিসাবে যুক্ত আছে"
        val actionLabel = if (tx.isManualExcluded) "হিসাবে ফিরিয়ে আনুন" else "হিসাব থেকে বাদ দিন"
        val msg = "অ্যাকাউন্ট: ${tx.account}\n" +
            "পরিমাণ: ${fmtMoney(tx.amount)}\n" +
            "ক্যাটাগরি: ${tx.spendTag}\n" +
            "সময়: ${txTimeFmt.format(Date(tx.timestamp))}\n" +
            "অবস্থা: $statusText\n\n" +
            "SMS:\n${tx.body}"

        AlertDialog.Builder(this)
            .setTitle("লেনদেন বিস্তারিত")
            .setMessage(msg)
            .setPositiveButton(actionLabel) { _, _ ->
                val excluded = HashSet(prefs.getStringSet("excluded_tx_ids", emptySet()) ?: emptySet())
                if (tx.isManualExcluded) excluded.remove(tx.txId) else excluded.add(tx.txId)
                prefs.edit().putStringSet("excluded_tx_ids", excluded).apply()
                toast(if (tx.isManualExcluded) "লেনদেনটি হিসাবে ফিরিয়ে আনা হয়েছে।" else "লেনদেনটি হিসাব থেকে বাদ দেওয়া হয়েছে।")
                loadCurrentRangeData()
            }
            .setNegativeButton("বন্ধ", null)
            .show()
    }

    // ---- Live App Update Check ----

    private fun checkAppUpdateSilently(showToast: Boolean = false) {
        val repo = prefs.getString("github_repo", DEFAULT_REPO).orEmpty().ifBlank { DEFAULT_REPO }
        updateStatusText.text = "আপডেট যাচাই করা হচ্ছে..."
        updateStatusText.setTextColor(Color.parseColor("#94A3B8"))

        executor.execute {
            val res = ReportWorker.checkLatestGitHubRelease(
                repo = repo,
                currentVersionCode = BuildConfig.VERSION_CODE,
                currentVersionName = BuildConfig.VERSION_NAME
            )
            mainHandler.post {
                latestUpdateUrl = res.downloadUrl
                updateStatusText.text = res.message
                val colorHex = when (res.status) {
                    "UP_TO_DATE" -> "#34D399"
                    "UPDATE_AVAILABLE" -> "#FBBF24"
                    else -> "#94A3B8"
                }
                updateStatusText.setTextColor(Color.parseColor(colorHex))
                if (showToast) toast(res.message)
            }
        }
    }

    // ---- Export, Clipboard & Telegram Actions ----

    private fun exportCsvFile() {
        val s = currentSummary ?: run {
            toast("আগে ডেটা লোড হতে দিন।"); return
        }
        val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(s.endMs))
        csvExportLauncher.launch("BankLedger_$stamp.csv")
    }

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
            switchTab(3)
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

    // ---- UI Component Helpers ----

    private fun makeTransactionCard(tx: SmsLedgerEngine.SmsTx): LinearLayout {
        val (tagLabel, tagBg, amtColor, sign) = when {
            tx.isManualExcluded -> Quad("বাদ দেওয়া", "#334155", "#64748B", "✕")
            tx.category == SmsLedgerEngine.TxCategory.INCOME -> Quad("নতুন জমা", "#064E3B", "#34D399", "+")
            tx.category == SmsLedgerEngine.TxCategory.EXPENSE -> Quad(tx.spendTag, "#450A0A", "#F87171", "-")
            tx.category == SmsLedgerEngine.TxCategory.CARD_SPEND -> Quad("কার্ড • ${tx.spendTag}", "#3B0764", "#C084FC", "-")
            tx.category == SmsLedgerEngine.TxCategory.TRANSFER -> Quad("নিজস্ব ট্রান্সফার", "#1E293B", "#94A3B8", "⇄")
            else -> Quad("কার্ড বিল পে", "#422006", "#FBBF24", "✓")
        }

        val card = makeCard(
            bgHex = if (tx.isManualExcluded) "#0E131E" else "#111827",
            strokeHex = if (tx.isManualExcluded) "#1E293B" else "#1F2937"
        ).apply {
            setOnClickListener { openTransactionDialog(tx) }
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(TextView(this).apply {
            text = tx.account
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(if (tx.isManualExcluded) "#64748B" else "#F8FAFC"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        topRow.addView(TextView(this).apply {
            text = if (hideAmounts) "৳ ••••" else "$sign ${engine.fmt(tx.amount)} ৳"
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
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = roundedBg(tagBg, tagBg, 99)
        })
        val balPart = if (tx.balance != null && !hideAmounts) " • Bal: ${engine.fmt(tx.balance)}" else ""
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
            setPadding(0, dp(5), 0, 0)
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

    private fun makeChannelBlock(
        title: String,
        amount: Double,
        total: Double,
        barColor: String,
        subMap: Map<String, Double>
    ): LinearLayout {
        val block = makeProgressRow(title, amount, total, barColor)
        for ((acc, valAmt) in subMap) {
            block.addView(makeKeyValueRow("• $acc", fmtMoney(valAmt), "#94A3B8"))
        }
        return block
    }

    private fun makeProgressRow(title: String, amount: Double, total: Double, barColor: String): LinearLayout {
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(8))
        }
        val pct = ((amount / total) * 100.0).toInt().coerceIn(1, 100)

        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(TextView(this).apply {
            text = "$title ($pct%)"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E2E8F0"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(TextView(this).apply {
            text = fmtMoney(amount, " ৳")
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        block.addView(head)

        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBg("#1E293B", "#1E293B", 99)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(7)).apply {
                topMargin = dp(5); bottomMargin = dp(4)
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
        return block
    }

    private fun makeBalanceRow(name: String, amountText: String, colorHex: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg("#0B1120", "#1E293B", 12)
            layoutParams = lpBottom(7)
            addView(TextView(this@MainActivity).apply {
                text = name
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#E2E8F0"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(TextView(this@MainActivity).apply {
                text = amountText
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(colorHex))
            })
        }
    }

    private fun makeMetricSubCard(label: String, valueColor: String): Pair<LinearLayout, TextView> {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = roundedBg("#0B1221", "#2563EB", 13)
        }
        box.addView(TextView(this).apply {
            text = label
            textSize = 11f
            setTextColor(Color.parseColor("#CBD5E1"))
        })
        val valView = TextView(this).apply {
            text = "0 টাকা"
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(valueColor))
            setPadding(0, dp(3), 0, 0)
        }
        box.addView(valView)
        return Pair(box, valView)
    }

    private fun makeKeyValueRow(k: String, v: String, vColor: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(3), 0, dp(3))
            addView(TextView(this@MainActivity).apply {
                text = k
                textSize = 12.5f
                setTextColor(Color.parseColor("#CBD5E1"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(TextView(this@MainActivity).apply {
                text = v
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(vColor))
            })
        }
    }

    private fun makeSwitchRow(label: String, initial: Boolean, onToggle: (Boolean) -> Unit): Pair<LinearLayout, SwitchCompat> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        row.addView(TextView(this).apply {
            text = label
            textSize = 13f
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
        textSize = 12f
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

package com.personal.bankledger

import android.content.Context
import android.provider.Telephony
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class SmsLedgerEngine(private val context: Context) {

    enum class Channel { BANK, CARD, MFS }
    enum class TxType { CREDIT, DEBIT, CARD_PAYMENT_CONFIRM }
    enum class TxCategory { INCOME, EXPENSE, CARD_SPEND, TRANSFER, CARD_BILL }

    data class AccountInfo(
        val name: String,
        val channel: Channel
    )

    data class FilterOptions(
        val disabledAccounts: Set<String> = emptySet(),
        val excludedTxIds: Set<String> = emptySet()
    )

    data class SmsTx(
        val txId: String,
        val account: String,
        val channel: Channel,
        val type: TxType,
        val amount: Double,
        val balance: Double?,
        val timestamp: Long,
        val sender: String,
        val body: String,
        val isAddMoneyHint: Boolean = false,
        var category: TxCategory = TxCategory.EXPENSE,
        var spendTag: String = "অন্যান্য খরচ",
        var isManualExcluded: Boolean = false
    )

    data class LedgerSummary(
        val title: String,
        val periodLabel: String,
        val startMs: Long,
        val endMs: Long,
        val openingTotal: Double,
        val openingByAccount: Map<String, Double>,
        val newCreditTotal: Double,
        val newCreditByAccount: Map<String, Double>,
        val totalExpense: Double,
        val bankExpenseTotal: Double,
        val bankExpenseByAccount: Map<String, Double>,
        val cardExpenseTotal: Double,
        val cardExpenseByAccount: Map<String, Double>,
        val mfsExpenseTotal: Double,
        val mfsExpenseByAccount: Map<String, Double>,
        val expenseBySpendTag: Map<String, Double>,
        val closingTotal: Double,
        val closingByAccount: Map<String, Double>,
        val cardLimitsByAccount: Map<String, Double>,
        val transactions: List<SmsTx>,
        val detectedAccounts: List<AccountInfo>,
        val reportText: String
    )

    private val moneyFmt = DecimalFormat("#,##0.##", DecimalFormatSymbols(Locale.US))
    private val bnMonths = arrayOf(
        "জানুয়ারি", "ফেব্রুয়ারি", "মার্চ", "এপ্রিল", "মে", "জুন",
        "জুলাই", "আগস্ট", "সেপ্টেম্বর", "অক্টোবর", "নভেম্বর", "ডিসেম্বর"
    )

    private val balanceRegex = Regex(
        """(?:current\s+balance|avail(?:able)?\s*(?:bal(?:ance)?|limit)|bal(?:ance)?)\s*(?:is|:)?\s*(?:bdt|tk\.?|taka)?\s*([0-9,]+(?:\.[0-9]{1,2})?)""",
        RegexOption.IGNORE_CASE
    )
    private val outstandingRegex = Regex(
        """(?:principal\s+|loan\s+|total\s+)?outstanding(?:\s+(?:amount|balance|principal))?\s*(?:is|:)?\s*(?:bdt|tk\.?|taka)?\s*[0-9,]+(?:\.[0-9]{1,2})?""",
        RegexOption.IGNORE_CASE
    )
    private val currencyAmountRegex = Regex(
        """(?:bdt|tk\.?|taka)\s*:?\s*([0-9,]+(?:\.[0-9]{1,2})?)""",
        RegexOption.IGNORE_CASE
    )
    private val trailingCurrencyRegex = Regex(
        """([0-9,]+(?:\.[0-9]{1,2})?)\s*(?:bdt|tk\.?|taka)\b""",
        RegexOption.IGNORE_CASE
    )
    private val actionAmountRegex = Regex(
        """(?:debited|credited|withdrawn|deducted|amount|purchase\s+txn|spent)\s*(?:with|by|of|for|:)?\s*(?:bdt|tk\.?|taka)?\s*([0-9,]+(?:\.[0-9]{1,2})?)""",
        RegexOption.IGNORE_CASE
    )
    private val cardMaskRegex = Regex("""\bcard\s*(?:no\.?|ending|#|with)?\s*[*xX]+\d{2,4}""", RegexOption.IGNORE_CASE)
    private val bankAccMaskRegex = Regex("""\b(?:a/c|ac|account)\s*(?:no\.?)?\s*[*xX\d]{2,}""", RegexOption.IGNORE_CASE)

    fun buildPreviousMonthSummary(
        options: FilterOptions,
        refCal: Calendar = Calendar.getInstance()
    ): LedgerSummary {
        val prev = (refCal.clone() as Calendar).apply { add(Calendar.MONTH, -1) }
        val py = prev.get(Calendar.YEAR)
        val pm = prev.get(Calendar.MONTH)
        val lastDay = prev.getActualMaximum(Calendar.DAY_OF_MONTH)

        val startCal = Calendar.getInstance().apply {
            set(py, pm, 1, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val endCal = Calendar.getInstance().apply {
            set(py, pm, lastDay, 23, 59, 59)
            set(Calendar.MILLISECOND, 999)
        }
        val period = "${bnMonths[pm]} $py"
        return buildSummaryForRange(
            startMs = startCal.timeInMillis,
            endMs = endCal.timeInMillis,
            title = "মাসিক আর্থিক সারসংক্ষেপ",
            periodLabel = period,
            options = options,
            isMonthlyClosing = true,
            newMonthLabel = "১ ${bnMonths[refCal.get(Calendar.MONTH)]} ${refCal.get(Calendar.YEAR)}"
        )
    }

    fun buildCustomRangeSummary(
        startMs: Long,
        endMs: Long,
        options: FilterOptions
    ): LedgerSummary {
        val df = SimpleDateFormat("dd MMM yyyy", Locale.US)
        val label = "${df.format(Date(startMs))} – ${df.format(Date(endMs))}"
        return buildSummaryForRange(
            startMs = startMs,
            endMs = endMs,
            title = "আর্থিক রিপোর্ট",
            periodLabel = label,
            options = options,
            isMonthlyClosing = false,
            newMonthLabel = df.format(Date(endMs))
        )
    }

    fun buildCsv(summary: LedgerSummary): String {
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val sb = StringBuilder("\uFEFF") // UTF-8 BOM for Excel Bangla support
        sb.append("Date,Account,Channel,Type,SpendCategory,Amount,Balance,Excluded,SMS\n")
        for (tx in summary.transactions) {
            val status = when (tx.category) {
                TxCategory.INCOME -> "Income"
                TxCategory.EXPENSE -> "Expense"
                TxCategory.CARD_SPEND -> "Card Spend"
                TxCategory.TRANSFER -> "Internal Transfer"
                TxCategory.CARD_BILL -> "Card Bill Payment"
            }
            val cat = if (tx.category == TxCategory.EXPENSE || tx.category == TxCategory.CARD_SPEND) tx.spendTag else "-"
            val bal = tx.balance?.let { String.format(Locale.US, "%.2f", it) } ?: ""
            val cleanBody = tx.body.replace("\r", " ").replace("\n", " ").replace("\"", "\"\"")
            sb.append("\"${df.format(Date(tx.timestamp))}\",")
            sb.append("\"${tx.account}\",")
            sb.append("\"${tx.channel.name}\",")
            sb.append("\"$status\",")
            sb.append("\"$cat\",")
            sb.append("${String.format(Locale.US, "%.2f", tx.amount)},")
            sb.append("$bal,")
            sb.append("${if (tx.isManualExcluded) "YES" else "NO"},")
            sb.append("\"$cleanBody\"\n")
        }
        return sb.toString()
    }

    private fun buildSummaryForRange(
        startMs: Long,
        endMs: Long,
        title: String,
        periodLabel: String,
        options: FilterOptions,
        isMonthlyClosing: Boolean,
        newMonthLabel: String
    ): LedgerSummary {
        val nowMs = System.currentTimeMillis()
        val fullInbox = queryAllFinancialSms(0L, maxOf(endMs, nowMs))
        classifyTransactions(fullInbox)

        // Discover all accounts across inbox for per-account Switches in Settings
        val detectedAccounts = fullInbox
            .map { AccountInfo(it.account, it.channel) }
            .distinctBy { it.name }
            .sortedWith(compareBy<AccountInfo> { it.channel.ordinal }.thenBy { it.name })

        // Apply per-account enable/disable filter & manual exclusions
        val activeSmsUpToEnd = fullInbox.filter { tx ->
            tx.timestamp <= endMs && !options.disabledAccounts.contains(tx.account)
        }
        for (tx in activeSmsUpToEnd) {
            tx.isManualExcluded = options.excludedTxIds.contains(tx.txId)
        }

        val windowTx = activeSmsUpToEnd
            .filter { it.timestamp in startMs..endMs }
            .sortedByDescending { it.timestamp }

        val countedWindowTx = windowTx.filter { !it.isManualExcluded }

        // Opening & Closing Balances (Cash accounts only: BANK + MFS)
        val cashAccounts = activeSmsUpToEnd
            .filter { it.channel != Channel.CARD && it.balance != null }
            .map { it.account }
            .distinct()
            .sorted()

        val openingMap = LinkedHashMap<String, Double>()
        val closingMap = LinkedHashMap<String, Double>()

        for (acc in cashAccounts) {
            val accList = activeSmsUpToEnd.filter { it.account == acc && it.channel != Channel.CARD && it.balance != null }
            val beforeStart = accList.filter { it.timestamp < startMs }.maxByOrNull { it.timestamp }
            val openingBal = if (beforeStart != null) {
                beforeStart.balance
            } else {
                val firstInWindow = accList.filter { it.timestamp in startMs..endMs }.minByOrNull { it.timestamp }
                if (firstInWindow?.balance != null) {
                    when (firstInWindow.type) {
                        TxType.CREDIT -> (firstInWindow.balance - firstInWindow.amount).coerceAtLeast(0.0)
                        TxType.DEBIT -> firstInWindow.balance + firstInWindow.amount
                        TxType.CARD_PAYMENT_CONFIRM -> firstInWindow.balance
                    }
                } else null
            }
            if (openingBal != null) openingMap[acc] = openingBal

            val latestUpToEnd = accList.maxByOrNull { it.timestamp }?.balance
            if (latestUpToEnd != null) closingMap[acc] = latestUpToEnd
        }

        // Credit Card Available Limits (enabled cards only, kept separate from cash)
        val cardLimits = LinkedHashMap<String, Double>()
        val cardAccounts = activeSmsUpToEnd
            .filter { it.channel == Channel.CARD && it.balance != null }
            .map { it.account }
            .distinct()
            .sorted()
        for (cAcc in cardAccounts) {
            val latest = activeSmsUpToEnd
                .filter { it.account == cAcc && it.channel == Channel.CARD && it.balance != null }
                .maxByOrNull { it.timestamp }?.balance
            if (latest != null) cardLimits[cAcc] = latest
        }

        // New Credits (excluding internal transfers & manually excluded)
        val creditMap = groupSumsByAccount(countedWindowTx.filter { it.category == TxCategory.INCOME })
        val totalNewCredit = creditMap.values.sum()

        // Expenses by channel
        val bankExpList = countedWindowTx.filter { it.channel == Channel.BANK && it.category == TxCategory.EXPENSE }
        val cardExpList = countedWindowTx.filter { it.channel == Channel.CARD && it.category == TxCategory.CARD_SPEND }
        val mfsExpList = countedWindowTx.filter { it.channel == Channel.MFS && it.category == TxCategory.EXPENSE }

        val bankExpMap = groupSumsByAccount(bankExpList)
        val cardExpMap = groupSumsByAccount(cardExpList)
        val mfsExpMap = groupSumsByAccount(mfsExpList)

        val bankExpTotal = bankExpMap.values.sum()
        val cardExpTotal = cardExpMap.values.sum()
        val mfsExpTotal = mfsExpMap.values.sum()
        val totalExpense = bankExpTotal + cardExpTotal + mfsExpTotal

        // Expense by Auto Category Tag
        val spendTagMap = LinkedHashMap<String, Double>()
        for (tx in (bankExpList + cardExpList + mfsExpList)) {
            spendTagMap[tx.spendTag] = (spendTagMap[tx.spendTag] ?: 0.0) + tx.amount
        }
        val sortedSpendTags = spendTagMap.entries
            .sortedByDescending { it.value }
            .associate { it.key to it.value }

        val openingTotal = openingMap.values.sum()
        val closingTotal = closingMap.values.sum()

        val reportText = formatReportText(
            title = title,
            periodLabel = periodLabel,
            isMonthlyClosing = isMonthlyClosing,
            newMonthLabel = newMonthLabel,
            openingTotal = openingTotal,
            openingMap = openingMap,
            newCreditTotal = totalNewCredit,
            creditMap = creditMap,
            totalExpense = totalExpense,
            bankExpTotal = bankExpTotal,
            bankExpMap = bankExpMap,
            cardExpTotal = cardExpTotal,
            cardExpMap = cardExpMap,
            mfsExpTotal = mfsExpTotal,
            mfsExpMap = mfsExpMap,
            closingTotal = closingTotal,
            closingMap = closingMap,
            cardLimits = cardLimits
        )

        return LedgerSummary(
            title = title,
            periodLabel = periodLabel,
            startMs = startMs,
            endMs = endMs,
            openingTotal = openingTotal,
            openingByAccount = openingMap,
            newCreditTotal = totalNewCredit,
            newCreditByAccount = creditMap,
            totalExpense = totalExpense,
            bankExpenseTotal = bankExpTotal,
            bankExpenseByAccount = bankExpMap,
            cardExpenseTotal = cardExpTotal,
            cardExpenseByAccount = cardExpMap,
            mfsExpenseTotal = mfsExpTotal,
            mfsExpenseByAccount = mfsExpMap,
            expenseBySpendTag = sortedSpendTags,
            closingTotal = closingTotal,
            closingByAccount = closingMap,
            cardLimitsByAccount = cardLimits,
            transactions = windowTx,
            detectedAccounts = detectedAccounts,
            reportText = reportText
        )
    }

    private fun formatReportText(
        title: String,
        periodLabel: String,
        isMonthlyClosing: Boolean,
        newMonthLabel: String,
        openingTotal: Double,
        openingMap: Map<String, Double>,
        newCreditTotal: Double,
        creditMap: Map<String, Double>,
        totalExpense: Double,
        bankExpTotal: Double,
        bankExpMap: Map<String, Double>,
        cardExpTotal: Double,
        cardExpMap: Map<String, Double>,
        mfsExpTotal: Double,
        mfsExpMap: Map<String, Double>,
        closingTotal: Double,
        closingMap: Map<String, Double>,
        cardLimits: Map<String, Double>
    ): String {
        val sb = StringBuilder()
        sb.append("📅 $title ($periodLabel)\n")
        sb.append("━━━━━━━━━━━━━━━━━━━━\n")

        sb.append("💰 ওপেনিং ব্যালেন্স: ${fmt(openingTotal)} টাকা\n")
        appendTreeMap(sb, openingMap, "  ")

        if (newCreditTotal > 0.0) {
            sb.append("\n➕ নতুন জমা (ক্রেডিট): ${fmt(newCreditTotal)} টাকা\n")
            appendTreeMap(sb, creditMap, "  ")
        }

        sb.append("\n💸 মোট খরচ: ${fmt(totalExpense)} টাকা\n")
        if (bankExpTotal > 0.0) {
            sb.append("  🏦 ব্যাংক অ্যাকাউন্ট: ${fmt(bankExpTotal)} টাকা\n")
            appendTreeMap(sb, bankExpMap, "    ")
        }
        if (cardExpTotal > 0.0) {
            sb.append("  💳 ক্রেডিট কার্ড: ${fmt(cardExpTotal)} টাকা\n")
            appendTreeMap(sb, cardExpMap, "    ")
        }
        if (mfsExpTotal > 0.0) {
            sb.append("  📱 MFS: ${fmt(mfsExpTotal)} টাকা\n")
            appendTreeMap(sb, mfsExpMap, "    ")
        }

        val balHeader = if (isMonthlyClosing) {
            "🚀 নতুন মাসের নগদ ব্যালেন্স ($newMonthLabel)"
        } else {
            "🏦 বর্তমান নগদ ব্যালেন্স ($newMonthLabel)"
        }
        sb.append("\n$balHeader:\n")
        if (closingMap.isEmpty()) {
            sb.append("  তথ্য পাওয়া যায়নি\n")
        } else {
            appendTreeMap(sb, closingMap, "  ")
            sb.append("  ★ মোট নগদ ব্যালেন্স: ${fmt(closingTotal)} টাকা\n")
        }

        if (cardLimits.isNotEmpty()) {
            sb.append("\n💳 কার্ড অ্যাভেইলেবল লিমিট:\n")
            appendTreeMap(sb, cardLimits, "  ")
        }

        return sb.toString().trim()
    }

    private fun appendTreeMap(sb: StringBuilder, map: Map<String, Double>, indent: String) {
        val entries = map.entries.toList()
        entries.forEachIndexed { idx, entry ->
            val branch = if (idx == entries.lastIndex) "└" else "├"
            sb.append("$indent$branch ${entry.key}: ${fmt(entry.value)} টাকা\n")
        }
    }

    private fun groupSumsByAccount(list: List<SmsTx>): Map<String, Double> {
        val map = LinkedHashMap<String, Double>()
        for (tx in list) {
            map[tx.account] = (map[tx.account] ?: 0.0) + tx.amount
        }
        return map.entries.sortedByDescending { it.value }.associate { it.key to it.value }
    }

    // ---- Silent Double-Count Prevention & Spend Categorization ----

    private fun classifyTransactions(list: List<SmsTx>) {
        for (tx in list) {
            tx.category = when {
                tx.channel == Channel.CARD && tx.type == TxType.DEBIT -> TxCategory.CARD_SPEND
                tx.channel == Channel.CARD && tx.type == TxType.CARD_PAYMENT_CONFIRM -> TxCategory.CARD_BILL
                tx.type == TxType.CREDIT && tx.isAddMoneyHint -> TxCategory.TRANSFER
                tx.type == TxType.CREDIT -> TxCategory.INCOME
                else -> TxCategory.EXPENSE
            }
            tx.spendTag = detectSpendCategory(tx)
        }

        // Layer 1: Direct credit card bill payment keywords on BANK/MFS debits
        val cardBillKeywords = listOf(
            "card bill", "cc bill", "credit card bill", "credit card payment",
            "visa bill", "mastercard bill", "amex bill", "card payment", "pay credit card"
        )
        for (tx in list) {
            if (tx.channel != Channel.CARD && tx.type == TxType.DEBIT) {
                val lower = tx.body.lowercase(Locale.ROOT)
                if (cardBillKeywords.any { lower.contains(it) }) {
                    tx.category = TxCategory.CARD_BILL
                }
            }
        }

        // Layer 2: 48-hour cross-match between BANK/MFS debit and CARD payment confirmation
        val cardConfirms = list.filter { it.channel == Channel.CARD && it.type == TxType.CARD_PAYMENT_CONFIRM }
            .sortedBy { it.timestamp }
        val usedConfirmIdx = HashSet<Int>()

        for (tx in list.sortedBy { it.timestamp }) {
            if (tx.channel != Channel.CARD && tx.type == TxType.DEBIT && tx.category == TxCategory.EXPENSE) {
                val idx = cardConfirms.indices.firstOrNull { i ->
                    !usedConfirmIdx.contains(i) &&
                        abs(cardConfirms[i].amount - tx.amount) < 0.01 &&
                        (cardConfirms[i].timestamp - tx.timestamp) in (-2L * 3600_000L)..(48L * 3600_000L)
                }
                if (idx != null) {
                    usedConfirmIdx.add(idx)
                    tx.category = TxCategory.CARD_BILL
                }
            }
        }

        // Layer 3: Universal 48-hour internal transfer cross-match (Any Bank/MFS A -> Any Bank/MFS B)
        val cashDebits = list.filter { it.channel != Channel.CARD && it.type == TxType.DEBIT && it.category == TxCategory.EXPENSE }
            .sortedBy { it.timestamp }
        val cashCredits = list.filter { it.channel != Channel.CARD && it.type == TxType.CREDIT && (it.category == TxCategory.INCOME || it.isAddMoneyHint) }
            .sortedBy { it.timestamp }
        val matchedCredits = HashSet<Int>()

        for (d in cashDebits) {
            val idx = cashCredits.indices.firstOrNull { i ->
                val c = cashCredits[i]
                !matchedCredits.contains(i) &&
                    c.account != d.account &&
                    abs(c.amount - d.amount) < 0.01 &&
                    (c.timestamp - d.timestamp) in (-2L * 3600_000L)..(48L * 3600_000L)
            }
            if (idx != null) {
                matchedCredits.add(idx)
                d.category = TxCategory.TRANSFER
                cashCredits[idx].category = TxCategory.TRANSFER
            }
        }
    }

    private fun detectSpendCategory(tx: SmsTx): String {
        val b = tx.body.lowercase(Locale.ROOT)
        return when {
            b.contains("loan") || b.contains("emi") || b.contains("interest") ||
                b.contains("installment") || b.contains("redemption") -> "লোন ও কিস্তি"
            b.contains("atm") || b.contains("cash out") || b.contains("cash-out") ||
                b.contains("withdrawn") -> "এটিএম / ক্যাশ আউট"
            b.contains("rechar") || b.contains("bill") || b.contains("desco") ||
                b.contains("dpdc") || b.contains("wasa") || b.contains("titas") ||
                b.contains("utility") || b.contains("electricity") || b.contains("gas") ||
                b.contains("internet") -> "রিচার্জ ও ইউটিলিটি"
            tx.channel == Channel.CARD || b.contains("pos") || b.contains("purchase") ||
                b.contains("merchant") || b.contains("payment") -> "কার্ড ও শপিং"
            b.contains("send money") || b.contains("npsb") || b.contains("beftn") ||
                b.contains("rtgs") || b.contains("transfer") -> "ফান্ড ট্রান্সফার"
            else -> "সাধারণ খরচ"
        }
    }

    // ---- Universal SMS Inbox Query & Loan/Reminder-Safe Parser ----

    private fun queryAllFinancialSms(fromMs: Long, toMs: Long): List<SmsTx> {
        val results = mutableListOf<SmsTx>()
        val projection = arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE)
        val selection = "${Telephony.Sms.DATE} >= ? AND ${Telephony.Sms.DATE} <= ?"
        val args = arrayOf(fromMs.toString(), toMs.toString())

        try {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                projection,
                selection,
                args,
                "${Telephony.Sms.DATE} ASC"
            )?.use { cursor ->
                val addrIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)

                while (cursor.moveToNext()) {
                    val sender = cursor.getString(addrIdx)?.trim().orEmpty()
                    val body = cursor.getString(bodyIdx)?.trim().orEmpty()
                    val ts = cursor.getLong(dateIdx)
                    if (sender.isEmpty() || body.isEmpty()) continue
                    if (isPersonalMobileNumber(sender)) continue

                    val parsed = parseFinancialSms(sender, body, ts) ?: continue
                    results.add(parsed)
                }
            }
        } catch (_: Exception) {
        }
        return results
    }

    private fun isPersonalMobileNumber(sender: String): Boolean {
        val digits = sender.filter { it.isDigit() }
        if (digits.length < 10) return false
        if (sender.any { it.isLetter() }) return false
        return digits.startsWith("01") || digits.startsWith("8801")
    }

    private fun parseFinancialSms(sender: String, body: String, ts: Long): SmsTx? {
        val lower = body.lowercase(Locale.ROOT)
        val senderUpper = sender.uppercase(Locale.ROOT)

        // Strict ignore: OTPs, promos, failures, statements, Loan Outstanding & EMI reminders
        val ignoreWords = listOf(
            "otp", "one time password", "verification code", "security code",
            "declined", "failed", "unsuccessful", "insufficient", "login", "logged in",
            "cashback offer", "promo", "discount", "apply now", "emi offer",
            "minimum due", "statement is ready", "e-statement", "due date",
            "last date of payment", "pin reset", "requested for", "invalid pin",
            "emi/overdue", "emi due", "installment due", "total due", "overdue amount",
            "loan status", "next installment", "repayment schedule", "has been paid successfully",
            "please deposit", "kindly deposit", "please pay", "kindly pay",
            "kindly ignore", "ignore if already", "if already deposited", "if already paid",
            "please ensure", "keep sufficient", "reminder", "loan emi of"
        )
        if (ignoreWords.any { lower.contains(it) }) return null

        // Block any loan outstanding notice that is not an explicit account debit
        val hasExplicitDebit = lower.contains("debited") || lower.contains("withdrawn") || lower.contains("deducted")
        if ((lower.contains("principal outstanding") || lower.contains("loan outstanding") ||
                lower.contains("outstanding is") || lower.contains("outstanding balance")) && !hasExplicitDebit
        ) {
            return null
        }

        val (accountName, channel) = identifyAccountAndChannel(senderUpper, lower) ?: return null

        val isAddMoney = lower.contains("add money") || lower.contains("bank to bkash") ||
            lower.contains("card to bkash") || lower.contains("bank to nagad") ||
            lower.contains("card to nagad")

        val isCardPaymentConfirm = channel == Channel.CARD && (
            lower.contains("payment received") || lower.contains("received payment") ||
                lower.contains("thank you for your payment") || lower.contains("credited")
            )

        val type: TxType = when {
            isCardPaymentConfirm -> TxType.CARD_PAYMENT_CONFIRM
            channel == Channel.CARD -> {
                val cardDebit = lower.contains("purchase") || lower.contains("txn") ||
                    lower.contains("spent") || lower.contains("debited") ||
                    lower.contains("charged") || lower.contains("pos") ||
                    lower.contains("used at") || lower.contains("payment to")
                if (cardDebit) TxType.DEBIT else return null
            }
            channel == Channel.MFS -> {
                val mfsCredit = isAddMoney || lower.contains("received") ||
                    lower.contains("cash in") || lower.contains("cash-in") ||
                    lower.contains("credited") || lower.contains("refund")
                val mfsDebit = lower.contains("cash out") || lower.contains("cash-out") ||
                    lower.contains("send money") || lower.contains("payment") ||
                    lower.contains("pay bill") || lower.contains("bill pay") ||
                    lower.contains("recharge") || lower.contains("debited") ||
                    lower.contains("transfer to") || lower.contains("purchase")
                when {
                    mfsCredit && !mfsDebit -> TxType.CREDIT
                    mfsDebit && !mfsCredit -> TxType.DEBIT
                    isAddMoney -> TxType.CREDIT
                    lower.contains("payment received") -> TxType.CREDIT
                    else -> return null
                }
            }
            else -> {
                // Bank account: require explicit debit/credit wording (avoid bare "deposited" in reminders)
                val bankCredit = lower.contains("credited") ||
                    lower.contains("has been deposited") ||
                    lower.contains("is deposited") ||
                    lower.contains("cash deposit of")
                val bankDebit = hasExplicitDebit || lower.contains("transferred from")
                when {
                    bankCredit && !bankDebit -> TxType.CREDIT
                    bankDebit && !bankCredit -> TxType.DEBIT
                    else -> return null
                }
            }
        }

        // Remove Balance and any Loan Outstanding segments before extracting transaction amount
        val balMatch = balanceRegex.find(body)
        val balance = balMatch?.groupValues?.get(1)?.let { parseAmount(it) }
        var cleanForAmount = if (balMatch != null) body.removeRange(balMatch.range) else body
        cleanForAmount = outstandingRegex.replace(cleanForAmount, " ")

        val amtStr = currencyAmountRegex.find(cleanForAmount)?.groupValues?.get(1)
            ?: trailingCurrencyRegex.find(cleanForAmount)?.groupValues?.get(1)
            ?: actionAmountRegex.find(cleanForAmount)?.groupValues?.get(1)
            ?: return null

        val amount = parseAmount(amtStr) ?: return null
        if (amount <= 0.0) return null

        val txId = "${ts}_${senderUpper.hashCode()}_${(amount * 100).toLong()}"

        return SmsTx(
            txId = txId,
            account = accountName,
            channel = channel,
            type = type,
            amount = amount,
            balance = balance,
            timestamp = ts,
            sender = sender,
            body = body,
            isAddMoneyHint = isAddMoney
        )
    }

    private fun identifyAccountAndChannel(senderUpper: String, bodyLower: String): Pair<String, Channel>? {
        val mfsMap = listOf(
            Pair(listOf("BKASH", "B-KASH"), "bKash"),
            Pair(listOf("NAGAD"), "Nagad"),
            Pair(listOf("ROCKET", "16216"), "Rocket"),
            Pair(listOf("UPAY"), "Upay"),
            Pair(listOf("CELLFIN"), "CellFin"),
            Pair(listOf("TAP", "T-CASH"), "Tap"),
            Pair(listOf("MCASH"), "MCash"),
            Pair(listOf("OKWALLET", "OK WALLET"), "OK Wallet")
        )
        for ((keys, label) in mfsMap) {
            if (keys.any { senderUpper.contains(it) }) return Pair(label, Channel.MFS)
        }

        val isCardAlert = bodyLower.contains("ebl cards") ||
            bodyLower.contains("credit card") ||
            bodyLower.contains("purchase txn") ||
            senderUpper.contains("CARD") ||
            senderUpper.contains("AMEX") ||
            (cardMaskRegex.containsMatchIn(bodyLower) && !bankAccMaskRegex.containsMatchIn(bodyLower))

        val normalizedBank = normalizeBankName(senderUpper, bodyLower)
        if (isCardAlert) {
            val cardLabel = when {
                normalizedBank != null && !normalizedBank.contains("CARD") -> "$normalizedBank CARD"
                normalizedBank != null -> normalizedBank
                else -> cleanSender(senderUpper) + " CARD"
            }
            return Pair(cardLabel, Channel.CARD)
        }

        if (normalizedBank != null) return Pair(normalizedBank, Channel.BANK)

        val hasCurrency = bodyLower.contains("bdt") || bodyLower.contains("tk") || bodyLower.contains("taka")
        val hasBankWords = bodyLower.contains("debited") || bodyLower.contains("credited") ||
            bodyLower.contains("withdrawn") || bankAccMaskRegex.containsMatchIn(bodyLower)
        if (hasCurrency && hasBankWords) {
            return Pair(cleanSender(senderUpper), Channel.BANK)
        }
        return null
    }

    private fun normalizeBankName(senderUpper: String, bodyLower: String): String? {
        val rules = listOf(
            Pair(listOf("PRIME"), "PRIMEBANK"),
            Pair(listOf("EBL", "EASTERN"), "EBL"),
            Pair(listOf("CITY", "AMEX"), "CITY BANK"),
            Pair(listOf("BRAC"), "BRAC BANK"),
            Pair(listOf("DBBL", "DUTCH"), "DBBL"),
            Pair(listOf("IBBL", "ISLAMI"), "IBBL"),
            Pair(listOf("MTB", "MUTUAL"), "MTB"),
            Pair(listOf("UCB", "UNITED COMMERCIAL"), "UCB"),
            Pair(listOf("PUBALI"), "PUBALI BANK"),
            Pair(listOf("SONALI"), "SONALI BANK"),
            Pair(listOf("AGRANI"), "AGRANI BANK"),
            Pair(listOf("JANATA"), "JANATA BANK"),
            Pair(listOf("RUPALI"), "RUPALI BANK"),
            Pair(listOf("BANKASIA", "BANK ASIA"), "BANK ASIA"),
            Pair(listOf("TRUST"), "TRUST BANK"),
            Pair(listOf("SCB", "STANDARD CHARTERED"), "SCB"),
            Pair(listOf("HSBC"), "HSBC"),
            Pair(listOf("ABBANK", "AB BANK"), "AB BANK"),
            Pair(listOf("ONEBANK", "ONE BANK"), "ONE BANK"),
            Pair(listOf("JAMUNA"), "JAMUNA BANK"),
            Pair(listOf("MERCANTILE"), "MERCANTILE BANK"),
            Pair(listOf("SOUTHEAST", "SEBL"), "SOUTHEAST BANK"),
            Pair(listOf("EXIM"), "EXIM BANK"),
            Pair(listOf("DHAKABANK", "DHAKA BANK"), "DHAKA BANK"),
            Pair(listOf("NCC"), "NCC BANK"),
            Pair(listOf("PREMIER"), "PREMIER BANK"),
            Pair(listOf("IFB", "IFIC"), "IFIC BANK"),
            Pair(listOf("AL-ARAFAH", "AIBL"), "AIBL"),
            Pair(listOf("SIBL", "SOCIAL ISLAMI"), "SIBL"),
            Pair(listOf("FSIBL", "FIRST SECURITY"), "FSIBL"),
            Pair(listOf("MEGHNA"), "MEGHNA BANK"),
            Pair(listOf("MIDLAND"), "MIDLAND BANK"),
            Pair(listOf("NRB"), "NRB BANK"),
            Pair(listOf("COMMUNITY"), "COMMUNITY BANK")
        )
        for ((keys, label) in rules) {
            if (keys.any { senderUpper.contains(it) }) return label
        }
        if (bodyLower.contains("prime bank")) return "PRIMEBANK"
        if (bodyLower.contains("eastern bank") || bodyLower.contains("ebl cards")) return "EBL"
        return null
    }

    private fun cleanSender(s: String): String =
        s.replace(Regex("[^A-Z0-9 ]"), " ").trim().replace(Regex("\\s+"), " ").take(18).ifEmpty { "BANK" }

    private fun parseAmount(raw: String): Double? = raw.replace(",", "").trim().toDoubleOrNull()

    fun fmt(v: Double): String = moneyFmt.format(v)
}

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

    data class SmsTx(
        val bank: String,
        val type: String,
        val amount: Double,
        val balance: Double?,
        val timestamp: Long,
        val sender: String,
        val body: String,
        var isInternalTransfer: Boolean = false
    )

    data class LedgerReport(
        val text: String,
        val txCount: Int
    )

    private val moneyFmt = DecimalFormat("#,##0.##", DecimalFormatSymbols(Locale.US))
    private val bnMonths = arrayOf(
        "জানুয়ারি", "ফেব্রুয়ারি", "মার্চ", "এপ্রিল", "মে", "জুন",
        "জুলাই", "আগস্ট", "সেপ্টেম্বর", "অক্টোবর", "নভেম্বর", "ডিসেম্বর"
    )

    private val balanceRegex = Regex(
        """(?:current\s+balance|avail(?:able)?\s+bal(?:ance)?|balance)\s*(?:is|:)?\s*(?:bdt|tk\.?)?\s*([0-9,]+(?:\.[0-9]{1,2})?)""",
        RegexOption.IGNORE_CASE
    )
    private val currencyAmountRegex = Regex(
        """(?:bdt|tk\.?)\s*([0-9,]+(?:\.[0-9]{1,2})?)""",
        RegexOption.IGNORE_CASE
    )
    private val actionAmountRegex = Regex(
        """(?:debited|credited|withdrawn)\s*(?:with|by|of|for)?\s*(?:bdt|tk\.?)?\s*([0-9,]+(?:\.[0-9]{1,2})?)""",
        RegexOption.IGNORE_CASE
    )
    private val cardMaskRegex = Regex("""\bcard\s*\*+\d+""", RegexOption.IGNORE_CASE)

    fun buildMidMonthReport(refCal: Calendar = Calendar.getInstance()): LedgerReport {
        val year = refCal.get(Calendar.YEAR)
        val month = refCal.get(Calendar.MONTH)

        val startCal = Calendar.getInstance().apply {
            set(year, month, 1, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val endCal = Calendar.getInstance().apply {
            set(year, month, 20, 23, 59, 59)
            set(Calendar.MILLISECOND, 999)
        }

        val startMs = startCal.timeInMillis
        val endMs = endCal.timeInMillis
        val allTx = readAndClassifyTransactions(startMs, endMs)
        val windowTx = allTx.filter { it.timestamp in startMs..endMs }

        val primeExpense = windowTx.filter { it.bank == "PRIME" && it.type == "DEBIT" && !it.isInternalTransfer }.sumOf { it.amount }
        val eblExpense = windowTx.filter { it.bank == "EBL" && it.type == "DEBIT" && !it.isInternalTransfer }.sumOf { it.amount }
        val totalExpense = primeExpense + eblExpense
        val transferTotal = windowTx.filter { it.bank == "PRIME" && it.type == "DEBIT" && it.isInternalTransfer }.sumOf { it.amount }

        val primeBal = findLatestBalance("PRIME", endMs)
        val eblBal = findLatestBalance("EBL", endMs)

        val monthLabel = "${bnMonths[month]} $year"
        val sb = StringBuilder()
        sb.append("📊 মিড-মান্থ খরচ রিপোর্ট (১–২০ $monthLabel)\n")
        sb.append("━━━━━━━━━━━━━━━━━━\n")
        sb.append("💸 মোট প্রকৃত খরচ: ${fmt(totalExpense)} টাকা\n")
        sb.append("  ├ Prime Bank: ${fmt(primeExpense)} টাকা\n")
        sb.append("  └ EBL Account: ${fmt(eblExpense)} টাকা\n")
        if (transferTotal > 0.0) {
            sb.append("🔄 Prime → EBL ট্রান্সফার: ${fmt(transferTotal)} টাকা (খরচে ধরা হয়নি)\n")
        }
        sb.append("\n💰 সর্বশেষ ব্যালেন্স (২০ তারিখ পর্যন্ত):\n")
        sb.append("  ├ Prime Bank: ${fmtBal(primeBal)}\n")
        sb.append("  └ EBL Account: ${fmtBal(eblBal)}")
        if (primeBal != null || eblBal != null) {
            sb.append("\n  ★ মোট ব্যালেন্স: ${fmt((primeBal ?: 0.0) + (eblBal ?: 0.0))} টাকা")
        }

        return LedgerReport(sb.toString(), windowTx.size)
    }

    fun buildMonthlyClosingReport(refCal: Calendar = Calendar.getInstance()): LedgerReport {
        val newMonth = refCal.get(Calendar.MONTH)
        val newYear = refCal.get(Calendar.YEAR)

        val prevCal = (refCal.clone() as Calendar).apply { add(Calendar.MONTH, -1) }
        val prevYear = prevCal.get(Calendar.YEAR)
        val prevMonth = prevCal.get(Calendar.MONTH)
        val lastDay = prevCal.getActualMaximum(Calendar.DAY_OF_MONTH)

        val startCal = Calendar.getInstance().apply {
            set(prevYear, prevMonth, 1, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val endCal = Calendar.getInstance().apply {
            set(prevYear, prevMonth, lastDay, 23, 59, 59)
            set(Calendar.MILLISECOND, 999)
        }

        val startMs = startCal.timeInMillis
        val endMs = endCal.timeInMillis
        val allTx = readAndClassifyTransactions(startMs, endMs)
        val windowTx = allTx.filter { it.timestamp in startMs..endMs }

        val primeCredit = windowTx.filter { it.bank == "PRIME" && it.type == "CREDIT" }.sumOf { it.amount }
        val eblOtherCredit = windowTx.filter { it.bank == "EBL" && it.type == "CREDIT" && !it.isInternalTransfer }.sumOf { it.amount }
        val totalCredit = primeCredit + eblOtherCredit

        val primeExpense = windowTx.filter { it.bank == "PRIME" && it.type == "DEBIT" && !it.isInternalTransfer }.sumOf { it.amount }
        val eblExpense = windowTx.filter { it.bank == "EBL" && it.type == "DEBIT" && !it.isInternalTransfer }.sumOf { it.amount }
        val totalExpense = primeExpense + eblExpense

        val transferTotal = windowTx.filter { it.bank == "PRIME" && it.type == "DEBIT" && it.isInternalTransfer }.sumOf { it.amount }
        val netSavings = totalCredit - totalExpense

        val primeBal = findLatestBalance("PRIME", endMs)
        val eblBal = findLatestBalance("EBL", endMs)

        val prevLabel = "${bnMonths[prevMonth]} $prevYear"
        val newStartLabel = "১ ${bnMonths[newMonth]} $newYear"

        val sb = StringBuilder()
        sb.append("📅 মাসিক ব্যাংক সারসংক্ষেপ ($prevLabel)\n")
        sb.append("━━━━━━━━━━━━━━━━━━\n")
        sb.append("📥 মোট ক্রেডিটেড (আয়): ${fmt(totalCredit)} টাকা\n")
        if (eblOtherCredit > 0.0) {
            sb.append("  ├ Prime Bank আয়: ${fmt(primeCredit)} টাকা\n")
            sb.append("  └ EBL অন্যান্য ক্রেডিট: ${fmt(eblOtherCredit)} টাকা\n")
        }
        sb.append("💸 মোট খরচ: ${fmt(totalExpense)} টাকা\n")
        sb.append("  ├ Prime Bank: ${fmt(primeExpense)} টাকা\n")
        sb.append("  └ EBL Account: ${fmt(eblExpense)} টাকা\n")
        if (transferTotal > 0.0) {
            sb.append("🔄 Prime → EBL ট্রান্সফার: ${fmt(transferTotal)} টাকা (আয়/খরচে ধরা হয়নি)\n")
        }
        val sign = if (netSavings >= 0) "+" else ""
        sb.append("📈 গত মাসের নেট পরিবর্তন: $sign${fmt(netSavings)} টাকা\n")
        sb.append("\n🚀 নতুন মাসের শুরুর ব্যালেন্স ($newStartLabel):\n")
        sb.append("  ├ Prime Bank: ${fmtBal(primeBal)}\n")
        sb.append("  └ EBL Account: ${fmtBal(eblBal)}")
        if (primeBal != null || eblBal != null) {
            sb.append("\n  ★ মোট ব্যালেন্স: ${fmt((primeBal ?: 0.0) + (eblBal ?: 0.0))} টাকা")
        }

        return LedgerReport(sb.toString(), windowTx.size)
    }

    fun buildAuditLog(daysBack: Int = 60): String {
        val now = System.currentTimeMillis()
        val startMs = now - daysBack * 24L * 3600_000L
        val list = readAndClassifyTransactions(startMs, now).sortedByDescending { it.timestamp }
        if (list.isEmpty()) {
            return "গত $daysBack দিনে PRIMEBANK বা EBL অ্যাকাউন্টের কোনো লেনদেন SMS পাওয়া যায়নি।"
        }

        val df = SimpleDateFormat("dd MMM, hh:mm a", Locale.US)
        val sb = StringBuilder("🔍 অডিট লগ (গত $daysBack দিন — মোট ${list.size}টি লেনদেন):\n\n")
        for (tx in list.take(40)) {
            val tag = when {
                tx.isInternalTransfer -> "TRANSFER"
                tx.type == "CREDIT" -> "CREDIT"
                else -> "DEBIT"
            }
            sb.append("[${df.format(Date(tx.timestamp))}] ${tx.bank} • $tag • ${fmt(tx.amount)} Tk")
            if (tx.balance != null) sb.append(" (Bal: ${fmt(tx.balance)})")
            sb.append("\nSender: ${tx.sender}\n${tx.body.take(90)}\n──────────────\n")
        }
        return sb.toString().trim()
    }

    private fun readAndClassifyTransactions(startMs: Long, endMs: Long): List<SmsTx> {
        val padMs = 48L * 3600_000L
        val queryStart = startMs - padMs
        val queryEnd = endMs + padMs
        val rawList = queryBankSms(queryStart, queryEnd)

        val primeDebits = rawList.filter { it.bank == "PRIME" && it.type == "DEBIT" }.sortedBy { it.timestamp }
        val eblCredits = rawList.filter { it.bank == "EBL" && it.type == "CREDIT" }.sortedBy { it.timestamp }

        // Match Prime Debit -> EBL Credit within 48 hours of the exact same amount
        for (p in primeDebits) {
            val match = eblCredits.firstOrNull { e ->
                !e.isInternalTransfer &&
                    abs(e.amount - p.amount) < 0.01 &&
                    (e.timestamp - p.timestamp) in (-3600_000L)..(48L * 3600_000L)
            }
            if (match != null) {
                p.isInternalTransfer = true
                match.isInternalTransfer = true
            }
        }
        return rawList
    }

    private fun findLatestBalance(bank: String, upToMs: Long): Double? {
        val list = queryBankSms(0L, upToMs)
        return list
            .filter { it.bank == bank && it.balance != null }
            .maxByOrNull { it.timestamp }
            ?.balance
    }

    private fun queryBankSms(fromMs: Long, toMs: Long): List<SmsTx> {
        val results = mutableListOf<SmsTx>()
        val projection = arrayOf(
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE
        )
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

                    val bank = detectBank(sender, body) ?: continue
                    val parsed = parseSmsBody(bank, sender, body, ts) ?: continue
                    results.add(parsed)
                }
            }
        } catch (_: Exception) {
        }
        return results
    }

    private fun detectBank(sender: String, body: String): String? {
        val s = sender.uppercase(Locale.ROOT)
        val b = body.uppercase(Locale.ROOT)

        if (s.contains("PRIME") || b.contains("PRIME BANK") || b.contains("PRIMEBANK")) {
            return "PRIME"
        }
        if (s.contains("EBL") || b.contains("EBL CARDS") || b.contains("EASTERN BANK")) {
            return "EBL"
        }
        return null
    }

    private fun parseSmsBody(bank: String, sender: String, body: String, ts: Long): SmsTx? {
        val lower = body.lowercase(Locale.ROOT)

        // Ignore OTPs, failed alerts, promos, and EBL Card transactions
        val ignoredKeywords = listOf(
            "otp", "one time password", "verification code", "declined",
            "failed", "insufficient", "login", "ebl cards", "purchase txn"
        )
        if (ignoredKeywords.any { lower.contains(it) }) return null
        if (bank == "EBL" && cardMaskRegex.containsMatchIn(lower)) return null

        val isCredit = lower.contains("credited")
        val isDebit = lower.contains("debited") || lower.contains("withdrawn")
        val type = when {
            isCredit && !isDebit -> "CREDIT"
            isDebit && !isCredit -> "DEBIT"
            else -> return null
        }

        val balMatch = balanceRegex.find(body)
        val balance = balMatch?.groupValues?.get(1)?.let { parseAmount(it) }

        val bodyWithoutBalance = if (balMatch != null) {
            body.removeRange(balMatch.range)
        } else {
            body
        }

        val amtStr = currencyAmountRegex.find(bodyWithoutBalance)?.groupValues?.get(1)
            ?: actionAmountRegex.find(bodyWithoutBalance)?.groupValues?.get(1)
            ?: return null

        val amount = parseAmount(amtStr) ?: return null
        if (amount <= 0.0) return null

        return SmsTx(
            bank = bank,
            type = type,
            amount = amount,
            balance = balance,
            timestamp = ts,
            sender = sender,
            body = body
        )
    }

    private fun parseAmount(raw: String): Double? =
        raw.replace(",", "").trim().toDoubleOrNull()

    private fun fmt(v: Double): String = moneyFmt.format(v)

    private fun fmtBal(v: Double?): String =
        if (v != null) "${fmt(v)} টাকা" else "তথ্য পাওয়া যায়নি"
}

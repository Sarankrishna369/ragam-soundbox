package com.shopsoundbox.app

import java.util.Locale

data class ParsedNotification(
    val ignored: Boolean,
    val reason: String = "",
    val amount: Double = 0.0,
    val sender: String = "Customer",
    val app: String = "UPI",
    val utr: String? = null
)

object PaymentParser {

    private val PACKAGE_APP_MAP = mapOf(
        "com.google.android.apps.nbu.paisa.user" to "GPay",
        "com.google.android.apps.nbu.paisa.merchant" to "GPay Business",
        "com.phonepe.app" to "PhonePe",
        "com.phonepe.app.business" to "PhonePe Business",
        "net.one97.paytm" to "Paytm",
        "com.paytm.business" to "Paytm Business",
        "com.one97.paytm.business" to "Paytm Business",
        "com.paytm.merchants" to "Paytm Business",
        "com.bharatpe.merchant" to "BharatPe",
        "in.org.npci.upiapp" to "BHIM",
        "com.amazon.mShop.android.shopping" to "Amazon Pay",
        "in.amazon.mShop.android.shopping" to "Amazon Pay",
        "com.fampay.in" to "FamPay",
        "com.whatsapp" to "WhatsApp Pay",
        "com.dreamplug.androidapp" to "CRED",
        "money.super.payments" to "SuperMoney",
        "com.naviapp" to "Navi UPI",
        "com.freecharge.android" to "Freecharge",
        "com.mobikwik_new" to "MobiKwik",
        // Kotak Mahindra & Indian Bank Apps
        "com.msf.kbank.mobile" to "Kotak Bank",
        "com.kotak811" to "Kotak811",
        "com.kotak.bank.mobile" to "Kotak Bank",
        "com.kotak.merchant" to "Kotak Merchant",
        "com.csam.icici.bank.imobile" to "iMobile",
        "com.sbi.lotusintouch" to "YONO SBI",
        "com.sbi.upi" to "BHIM SBI Pay",
        "com.snapwork.hdfc" to "HDFC Bank",
        "com.axis.mobile" to "Axis Mobile",
        "com.upi.axispay" to "Axis Pay",
        "com.fedmobile" to "FedMobile",
        "com.canarabank.mobility" to "Canara ai1"
    )

    private val BUSINESS_PACKAGES = setOf(
        "com.google.android.apps.nbu.paisa.merchant",
        "com.phonepe.app.business",
        "com.paytm.business",
        "com.one97.paytm.business",
        "com.paytm.merchants",
        "com.bharatpe.merchant",
        "com.kotak.merchant"
    )

    // First-line security filter: immediately drops OTPs, logins, debits, and collect requests
    private val SENSITIVE_OR_REJECT_PATTERNS = listOf(
        Regex("""\b(otp|one[\s-]*time\s*password|verification\s*code|passcode|cvv|mpin|upi\s*pin|password|login\s*code)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(requested|requesting|collect\s*request|payment\s*request|has\s*requested|sent\s*(?:you\s*)?a\s*request|approve\s*(?:to\s*)?pay)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(declined|failed|unsuccessful|expired|cancelled|canceled|reversed|pending|processing|timed\s*out)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(debited|withdrawn|spent|deducted|you\s*paid|you\s*sent|paid\s*to|sent\s*to|transferred\s*to|transfer\s*to|auto[\s-]*pay|mandate|recharge\s*successful|bill\s*paid)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bsent\s+(?:rs\.?|₹|inr)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(cashback\s*offer|win\s*up\s*to|flat\s*\d+%\s*off|scratch\s*card|reward\s*unlocked|settle(?:d|ment)\s*(?:to|initiated))\b""", RegexOption.IGNORE_CASE)
    )

    private val CREDIT_PATTERN = Regex(
        """\b(received|credited|paid\s*you|has\s*paid|paid\s*by|money\s*received|payment\s*received|credited\s*by|credited\s*to|deposited|payment\s*of)\b""",
        RegexOption.IGNORE_CASE
    )

    private val AMOUNT_REGEX = Regex("""(?:₹|rs\.?|inr)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""", RegexOption.IGNORE_CASE)

    private val SENDER_PATTERNS = listOf(
        Regex("""^([A-Za-z][A-Za-z0-9 ._-]{1,35}?)\s+(?:has\s+)?paid\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:received|credited|payment\s*received|money\s*received)[^.\n]*?\bfrom\s+([A-Za-z0-9][A-Za-z0-9 .@_+-]{1,40}?)(?=\s+(?:via|on|in|into|to|at|for|ref(?:no)?|utr|rrn|txn|upi|with|successful)\b|[.,!?\n]|$)""", RegexOption.IGNORE_CASE),
        Regex("""\bfrom\s+([A-Za-z0-9][A-Za-z0-9 .@_+-]{1,40}?)(?=\s+(?:via|on|in|into|to|at|for|ref(?:no)?|utr|rrn|txn|upi|with|successful)\b|[.,!?\n]|$)""", RegexOption.IGNORE_CASE),
        Regex("""\bpaid\s+by\s+([A-Za-z0-9][A-Za-z0-9 .@_+-]{1,40}?)(?=\s+(?:via|on|in|into|to|at|for|ref(?:no)?|utr|rrn|txn|upi|with|successful)\b|[.,!?\n]|$)""", RegexOption.IGNORE_CASE)
    )

    private val UTR_WITH_PREFIX = Regex(
        """\b(?:utr|upi\s*ref(?:\s*no\.?|\s*id)?|ref(?:\s*no\.?|\s*id)?|txn(?:\s*id)?)\s*[:#-]?\s*([A-Za-z0-9]{10,22})\b""",
        RegexOption.IGNORE_CASE
    )
    private val UTR_12_DIGITS = Regex("""\b([0-9]{12})\b""")

    fun isSensitiveOrRejected(title: String, text: String): String? {
        val combined = "$title $text".trim()
        if (combined.isEmpty()) return "Empty notification"
        for (p in SENSITIVE_OR_REJECT_PATTERNS) {
            if (p.containsMatchIn(combined)) {
                return "OTP/request/debit blocked"
            }
        }
        return null
    }

    fun isKnownUpiOrBankPackage(packageName: String): Boolean {
        val pkg = packageName.lowercase(Locale.ROOT)
        return PACKAGE_APP_MAP.containsKey(pkg) ||
            pkg.contains("paisa") ||
            pkg.contains("phonepe") ||
            pkg.contains("paytm") ||
            pkg.contains("bharatpe") ||
            pkg.contains("kotak") ||
            pkg.contains("kbank") ||
            pkg.contains("upi")
    }

    private fun isSmsOrMessagingPackage(packageName: String): Boolean {
        val pkg = packageName.lowercase(Locale.ROOT)
        return pkg.contains("messaging") || pkg.contains("mms") || pkg.contains("sms")
    }

    private fun slotMatches(
        pkg: String,
        combinedLower: String,
        slot: QrSlot,
        strictMatch: Boolean
    ): Boolean {
        if (slot.appFilter == "none") return false

        val pkgMatch = when (slot.appFilter) {
            "all_upi" -> isKnownUpiOrBankPackage(pkg) || isSmsOrMessagingPackage(pkg)
            "business_only" -> pkg in BUSINESS_PACKAGES
            "kotak_bank" -> pkg.contains("kotak") || pkg.contains("kbank") || combinedLower.contains("kotak")
            "gpay_business" -> pkg == "com.google.android.apps.nbu.paisa.merchant"
            "phonepe_business" -> pkg == "com.phonepe.app.business"
            "paytm_business" -> pkg in setOf("com.paytm.business", "com.one97.paytm.business", "com.paytm.merchants")
            "gpay" -> pkg == "com.google.android.apps.nbu.paisa.user" || pkg == "com.google.android.apps.nbu.paisa.merchant"
            "phonepe" -> pkg == "com.phonepe.app" || pkg == "com.phonepe.app.business"
            "paytm" -> pkg == "net.one97.paytm" || pkg in setOf("com.paytm.business", "com.one97.paytm.business", "com.paytm.merchants")
            "bhim" -> pkg == "in.org.npci.upiapp"
            else -> false
        }
        if (!pkgMatch) return false

        if (strictMatch && (slot.vpa.isNotBlank() || slot.merchantName.isNotBlank())) {
            val vpaHit = slot.vpa.isNotBlank() && combinedLower.contains(slot.vpa.lowercase(Locale.ROOT))
            val nameHit = slot.merchantName.isNotBlank() && combinedLower.contains(slot.merchantName.lowercase(Locale.ROOT))
            val isDedicatedBizApp = pkg in BUSINESS_PACKAGES && slot.appFilter in setOf("gpay_business", "phonepe_business", "paytm_business")
            if (!vpaHit && !nameHit && !isDedicatedBizApp) return false
        }
        return true
    }

    fun matchesQrFilter(packageName: String, title: String, text: String, filter: QrFilterConfig): Pair<Boolean, String> {
        val pkg = packageName.lowercase(Locale.ROOT)
        val combinedLower = "$title $text".lowercase(Locale.ROOT)

        // If notification comes from messaging/SMS, ONLY allow if Bank Credit Alerts is enabled AND it explicitly mentions credited/received
        if (isSmsOrMessagingPackage(pkg)) {
            if (!filter.allowBankCreditAlerts) {
                return false to "Bank credit alerts disabled"
            }
            if (!combinedLower.contains("credited") && !combinedLower.contains("received")) {
                return false to "Not a bank credit alert"
            }
        }

        // Optional Bank / Account keyword filter (e.g., "kotak" or last 4 digits "1234")
        if (filter.accountKeyword.isNotBlank()) {
            val kw = filter.accountKeyword.trim().lowercase(Locale.ROOT)
            if (!combinedLower.contains(kw)) {
                return false to "Does not match keyword '$kw'"
            }
        }

        // Bank credit alert containing "credited" passes when allowBankCreditAlerts is on
        val isCreditBanner = filter.allowBankCreditAlerts &&
            (combinedLower.contains("credited") || combinedLower.contains("kotak"))

        val match1 = slotMatches(pkg, combinedLower, filter.qr1, filter.strictMatch)
        val match2 = slotMatches(pkg, combinedLower, filter.qr2, filter.strictMatch)

        if (!match1 && !match2 && !isCreditBanner) {
            return false to "Filtered out by QR/Bank settings"
        }
        return true to ""
    }

    fun detectApp(packageName: String, title: String, text: String): String {
        val pkg = packageName.trim().lowercase(Locale.ROOT)
        PACKAGE_APP_MAP[pkg]?.let { return it }

        val combined = "$title $text".lowercase(Locale.ROOT)
        return when {
            combined.contains("kotak") -> "Kotak Bank"
            combined.contains("google pay for business") || combined.contains("gpay business") -> "GPay Business"
            combined.contains("google pay") || combined.contains("gpay") -> "GPay"
            combined.contains("phonepe business") -> "PhonePe Business"
            combined.contains("phonepe") -> "PhonePe"
            combined.contains("paytm for business") || combined.contains("paytm business") -> "Paytm Business"
            combined.contains("paytm") -> "Paytm"
            combined.contains("bharatpe") -> "BharatPe"
            combined.contains("bhim") -> "BHIM"
            combined.contains("credited") -> "Bank Credit"
            else -> "UPI"
        }
    }

    fun parse(packageName: String, title: String, text: String): ParsedNotification {
        val pkg = packageName.trim().lowercase(Locale.ROOT)
        val safeTitle = title.trim()
        val safeText = text.trim()
        val combined = "$safeTitle $safeText".trim()

        isSensitiveOrRejected(safeTitle, safeText)?.let { reason ->
            return ParsedNotification(true, reason)
        }

        val isBizApp = pkg in BUSINESS_PACKAGES
        if (!isBizApp) {
            if (Regex("""\bpaid\b""", RegexOption.IGNORE_CASE).containsMatchIn(combined) &&
                !Regex("""\b(paid\s+you|has\s+paid|paid\s+by|received|credited|deposited)\b""", RegexOption.IGNORE_CASE).containsMatchIn(combined)
            ) {
                return ParsedNotification(true, "Outgoing payment wording")
            }
            if (!CREDIT_PATTERN.containsMatchIn(combined)) {
                return ParsedNotification(true, "No credit indicator")
            }
        }

        val amtMatch = AMOUNT_REGEX.find(combined) ?: return ParsedNotification(true, "No rupee amount found")
        val amount = amtMatch.groupValues[1].replace(",", "").toDoubleOrNull() ?: 0.0
        if (amount <= 0.0 || amount > 10_000_000.0) {
            return ParsedNotification(true, "Amount out of valid range")
        }

        var sender = "Customer"
        val targets = listOf(safeText, safeTitle, combined).filter { it.isNotBlank() }
        outer@ for (target in targets) {
            for (pattern in SENDER_PATTERNS) {
                val m = pattern.find(target)
                if (m != null) {
                    val cleaned = m.groupValues[1]
                        .replace(Regex("""\s+"""), " ")
                        .trim('-', ':', '.', ' ')
                    if (cleaned.isNotBlank() && !Regex("""^(upi|customer|user|a/c|account|payment|money|rs|inr)$""", RegexOption.IGNORE_CASE).matches(cleaned)) {
                        sender = cleaned.take(48)
                        break@outer
                    }
                }
            }
        }

        var utr: String? = null
        val utrMatch = UTR_WITH_PREFIX.find(combined)
        if (utrMatch != null) {
            utr = utrMatch.groupValues[1]
        } else if (Regex("""\b(upi|ref|utr|a/c|acct|credited)\b""", RegexOption.IGNORE_CASE).containsMatchIn(combined)) {
            utr = UTR_12_DIGITS.find(combined)?.groupValues?.get(1)
        }

        val rounded = kotlin.math.round(amount * 100.0) / 100.0
        return ParsedNotification(
            ignored = false,
            amount = rounded,
            sender = sender,
            app = detectApp(packageName, safeTitle, safeText),
            utr = utr
        )
    }
}

package com.jarvis.assistant.tools

import java.net.URI

/**
 * Code-enforced safety and privacy guardrails for all Jarvis phone automation tools.
 */
object SafetyPolicy {
    const val MAX_STEPS_PER_TASK = 25

    private val BLOCKED_EXACT_PACKAGES = setOf(
        "com.google.android.apps.nbu.paisa.user", // Google Pay India
        "com.google.android.apps.walletnfcrel",   // Google Wallet
        "com.phonepe.app",                        // PhonePe
        "net.one97.paytm",                        // Paytm
        "in.org.npci.upiapp",                     // BHIM
        "com.paypal.android.p2pmobile",           // PayPal
        "com.venmo",                              // Venmo
        "com.squareup.cash",                      // Cash App
        "com.agilebits.onepassword",              // 1Password
        "com.onepassword.android",                // 1Password
        "com.x8bit.bitwarden",                    // Bitwarden
        "com.lastpass.lpandroid",                 // LastPass
        "com.dashlane",                           // Dashlane
        "keepass2android.keepass2android",        // KeePass2Android
        "com.google.android.apps.authenticator2", // Google Authenticator
        "com.authy.authy",                        // Authy
        "com.azure.authenticator",                // Microsoft Authenticator
        "com.duosecurity.duomobile",              // Duo Mobile
        "com.sbi.lotusintouch",                   // SBI YONO
        "com.snapwork.hdfc",                      // HDFC Bank
        "com.csam.icici.bank.imobile",            // ICICI iMobile
        "com.axis.mobile",                        // Axis Mobile
        "com.msf.kbank.mobile",                   // Kotak Mobile Banking
        "com.bankofbaroda.mconnect"               // Bank of Baroda
    )

    private val BLOCKED_PACKAGE_KEYWORDS = listOf(
        "bank", "banking", "netbank", "upi", "paytm", "phonepe", "gpay", "paisa",
        "wallet", "creditcard", "debitcard", "finance", "broker", "trading",
        "authenticator", "authy", "totp", "2fa", "passman", "password",
        "bitwarden", "1password", "onepassword", "lastpass", "dashlane", "keepass",
        "keystore", "credential", "keychain", "crypto"
    )

    private val SENSITIVE_APP_NAME_KEYWORDS = listOf(
        "bank", "gpay", "google pay", "phonepe", "paytm", "bhim", "upi", "paypal",
        "venmo", "wallet", "authenticator", "authy", "bitwarden", "1password",
        "lastpass", "dashlane", "keepass", "password", "yono", "hdfc", "icici", "axis", "kotak"
    )

    private val SENSITIVE_FIELD_KEYWORDS = listOf(
        "password", "passcode", "pin", "cvv", "cvc", "card number", "credit card",
        "debit card", "expiry", "otp", "one-time", "verification code", "security code",
        "aadhaar", "aadhar", "ssn", "social security", "pan number", "passport",
        "bank account", "routing number", "ifsc", "mpin", "upi pin"
    )

    private val CONFIRMATION_ACTION_KEYWORDS = listOf(
        "send", "post", "publish", "tweet", "reply", "buy", "purchase", "order",
        "pay", "checkout", "book", "reserve", "delete", "remove", "erase", "uninstall",
        "transfer", "call", "dial", "submit", "confirm payment", "place order"
    )

    private val CARD_NUMBER_REGEX = Regex("""(?:\d[ -]?){13,19}""")
    private val OTP_OR_PIN_REGEX = Regex("""^\s*\d{4,8}\s*$""")

    fun isBlockedPackage(packageName: String?, appLabel: String? = null): Boolean {
        val pkg = packageName?.trim()?.lowercase().orEmpty()
        if (pkg.isEmpty()) return false
        if (pkg in BLOCKED_EXACT_PACKAGES) return true
        if (BLOCKED_PACKAGE_KEYWORDS.any { pkg.contains(it) }) return true
        val label = appLabel?.trim()?.lowercase().orEmpty()
        if (label.isNotEmpty() && SENSITIVE_APP_NAME_KEYWORDS.any { label.contains(it) }) return true
        return false
    }

    fun isBlockedAppName(appName: String): Boolean {
        val lower = appName.trim().lowercase()
        return SENSITIVE_APP_NAME_KEYWORDS.any { lower.contains(it) }
    }

    fun isSensitiveInputField(
        label: String,
        hintText: String? = null,
        viewId: String? = null,
        isPasswordNode: Boolean = false
    ): Boolean {
        if (isPasswordNode) return true
        val combined = listOfNotNull(label, hintText, viewId).joinToString(" ").lowercase()
        return SENSITIVE_FIELD_KEYWORDS.any { combined.contains(it) }
    }

    fun looksLikeSensitiveSecretValue(text: String, fieldLabel: String): Boolean {
        if (CARD_NUMBER_REGEX.containsMatchIn(text)) return true
        val labelLower = fieldLabel.lowercase()
        if (OTP_OR_PIN_REGEX.matches(text) && (
                labelLower.contains("code") ||
                    labelLower.contains("otp") ||
                    labelLower.contains("pin") ||
                    labelLower.contains("pass") ||
                    labelLower.contains("cvv") ||
                    labelLower.contains("verify")
                )
        ) {
            return true
        }
        return false
    }

    fun requiresTapConfirmation(label: String): Boolean {
        val lower = label.trim().lowercase()
        return CONFIRMATION_ACTION_KEYWORDS.any { kw ->
            lower == kw || lower.contains(" $kw") || lower.startsWith("$kw ") || lower.endsWith(" $kw")
        }
    }

    fun isSafeWebUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    }

    fun sanitizeUntrustedText(raw: String, maxLength: Int = 140): String =
        raw.replace(Regex("[\\r\\n\\t]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(maxLength)
}

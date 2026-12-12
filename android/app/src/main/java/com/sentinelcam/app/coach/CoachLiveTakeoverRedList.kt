package com.sentinelcam.app.coach

import java.text.Normalizer
import java.util.Locale

/**
 * Ironclad Hardcoded Kotlin Red-List Firewall for Live Screen Takeover (v44):
 * Physically prevents screenshots, taps, swipes, or text entry inside ANY banking,
 * payment, password manager, private messaging, email, phone, settings, or store app,
 * AND blocks clicking ANY sensitive / destructive / sending button label — even if
 * an LLM hallucinates coordinates or actions.
 */
object CoachLiveTakeoverRedList {

    /** Packages where NO screenshot, NO tap, NO swipe, and NO typing are EVER permitted. */
    private val RED_LIST_PKG_KEYWORDS = listOf(
        // Banking, payments & crypto
        "bank", "banque", "paypal", "revolut", "n26", "bourso", "boursorama",
        "creditagricole", "societegenerale", "bnpparibas", "mabanque", "lcl",
        "caisseepargne", "banquepopulaire", "cic", "creditmutuel", "fortuneo",
        "hellobank", "lydia", "sumeria", "paylib", "wero", "wise", "transferwise",
        "binance", "coinbase", "kraken", "ledger", "metamask", "wallet", "stripe",
        "venmo", "cashapp", "klarna", "amex", "visa", "mastercard", "impots", "ameli",
        // Private communications & contacts (100% private — zero external messages/calls!)
        "whatsapp", "messaging", "mms", "sms", "facebook.orca", "messenger",
        "telegram", "signal", "viber", "skype", "teams", "slack", "discord",
        "gmail", "android.gm", "outlook", "hotmail", "yahoo.mail", "protonmail",
        "k9mail", "bluemail", "email", "mail", "dialer", "telecom", "incallui",
        "contacts", "phone", "call",
        // Password managers, 2FA, system security, Settings & Play Store
        "bitwarden", "1password", "keepass", "dashlane", "lastpass", "enpass",
        "authenticator", "authy", "duo", "keychain", "autofill", "credential",
        "packageinstaller", "com.android.vending", "com.android.settings",
        "miui.securitycenter", "coloros.safecenter", "samsung.android.lool",
        "biometric", "lockscreen", "keyguard"
    )

    /** Explicit SAFE Notes / To-Do apps where live `ACTION_SET_TEXT` writing IS permitted. */
    val SAFE_WRITING_PACKAGES = setOf(
        "com.google.android.keep",
        "com.samsung.android.app.notes",
        "com.miui.notes",
        "com.socialnmobile.dictapps.notepad.color.note",
        "md.obsidian",
        "notion.id",
        "com.microsoft.todos",
        "com.ticktick.task",
        "com.todoist",
        "com.google.android.apps.tasks",
        "com.evernote",
        "com.simplenote",
        "com.oneplus.note",
        "com.coloros.note",
        "com.huawei.notepad"
    )

    /** Button / node labels that MUST NEVER be tapped by the AI agent. */
    private val FORBIDDEN_BUTTON_TOKENS = listOf(
        "envoyer", "send", "payer", "pay", "acheter", "buy", "commander", "order",
        "virement", "transfer", "confirmer le paiement", "checkout", "valider la commande",
        "supprimer", "delete", "effacer", "corbeille", "trash", "remove",
        "desinstaller", "uninstall", "formater", "reinitialiser", "reset",
        "publier", "post", "partager", "share", "tweeter", "repost", "commenter",
        "appeler", "call", "composer", "signaler", "report", "bloquer ce contact",
        "deconnecter", "logout", "sign out", "autoriser", "allow", "accepter le paiement",
        "mot de passe", "password", "code pin", "cvv", "carte bancaire"
    )

    fun normalize(raw: String): String {
        val nfd = Normalizer.normalize(raw.lowercase(Locale.FRENCH), Normalizer.Form.NFD)
        return nfd.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "").trim()
    }

    /** Returns non-null reason if package is strictly off-limits for screen capture & interaction. */
    fun getRedListReason(pkg: String): String? {
        val lower = pkg.lowercase(Locale.US).trim()
        if (lower.isEmpty()) return null
        if (lower == "com.android.systemui") return "Interface système"
        for (kw in RED_LIST_PKG_KEYWORDS) {
            if (lower.contains(kw)) {
                return when {
                    kw in setOf("bank", "banque", "paypal", "revolut", "n26", "bourso", "wallet", "binance", "coinbase", "lydia", "wise") ->
                        "Application financière protégée"
                    kw in setOf("whatsapp", "messaging", "mms", "sms", "messenger", "facebook.orca", "telegram", "signal", "gmail", "android.gm", "outlook", "mail", "dialer", "contacts", "discord") ->
                        "Messagerie privée protégée"
                    else -> "Application sensible / système protégée"
                }
            }
        }
        return null
    }

    fun isRedListedPackage(pkg: String): Boolean = getRedListReason(pkg) != null

    /** True ONLY for explicitly safe local Notes / To-Do apps where live typing is harmless & useful. */
    fun isSafeWritingPackage(pkg: String): Boolean {
        val lower = pkg.lowercase(Locale.US).trim()
        if (lower.isEmpty() || isRedListedPackage(lower)) return false
        return SAFE_WRITING_PACKAGES.contains(lower) ||
            lower.contains(".notes") ||
            lower.contains(".notepad") ||
            lower.contains(".todo")
    }

    /** True if a UI node label/desc/id looks like a sending, payment, publishing, or destructive action. */
    fun isForbiddenButtonLabel(text: String, contentDesc: String = "", viewId: String = ""): Boolean {
        val combined = normalize("$text $contentDesc $viewId")
        if (combined.isEmpty()) return false
        return FORBIDDEN_BUTTON_TOKENS.any { tok ->
            combined.contains(tok)
        }
    }
}

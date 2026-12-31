package com.plainbrowser.core.browsercore

import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

// Messages' safety values (docs/messages-moderation.md, docs/decisions.md "Messages: safety"). None is a setting.

// Who can reach you

/**
 * There is no "who can add me" setting. Anyone with your handle or link can send one request (one text message until you accept), and a
 * group add by someone you have not accepted is a request too. A request gets one quiet notification at most, and Block stops a person for
 * good: strangers stay quiet without a choice to make (owner, 2026-12-07; lead, 2026-12-05).
 */
val FixedChoices.messagesRequestsFromAnyone get() = true

// Reports (moderation §5.1)

/** At most 10 messages chosen per report: enough to show a pattern, small enough to review. */
val FixedChoices.messagesReportChosenMax get() = 10
/** At most 5 people named per report: the server refuses more. */
val FixedChoices.messagesReportAccountsMax get() = 5
/** Context: up to 20 messages around each chosen one, 10 before and 10 after, so the owner reads it as it was said (plan §10). */
val FixedChoices.messagesReportContextEachSide get() = 10
/** At most 40 context messages per report (50 items in all with the chosen ones). */
val FixedChoices.messagesReportContextMax get() = 40
/** The note: 280 Unicode scalars and 1,120 UTF-8 bytes, the server's limits. */
val FixedChoices.messagesReportNoteScalars get() = 280
val FixedChoices.messagesReportNoteBytes get() = 1120
/** "Report sent. Thank you." stays this long before the sheet closes: long enough to read, short enough not to wait on. */
val FixedChoices.messagesReportDoneHold get() = 900.milliseconds

/**
 * Where the ban notice sends people with a question or an appeal (moderation §7.4, §11): the support page on the web host of the
 * build's own server, so a dev build never sends a dev account to production.
 */
fun FixedChoices.messagesSupportURL(webHost: String): String = "https://$webHost/support"

/**
 * The privacy policy and the terms of use, served by the web host of the build's own server: linked from Settings > About and
 * under the sign-in buttons, where creating an account agrees to the terms. In Spanish they open the Spanish translation
 * (`?lang=es`; the English governs, owner 2026-12-10); a server without it ignores the query.
 */
fun FixedChoices.privacyPolicyURL(webHost: String, language: String? = appLanguage): String =
    legalURL("https://$webHost/privacy", language)

fun FixedChoices.termsURL(webHost: String, language: String? = appLanguage): String =
    legalURL("https://$webHost/terms", language)

/**
 * The page about managing a site's comments, which Send to Someone's text ends with: in Spanish from a Spanish app, whose words
 * around it are Spanish too.
 */
fun FixedChoices.sitePageURL(language: String? = appLanguage): String =
    legalURL("https://plainbrowser.com/site", language)

/**
 * The language the app runs in: "en" or "es", the two Plain has. Android puts the user's language that the app has first in its
 * locale, and gives an app without any of them the user's own first one: then the words are English.
 */
val FixedChoices.appLanguage: String
    get() {
        return if (Locale.getDefault().language == "es") "es" else "en"
    }

/** The languages the legal pages and the site page have a translation in. */
internal val FixedChoices.legalTranslations get() = legalTranslationsValue
private val legalTranslationsValue = setOf("es")

internal fun FixedChoices.legalURL(address: String, language: String?): String {
    val code = language?.take(2)
    return if (code in legalTranslations) "$address?lang=$code" else address
}

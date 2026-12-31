package com.plainbrowser.core.browsercore

import java.io.File
import java.util.Locale

private val iPhoneTexts: Map<String, Map<*, *>> by lazy {
    val file = JsonText(File("../../contract/generated/strings.json").readText()).read() as Map<*, *>
    (file["strings"] as Map<*, *>).values.map { it as Map<*, *> }.associateBy { it["key"] as String }
}

/**
 * What a person reads: the text of the iPhone app by its key, with the arguments set in. Fails for a text that is not there, and for arguments
 * that it does not take.
 */
private fun said(text: Localized, language: String): String = text.read { key, arguments ->
    val about = checkNotNull(iPhoneTexts[key]) { "$key is no text of the iPhone app" }
    check(about["arguments"] == arguments.map { if (it is Int) "count" else "text" }) { "$key takes ${about["arguments"]}" }

    fun form(forms: Map<*, *>, count: Int) = (forms[if (count == 1) "one" else "other"] as String)
    fun grouped(count: Int) = String.format(if (language == "es") Locale.forLanguageTag("es-US") else Locale.US, "%,d", count)

    val held = about[language] ?: about["en"]
    val parts = (held as? Map<*, *>)?.get("parts") as Map<*, *>?
    var out = when {
        held is String -> held
        parts != null -> (held as Map<*, *>)["sentence"] as String
        else -> form(held as Map<*, *>, arguments.first { it is Int } as Int)
    }
    parts?.forEach { (name, part) ->
        val count = arguments[need((((part as Map<*, *>)["argument"]) as JsonNumber).whole).toInt() - 1] as Int
        out = out.replace("%#@$name@", form(part, count).replace("%arg", grouped(count)))
    }
    Regex("%(?:(\\d)\\$)?(?:@|lld)").let { mark ->
        var next = 0
        mark.replace(out) { found ->
            val at = found.groupValues[1].toIntOrNull()?.minus(1) ?: next++
            arguments[at].let { if (it is Int) grouped(it) else it as String }
        }
    }
}

fun english(text: Localized?): String? = text?.let { said(it, "en") }

fun spanish(text: Localized?): String? = text?.let { said(it, "es") }

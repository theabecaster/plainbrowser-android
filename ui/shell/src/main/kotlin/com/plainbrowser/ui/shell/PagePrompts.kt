package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.KeyEvent
import android.view.View
import android.view.ViewStructure
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HostDisplay
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.platform.strings.R.string
import com.plainbrowser.ui.designsystem.CardDialog
import com.plainbrowser.ui.designsystem.CardDialog.Asks
import com.plainbrowser.ui.designsystem.isPrivateLook
import kotlin.reflect.KMutableProperty0

/**
 * What the pages of a window ask the person, each on a card over its page. Main thread. Each function returns what takes its question away.
 *
 * @param screen the window's own now: it has the look of its mode
 */
class PagePrompts(private val screen: () -> BrowserScreen, /** The window is not about to end. */ val canAsk: () -> Boolean) {
    private val line = PromptLine()

    /**
     * "Allow example.com to use your camera?"
     *
     * @param answer gets null when the person said neither, and when the question could not be shown
     */
    fun allows(site: String, permissions: List<SitePermission>, answer: (Boolean?) -> Unit) = ask<Boolean?>(null, answer) { say ->
        Asks(getString(permissionQuestion(permissions), HostDisplay.address(site)), null, getText(string.s_allow_e213c161), getText(string.s_dont_allow_a033f9a3), onNo = { say(false) }) { say(true) }
    }

    /** `alert()`. @param site null: nobody can tell, and the address above the page has to do */
    fun says(site: String?, text: String, answer: () -> Unit) = ask(Unit, { answer() }) {
        Asks(site?.let(::whole), text, getText(string.s_ok_565339bc), isTitleAnAddress = true) {}
    }

    /** `confirm()` */
    fun confirms(site: String?, text: String, answer: (Boolean) -> Unit) = ask(false, answer) { say ->
        Asks(site?.let(::whole), text, getText(string.s_ok_565339bc), getText(string.s_cancel_19766ed6), isTitleAnAddress = true) { say(true) }
    }

    /** `prompt()`. @param answer gets null for Cancel */
    fun wantsText(site: String?, text: String, given: String, typed: Typed, answer: (String?) -> Unit) = ask<String?>(null, answer, typed = typed) { say ->
        val field = Field(this, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        field.setText(given)
        field.setSelection(field.length())
        Asks(site?.let(::whole), text, getText(string.s_ok_565339bc), getText(string.s_cancel_19766ed6), isTitleAnAddress = true, isYesMain = false, fields = listOf(field)) { say(field.text.toString()) }
    }

    /**
     * A server wants a name and a password.
     *
     * @param isInClear anybody on the way could read the password
     * @param answer gets null twice for Cancel
     */
    fun signIn(host: String, isInClear: Boolean, hasFailed: Boolean, typed: Typed, answer: (user: String?, password: String?) -> Unit) =
        ask<Pair<String, String>?>(null, { answer(it?.first, it?.second) }, typed = typed) { say ->
            val asks = getString(if (isInClear) string.s_asks_you_to_sign_in_and_your_password_wo_98359495 else string.s_asks_you_to_sign_in_5668622e, host)
            val site = (if (isInClear) "http://" else "https://") + host
            val user = Field(this, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, string.s_user_name_a969d04e, View.AUTOFILL_HINT_USERNAME, site)
            val password = Field(this, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, string.s_password_e7cf3ef4, View.AUTOFILL_HINT_PASSWORD, site)
            Asks(
                getText(string.s_sign_in_bcc0bcc9), if (hasFailed) getString(string.s_that_user_name_or_password_didnt_work_45e25d4c) + "\n" + asks else asks,
                getText(string.s_sign_in_bcc0bcc9), getText(string.s_cancel_19766ed6), isOneWhole = true, fields = listOf(user, password),
            ) { say(user.text.toString() to password.text.toString()) }
        }

    /** "Open this link in another app?" It names no app: any may take a scheme. @param nobody the question could not be shown */
    fun leavesPlain(nobody: () -> Unit, answer: (Boolean) -> Unit) = ask(false, answer, nobody) { say ->
        Asks(getText(string.s_open_this_link_in_another_app_e5f7e29c), null, getText(string.s_open_ed077f3d), getText(string.s_cancel_19766ed6)) { say(true) }
    }

    /** The site stands above the page's words, whole, and stays there while they scroll: nobody takes them for Plain's. */
    private fun whole(site: String) = HostDisplay.address(site).take(FixedChoices.dialogTextLimit)

    /**
     * @param unsaid the answer when the person leaves the question by Back
     * @param nobody in its place where the question could not be shown
     * @param typed what stood in the fields when the question was last taken off a screen
     * @param make what the card asks
     */
    private fun <A> ask(unsaid: A, answer: (A) -> Unit, nobody: () -> Unit = { answer(unsaid) }, typed: Typed? = null, make: Context.(say: (A) -> Unit) -> Asks) = line.ask turn@{ over ->
        var said = unsaid
        var isAnswered = false
        // Once, and as the person says it: a window that ends while the card goes takes no answer with it.
        fun tell() {
            if (isAnswered) return
            isAnswered = true
            answer(said)
        }
        fun goesOn(): () -> Unit {
            nobody()
            over()
            return {}
        }
        if (!canAsk()) return@turn goesOn()
        val screen = screen()
        val context = screen.context
        val asks = context.make { said = it }
        val fields = asks.fields
        val dialog = CardDialog(context, screen, asks)
        dialog.answered = ::tell
        dialog.clearPart = screen.clearPart
        val follows = { dialog.clearPart = screen.clearPart }
        screen.clearPartChanged = follows
        screen.veil(BrowserScreen.Veil.Question, isUp = true)
        fun letsGo() {
            if (screen.clearPartChanged === follows) screen.clearPartChanged = null
            screen.veil(BrowserScreen.Veil.Question, isUp = false)
        }
        dialog.setOnDismissListener {
            letsGo()
            tell()
            over()
        }
        if (context.isPrivateLook) dialog.window?.decorView?.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        typed?.texts?.takeIf { it.size == fields.size }?.forEachIndexed { at, text -> fields[at].run { setText(text); setSelection(length()) } }
        fields.forEachIndexed { at, field -> field.imeOptions = field.imeOptions or if (at == fields.lastIndex) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT }
        screen.isAsked()
        if (!dialog.comes()) {
            letsGo()
            typed?.texts = null
            return@turn goesOn()
        }
        fields.firstOrNull()?.requestFocus()
        fields.lastOrNull()?.setOnEditorActionListener { _, _, event ->
            // A key of a keyboard comes twice, down and up.
            if (event == null || event.action == KeyEvent.ACTION_DOWN) dialog.answerYes()
            true
        }
        return@turn {
            if (dialog.isShowing && !isAnswered) typed?.texts = fields.map { "${it.text}" }
            dialog.dismiss()
        }
    }

    /**
     * @param fills what AutoFill may put in, for the server of [site]. Null: nothing
     * @param site AutoFill would else take the password for one of Plain's own
     */
    @SuppressLint("ViewConstructor", "AppCompatCustomView")
    private class Field(context: Context, type: Int, words: Int? = null, fills: String? = null, private val site: String? = null) : EditText(context) {
        private val filled = fills?.takeUnless { context.isPrivateLook }

        init {
            inputType = type
            isSingleLine = true
            // `isSingleLine` shows what was typed.
            if (type and InputType.TYPE_MASK_VARIATION == InputType.TYPE_TEXT_VARIATION_PASSWORD) transformationMethod = PasswordTransformationMethod.getInstance()
            if (context.isPrivateLook) imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            if (words != null) setHint(words)
            if (filled != null) setAutofillHints(filled) else importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
        }

        // Android asks about a field that is only marked as not important.
        override fun getAutofillType() = if (filled != null) super.getAutofillType() else AUTOFILL_TYPE_NONE

        override fun onProvideAutofillStructure(structure: ViewStructure, flags: Int) {
            super.onProvideAutofillStructure(structure, flags)
            if (filled != null) site?.let(structure::setWebDomain)
        }
    }
}

/** What a person typed into a question that left the screen without an answer, for the next time that it is shown. Whoever asks keeps it. */
class Typed(kept: KMutableProperty0<List<String>?>) { var texts by kept }

/** One whole sentence for each thing that a page asks for, so that a language words each its own way. */
internal fun permissionQuestion(permissions: List<SitePermission>): Int {
    val isBoth = SitePermission.Camera in permissions && SitePermission.Microphone in permissions
    return when (permissions.first()) {
        SitePermission.Camera -> if (isBoth) string.s_allow_to_use_your_camera_and_microphone_0af201c7 else string.s_allow_to_use_your_camera_0485ce31
        SitePermission.Microphone -> if (isBoth) string.s_allow_to_use_your_microphone_and_camera_bfefb09c else string.s_allow_to_use_your_microphone_31d7b21c
        SitePermission.Location -> string.s_allow_to_use_your_location_4da61eec
        SitePermission.Motion -> string.s_allow_to_use_your_motion_sensors_3987c1ea
    }
}

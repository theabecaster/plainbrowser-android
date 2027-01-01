package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.ViewStructure
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HostDisplay
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.pageTextLimit
import com.plainbrowser.platform.strings.R.string
import com.plainbrowser.ui.designsystem.isPrivateLook
import kotlin.reflect.KMutableProperty0

/**
 * What the pages of a window ask the person, as dialogs. Main thread. Each function returns what takes its question away.
 *
 * @param context has the look of the window's mode, now
 */
class PagePrompts(private val context: () -> Context, /** The window is not about to end. */ val canAsk: () -> Boolean) {
    private val line = PromptLine()

    /**
     * "Allow example.com to use your camera?"
     *
     * @param nobody the question could not be shown
     * @param answer gets null when the person said neither
     */
    // The words are no title: Android cuts a long one, and with it the site that asks.
    fun allows(site: String, permissions: List<SitePermission>, nobody: () -> Unit, answer: (Boolean?) -> Unit) = ask<Boolean?>(null, answer, nobody) { say ->
        setMessage(context.getString(permissionQuestion(permissions), HostDisplay.address(site)))
        setNegativeButton(string.s_dont_allow_a033f9a3) { _, _ -> say(false) }
        setPositiveButton(string.s_allow_e213c161) { _, _ -> say(true) }
        emptyList()
    }

    /** `alert()`. @param site null: nobody can tell, and the address above the page has to do */
    fun says(site: String?, text: String, answer: () -> Unit) = ask(Unit, { answer() }) {
        speaks(site, text)
        setPositiveButton(string.s_ok_565339bc, null)
        emptyList()
    }

    /** `confirm()` */
    fun confirms(site: String?, text: String, answer: (Boolean) -> Unit) = ask(false, answer) { say ->
        speaks(site, text)
        setNegativeButton(string.s_cancel_19766ed6, null)
        setPositiveButton(string.s_ok_565339bc) { _, _ -> say(true) }
        emptyList()
    }

    /** `prompt()`. @param answer gets null for Cancel */
    fun wantsText(site: String?, text: String, given: String, typed: Typed, answer: (String?) -> Unit) = ask<String?>(null, answer, typed = typed) { say ->
        speaks(site, text)
        val field = Field(context, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        field.setText(given)
        field.setSelection(field.length())
        setNegativeButton(string.s_cancel_19766ed6, null)
        setPositiveButton(string.s_ok_565339bc) { _, _ -> say(field.text.toString()) }
        listOf(field)
    }

    /**
     * A server wants a name and a password.
     *
     * @param isInClear anybody on the way could read the password
     * @param answer gets null twice for Cancel
     */
    fun signIn(host: String, isInClear: Boolean, hasFailed: Boolean, typed: Typed, answer: (user: String?, password: String?) -> Unit) =
        ask<Pair<String, String>?>(null, { answer(it?.first, it?.second) }, typed = typed) { say ->
            val asks = context.getString(if (isInClear) string.s_asks_you_to_sign_in_and_your_password_wo_98359495 else string.s_asks_you_to_sign_in_5668622e, host)
            setTitle(string.s_sign_in_bcc0bcc9)
            setMessage(if (hasFailed) context.getString(string.s_that_user_name_or_password_didnt_work_45e25d4c) + "\n" + asks else asks)
            val site = (if (isInClear) "http://" else "https://") + host
            val user = Field(context, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, string.s_user_name_a969d04e, View.AUTOFILL_HINT_USERNAME, site)
            val password = Field(context, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, string.s_password_e7cf3ef4, View.AUTOFILL_HINT_PASSWORD, site)
            setNegativeButton(string.s_cancel_19766ed6, null)
            setPositiveButton(string.s_sign_in_bcc0bcc9) { _, _ -> say(user.text.toString() to password.text.toString()) }
            listOf(user, password)
        }

    /** "Open this link in another app?" It names no app: any may take a scheme. @param nobody the question could not be shown */
    fun leavesPlain(nobody: () -> Unit, answer: (Boolean) -> Unit) = ask(false, answer, nobody) { say ->
        setMessage(string.s_open_this_link_in_another_app_e5f7e29c)
        setNegativeButton(string.s_cancel_19766ed6, null)
        setPositiveButton(string.s_open_ed077f3d) { _, _ -> say(true) }
        emptyList()
    }

    /** The site stands above the page's words, whole, and stays there while they scroll. */
    private fun AlertDialog.Builder.speaks(site: String?, text: String) {
        setMessage(text)
        if (site == null) return
        val name = TextView(context)
        name.setTextAppearance(android.R.style.TextAppearance_Material_DialogWindowTitle)
        name.text = HostDisplay.address(site).take(FixedChoices.pageTextLimit)
        name.textDirection = View.TEXT_DIRECTION_LTR
        name.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        name.isAccessibilityHeading = true
        val side = context.dialogPadding()
        name.setPaddingRelative(side, side * 3 / 4, side, 0)
        setCustomTitle(name)
    }

    /**
     * @param unsaid the answer when the person leaves the question by Back
     * @param nobody in its place where the question could not be shown
     * @param typed what stood in the fields when the question was last taken off a screen
     * @param make fills the dialog in and returns its fields, in their order
     */
    private fun <A> ask(unsaid: A, answer: (A) -> Unit, nobody: () -> Unit = { answer(unsaid) }, typed: Typed? = null, make: AlertDialog.Builder.(say: (A) -> Unit) -> List<EditText>) = line.ask turn@{ over ->
        var said = unsaid
        fun goesOn(): () -> Unit {
            nobody()
            over()
            return {}
        }
        if (!canAsk()) return@turn goesOn()
        val builder = AlertDialog.Builder(context())
        val fields = builder.make { said = it }
        if (fields.isNotEmpty()) builder.setView(column(builder.context, fields))
        val dialog = builder.setOnDismissListener {
            answer(said)
            over()
        }.create()
        dialog.setCanceledOnTouchOutside(false)
        if (fields.isNotEmpty()) dialog.window?.setSoftInputMode(SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        if (builder.context.isPrivateLook) dialog.window?.decorView?.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        typed?.texts?.takeIf { it.size == fields.size }?.forEachIndexed { at, text -> fields[at].run { setText(text); setSelection(length()) } }
        // Android has taken the window away, and told nobody yet.
        try { dialog.show() } catch (_: WindowManager.BadTokenException) { return@turn goesOn() }
        fields.firstOrNull()?.requestFocus()
        fields.lastOrNull()?.setOnEditorActionListener { _, _, event ->
            // A key of a keyboard comes twice, down and up.
            if (event == null || event.action == KeyEvent.ACTION_DOWN) dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            true
        }
        return@turn {
            if (dialog.isShowing) typed?.texts = fields.map { "${it.text}" }
            dialog.dismiss()
        }
    }

    private fun column(context: Context, fields: List<EditText>) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val side = context.dialogPadding()
        // The line of a field stands a little inside of it.
        setPaddingRelative(side * 5 / 6, side / 3, side * 5 / 6, 0)
        fields.forEachIndexed { at, field ->
            field.imeOptions = field.imeOptions or if (at == fields.lastIndex) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT
            addView(field)
        }
    }

    private fun Context.dialogPadding(): Int {
        val value = TypedValue()
        val _ = theme.resolveAttribute(android.R.attr.dialogPreferredPadding, value, true)
        return TypedValue.complexToDimensionPixelSize(value.data, resources.displayMetrics)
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
            imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or (if (context.isPrivateLook) EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0)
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

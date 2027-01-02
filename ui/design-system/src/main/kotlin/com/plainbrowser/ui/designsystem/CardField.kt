package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.KeyEvent
import android.view.View
import android.view.ViewStructure
import android.view.inputmethod.EditorInfo
import android.widget.EditText

/**
 * A line to type in on a [CardDialog]. In private browsing the keyboard does not learn from it, and AutoFill does not see it.
 *
 * @param words its hint, which is its name too
 * @param fills what AutoFill may put in, for the server of [site]. Null: nothing
 * @param site AutoFill would else take the password for one of Plain's own
 */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
class CardField(context: Context, type: Int, words: CharSequence? = null, fills: String? = null, private val site: String? = null) : EditText(context) {
    private val filled = fills?.takeUnless { context.isPrivateLook }

    init {
        inputType = type
        isSingleLine = true
        // `isSingleLine` shows what was typed.
        if (type and InputType.TYPE_MASK_VARIATION == InputType.TYPE_TEXT_VARIATION_PASSWORD) transformationMethod = PasswordTransformationMethod.getInstance()
        if (context.isPrivateLook) imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        if (words != null) hint = words
        if (filled != null) setAutofillHints(filled) else importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
    }

    // Android asks about a field that is only marked as not important.
    override fun getAutofillType() = if (filled != null) super.getAutofillType() else AUTOFILL_TYPE_NONE

    override fun onProvideAutofillStructure(structure: ViewStructure, flags: Int) {
        super.onProvideAutofillStructure(structure, flags)
        if (filled != null) site?.let(structure::setWebDomain)
    }
}

/** It comes with the keyboard up for its [fields]: Next leads from one to the other, and Done is the main answer. @return as [CardDialog.comes] */
fun CardDialog.comesWith(fields: List<EditText>): Boolean {
    if (context.isPrivateLook) window?.decorView?.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
    fields.forEachIndexed { at, field -> field.imeOptions = field.imeOptions or if (at == fields.lastIndex) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT }
    fields.lastOrNull()?.setOnEditorActionListener { _, _, event ->
        // A key of a keyboard comes twice, down and up.
        if (event == null || event.action == KeyEvent.ACTION_DOWN) answerYes()
        true
    }
    if (!comes()) return false
    fields.firstOrNull()?.requestFocus()
    return true
}

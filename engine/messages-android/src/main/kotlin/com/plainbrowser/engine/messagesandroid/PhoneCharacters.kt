package com.plainbrowser.engine.messagesandroid

import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import android.icu.text.BreakIterator
import com.plainbrowser.core.messagescore.EmojiProperties
import com.plainbrowser.core.messagescore.GraphemeSegmenter
import java.util.Locale

/** What this phone's own tables say about characters. Always `android.icu`: the breaks of `java.text` cut a family into its people. */
object PhoneCharacters : EmojiProperties, GraphemeSegmenter {
    override fun isEmoji(scalar: Int) = UCharacter.hasBinaryProperty(scalar, UProperty.EMOJI)
    override fun isModifierBase(scalar: Int) = UCharacter.hasBinaryProperty(scalar, UProperty.EMOJI_MODIFIER_BASE)
    override fun isAssigned(scalar: Int) = UCharacter.isDefined(scalar)

    /** An iterator holds a text and is not for two threads, so each call has its own. */
    override fun end(text: String, start: Int): Int {
        if (start >= text.length) return text.length
        return BreakIterator.getCharacterInstance(Locale.ROOT).run {
            setText(text)
            following(start)
        }
    }
}

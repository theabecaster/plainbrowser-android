package com.plainbrowser.ui.designsystem.compose

import android.os.Parcelable
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.snapshots.SnapshotMutableState
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.WindowValues
import java.io.Serializable

/**
 * What `rememberSaveable` holds in one [PlainComposeHost], its dialogs and popups included, for as long as that is in its window. It begins with what the
 * host of this name before it left in [values], and leaves its own there: nowhere else, so none of it gets into what Android keeps.
 *
 * When an Activity ends, Compose lets go of everything before the views leave the window, a dialog's content first. So the first value that goes then has
 * all of them written, as they are at that moment: also what came or changed after the Activity stopped.
 *
 * Compose names a value by the place in the source that remembers it, and by nothing else. So the content of one [name] has to be composed from one place:
 * a sheet that two places show would come back without its texts.
 *
 * @param of the profile whose things it lists, null for none: only a host of the same one begins with them
 * @param isEnding whether the Activity is on its way out
 */
internal class HostState(private val values: WindowValues?, private val name: String, private val of: ProfileID? = null, private val isEnding: () -> Boolean) : SaveableStateRegistry {
    private val all = SaveableStateRegistry(values?.composed(name, of), ::mayBeKept)
    private var isKept = false

    /** The host leaves its window. */
    fun keep() {
        if (isKept) return
        values?.keep(name, all.performSave().toMap(), of)
    }

    override fun registerProvider(key: String, valueProvider: () -> Any?): SaveableStateRegistry.Entry {
        val entry = all.registerProvider(key, valueProvider)
        return object : SaveableStateRegistry.Entry {
            override fun unregister() {
                if (isEnding()) {
                    keep()
                    isKept = true
                }
                entry.unregister()
            }
        }
    }

    override fun consumeRestored(key: String): Any? = all.consumeRestored(key)
    override fun canBeSaved(value: Any): Boolean = all.canBeSaved(value)
    override fun performSave(): Map<String, List<Any?>> = all.performSave()
}

/**
 * Compose's own rule for a bundle, though this never gets into one: what it lets through holds no view and no Activity, so nothing here keeps a window that is
 * gone.
 */
private fun mayBeKept(value: Any): Boolean = when (value) {
    is SnapshotMutableState<*> -> value.value?.let(::mayBeKept) ?: true
    is Function<*> -> false
    else -> value is Parcelable || value is Serializable
}

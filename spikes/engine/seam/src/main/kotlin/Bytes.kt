package com.plainbrowser.spike.engine

import android.util.Base64
import org.json.JSONObject

/** Ways to break the engine's bytes (probe 9, B4), which are byte arrays in our own JSON. */
object Bytes {
    fun spoiled(text: String, how: String): String {
        val all = JSONObject(text)
        val names = all.keys().asSequence().toList()
        // Our own wrapping stays whole: what is asked is whether the engine sees it.
        return JSONObject(names.associateWith { name ->
            val bytes = Base64.decode(all.getString(name), Base64.DEFAULT)
            Base64.encodeToString(if (how == "half") bytes.copyOf(bytes.size / 2) else bytes.also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }, Base64.NO_WRAP)
        }).toString()
    }
}

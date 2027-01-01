package com.plainbrowser.core.browsercore

/** What a page's file input asks for, as the engine tells it. */
data class FileAsk(
    val wants: Wants,
    /** `accept` of the input: kinds (`image/png`, or all pictures) and endings (`.pdf`). */
    val accept: List<String> = emptyList(),
    /** The page wants it taken now. */
    val isCapture: Boolean = false,
    /** A name for a file that the page saves. */
    val name: String? = null,
) {
    enum class Wants { One, Many, Folder, Save }

    /** The rest is the page's own text. */
    override fun toString() = "FileAsk($wants)"
}

/** What opens for a [FileAsk]. */
sealed interface FileChooser {
    enum class Media { Pictures, Videos, Both }

    data class Photos(val media: Media, val isMany: Boolean) : FileChooser
    /** @param otherwise what opens when Plain may not use the camera or the phone has none */
    data class Camera(val isVideo: Boolean, val otherwise: Photos) : FileChooser
    data class Documents(val types: List<String>, val isMany: Boolean) : FileChooser {
        override fun toString() = "Documents(${types.size}, isMany=$isMany)"
    }
    data object Folder : FileChooser
    data class Save(val type: String, val name: String?) : FileChooser {
        override fun toString() = "Save"
    }
}

/** The file inputs of pages (docs/plan/02, WE-025). On the iPhone the system does all of this. */
object FileInputRules {
    /** @param typeOf the kind of an ending without its dot, in small letters. Null for one that the phone does not know */
    fun chooser(ask: FileAsk, typeOf: (String) -> String?): FileChooser {
        val types = types(ask.accept, typeOf)
        return when (ask.wants) {
            FileAsk.Wants.Folder -> FileChooser.Folder
            FileAsk.Wants.Save -> FileChooser.Save(types.singleOrNull()?.takeIf { '*' !in it } ?: UNKNOWN, ask.name)
            else -> {
                val media = media(types) ?: return FileChooser.Documents(types, ask.wants == FileAsk.Wants.Many)
                val photos = FileChooser.Photos(media, ask.wants == FileAsk.Wants.Many)
                if (ask.isCapture) FileChooser.Camera(media == FileChooser.Media.Videos, photos) else photos
            }
        }
    }

    /** Everything, once one of them says nothing to the phone, or they are too many to carry: the person must be able to reach the file. */
    private fun types(accept: List<String>, typeOf: (String) -> String?): List<String> {
        if (accept.sumOf { it.length } > FixedChoices.dialogTextLimit) return listOf(ALL)
        val asked = accept.flatMap { it.split(',') }.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val known = asked.map { word ->
            when {
                word.startsWith('.') -> typeOf(word.drop(1))
                KIND.matches(word) -> word
                else -> null
            } ?: return listOf(ALL)
        }
        return if (known.isEmpty() || ALL in known) listOf(ALL) else known.distinct()
    }

    private fun media(types: List<String>): FileChooser.Media? {
        val pictures = types.count { it.startsWith("image/") }
        val videos = types.count { it.startsWith("video/") }
        return when {
            pictures + videos < types.size -> null
            videos == 0 -> FileChooser.Media.Pictures
            pictures == 0 -> FileChooser.Media.Videos
            else -> FileChooser.Media.Both
        }
    }

    /**
     * Which of the addresses that a chooser gave back go to the page. Any app may stand behind a chooser, and it can name what only Plain may read: a `file:`, or
     * something of Plain's own providers. The camera's own file is the one exception.
     *
     * @param own the authorities of Plain's providers
     * @param camera the address that the camera was given
     */
    fun allowed(given: List<String>, ask: FileAsk, own: Set<String>, camera: String?): List<String> {
        val good = given.filter { it == camera || isForeignContent(it, own) }.distinct()
        // One bad address spoils the answer: nobody honest gives it.
        if (good.size != given.distinct().size) return emptyList()
        return if (ask.wants == FileAsk.Wants.Many) good else good.take(1)
    }

    private fun isForeignContent(address: String, own: Set<String>): Boolean {
        if (!address.startsWith("content://")) return false
        // Android decodes the authority and drops the user before it looks for the provider.
        val authority = percentDecoded(address.removePrefix("content://").takeWhile { it !in "/\\?#" }) ?: return false
        // No provider has such a name, and whoever drops these signs on the way would read another one.
        if (authority.any { it <= ' ' || it == '\u007f' }) return false
        val provider = authority.substringAfterLast('@')
        return provider.isNotEmpty() && own.none { it.equals(provider, ignoreCase = true) }
    }

    private val KIND = Regex("[a-z0-9!#$&^_.+-]+/([a-z0-9!#$&^_.+-]+|\\*)|\\*/\\*")
    private const val ALL = "*/*"
    private const val UNKNOWN = "application/octet-stream"
}

package com.plainbrowser.engine.web

/** What plays in a page, out of what the script `media` says in each of its documents [D]. Step 7.15 brings the players that no script sees. */
class PageMedia<D : Any> {
    private val said = HashMap<D, PageUse>()

    val use get() = PageUse(
        isPlaying = said.values.any { it.isPlaying }, isAudible = said.values.any { it.isAudible }, isInPictureInPicture = said.values.any { it.isInPictureInPicture },
    )

    fun told(document: D, isPlaying: Boolean, isAudible: Boolean, isInPictureInPicture: Boolean) {
        said[document] = PageUse(isPlaying = isPlaying, isAudible = isAudible, isInPictureInPicture = isInPictureInPicture)
    }

    fun ended(document: D) { said -= document }
}

package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PageMediaTests {
    private val media = PageMedia<String>()

    @Test fun nothingPlays() = assertEquals(PageUse(), media.use)

    @Test fun oneFrameThatSoundsIsEnough() {
        media.told("page", isPlaying = true, isAudible = false, isInPictureInPicture = false)
        assertEquals(PageUse(isPlaying = true), media.use)
        media.told("frame", isPlaying = true, isAudible = true, isInPictureInPicture = false)
        assertEquals(PageUse(isPlaying = true, isAudible = true), media.use)
        media.told("frame", isPlaying = false, isAudible = false, isInPictureInPicture = false)
        assertEquals(PageUse(isPlaying = true), media.use)
    }

    @Test fun pictureInPictureCountsWhilePaused() {
        media.told("page", isPlaying = false, isAudible = false, isInPictureInPicture = true)
        assertEquals(PageUse(isInPictureInPicture = true), media.use)
    }

    @Test fun whatAFrameSaidGoesWithIt() {
        media.told("page", isPlaying = true, isAudible = false, isInPictureInPicture = false)
        media.told("frame", isPlaying = true, isAudible = true, isInPictureInPicture = false)
        media.ended("frame")
        assertEquals(PageUse(isPlaying = true), media.use)
    }
}

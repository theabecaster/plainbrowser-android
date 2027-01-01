package com.plainbrowser.ui.shell

import com.plainbrowser.core.browsercore.SitePermission.Camera
import com.plainbrowser.core.browsercore.SitePermission.Location
import com.plainbrowser.core.browsercore.SitePermission.Microphone
import com.plainbrowser.platform.strings.R.string
import org.junit.Assert.assertEquals
import org.junit.Test

class PermissionQuestionTests {
    /** A person allows what the sentence names, so it names all of it. */
    @Test fun itNamesAllThatThePageAsksFor() {
        assertEquals(string.s_allow_to_use_your_camera_0485ce31, permissionQuestion(listOf(Camera)))
        assertEquals(string.s_allow_to_use_your_microphone_31d7b21c, permissionQuestion(listOf(Microphone)))
        assertEquals(string.s_allow_to_use_your_camera_and_microphone_0af201c7, permissionQuestion(listOf(Camera, Microphone)))
        assertEquals(string.s_allow_to_use_your_microphone_and_camera_bfefb09c, permissionQuestion(listOf(Microphone, Camera)))
        assertEquals(string.s_allow_to_use_your_location_4da61eec, permissionQuestion(listOf(Location)))
    }
}

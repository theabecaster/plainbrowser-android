package com.plainbrowser.ui.designsystem

import java.util.UUID
import org.junit.Assert.assertSame
import org.junit.Test

class AvatarTests {
    /** By hand: the sum of bytes 7, 14 and 15, over 5. */
    @Test fun `the wash comes from three bytes of the account`() {
        for ((account, wash) in listOf(
            "00000000-0000-0000-0000-000000000000" to 0, "00000000-0000-0001-0000-000000000000" to 1, "00000000-0000-0000-0000-000000000200" to 2,
            "00000000-0000-0000-0000-000000000003" to 3, "ffffffff-ffff-ff01-ffff-ffffffff0102" to 4, "00000000-0000-00ff-0000-00000000ffff" to 0,
            "00000000-0000-00fe-0000-00000000ffff" to 4,
        )) assertSame(account, Palette.avatarWashes[wash], Palette.avatarWash(UUID.fromString(account)))
    }
}

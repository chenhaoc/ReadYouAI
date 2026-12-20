package me.ash.reader.ui.page.home.reading

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoOrientationPolicyTest {

    @Test
    fun returnsExpectedOrientationForStandardAndRotatedSizes() {
        assertEquals(true, shouldUseLandscapeForVideoSize(1920, 1080))
        assertEquals(false, shouldUseLandscapeForVideoSize(1080, 1920))
        assertEquals(false, shouldUseLandscapeForVideoSize(1080, 1080))
        assertEquals(false, shouldUseLandscapeForVideoSize(1920, 1080, unappliedRotationDegrees = 90))
        assertEquals(true, shouldUseLandscapeForVideoSize(1080, 1920, unappliedRotationDegrees = 270))
        assertEquals(true, shouldUseLandscapeForVideoSize(720, 576, pixelWidthHeightRatio = 1.42f))
        assertNull(shouldUseLandscapeForVideoSize(0, 1080))
        assertNull(shouldUseLandscapeForVideoSize(1920, 0))
    }

    @Test
    fun formatSpeedLabel_formatsSingleXSuffix() {
        assertEquals("0.75x", formatSpeedLabel(0.75f))
        assertEquals("1.0x", formatSpeedLabel(1.0f))
        assertEquals("1.25x", formatSpeedLabel(1.25f))
        assertEquals("1.5x", formatSpeedLabel(1.5f))
        assertEquals("2.0x", formatSpeedLabel(2.0f))
    }
}

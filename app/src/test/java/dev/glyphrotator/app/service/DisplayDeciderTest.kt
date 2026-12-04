package dev.glyphrotator.app.service

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayDeciderTest {

    private fun decide(inputs: DisplayInputs) = DisplayDecider.decide(inputs)

    @Test
    fun `rotation on shows the carousel`() {
        assertEquals(DisplayMode.CAROUSEL, decide(DisplayInputs()))
    }

    @Test
    fun `rotation off shows nothing`() {
        assertEquals(DisplayMode.OFF, decide(DisplayInputs(rotationEnabled = false)))
    }

    @Test
    fun `another glyph app in front wins over everything`() {
        assertEquals(
            DisplayMode.OFF,
            decide(DisplayInputs(externalGlyphAppActive = true, previewActive = true))
        )
    }

    @Test
    fun `a fresh notification makes us step aside`() {
        assertEquals(DisplayMode.OFF, decide(DisplayInputs(notificationFlashActive = true)))
        assertEquals(
            DisplayMode.OFF,
            decide(DisplayInputs(notificationFlashActive = true, previewActive = true))
        )
    }

    @Test
    fun `we come back once the notification window is over`() {
        val during = DisplayInputs(notificationFlashActive = true)
        assertEquals(DisplayMode.OFF, decide(during))
        assertEquals(DisplayMode.CAROUSEL, decide(during.copy(notificationFlashActive = false)))
    }

    @Test
    fun `a preview shows even with rotation off`() {
        assertEquals(
            DisplayMode.CAROUSEL,
            decide(DisplayInputs(rotationEnabled = false, previewActive = true))
        )
    }

    @Test
    fun `the decision is stable`() {
        val inputs = DisplayInputs(rotationEnabled = true)
        val first = decide(inputs)
        repeat(50) { assertEquals(first, decide(inputs)) }
    }
}

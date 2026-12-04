package dev.glyphrotator.app.glyph

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelFontTest {

    @Test
    fun `a letter has pixels and fits the font`() {
        val a = PixelFont.glyph('A')
        assertTrue(a.isNotEmpty())
        assertTrue(a.size <= 8)
        assertTrue(a.any { it != 0 })
    }

    @Test
    fun `space is blank and three columns wide`() {
        assertArrayEquals(IntArray(3), PixelFont.glyph(' '))
    }

    @Test
    fun `characters outside ASCII are drawn as a question mark`() {
        assertArrayEquals(PixelFont.glyph('?'), PixelFont.glyph('€'))
    }

    @Test
    fun `narrow letters take less room than wide ones`() {
        assertTrue(PixelFont.glyph('i').size < PixelFont.glyph('m').size)
    }

    @Test
    fun `accents are dropped before drawing`() {
        assertArrayEquals(TextScrollRenderer.textColumns("cesky"), TextScrollRenderer.textColumns("český"))
    }

    @Test
    fun `letters are separated by one empty column`() {
        val expected = PixelFont.glyph('a').size + 1 + PixelFont.glyph('b').size
        assertEquals(expected, TextScrollRenderer.textColumns("ab").size)
    }

    @Test
    fun `empty text has no columns`() {
        assertEquals(0, TextScrollRenderer.textColumns("").size)
    }
}

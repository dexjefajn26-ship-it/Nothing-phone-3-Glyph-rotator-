package dev.glyphrotator.app.glyph

import android.graphics.Bitmap
import java.text.Normalizer

/**
 * Draws text as a scrolling animation for the Matrix: the text enters from the right edge,
 * crosses the matrix and leaves on the left, one pixel per frame.
 *
 * The animation is produced directly as frames, so there is no GIF file to write.
 */
object TextScrollRenderer {

    private const val BLACK = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()

    /**
     * The text as pixel columns (one Int per column, bit 0 is the top row of the font).
     * Accents are removed first ("č" becomes "c") because the font only has plain ASCII, and
     * anything else becomes "?".
     */
    internal fun textColumns(text: String): IntArray {
        val plain = Normalizer.normalize(text, Normalizer.Form.NFD)
            .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
            .replace('\n', ' ')
            .replace('\t', ' ')
        val columns = ArrayList<Int>()
        plain.forEachIndexed { index, char ->
            PixelFont.glyph(char).forEach { columns.add(it) }
            if (index < plain.length - 1) columns.add(0) // one empty column between letters
        }
        return columns.toIntArray()
    }

    /** The full scrolling animation. */
    fun render(text: String, matrixSize: Int, scale: Int, speedPxPerSec: Int): GifAnimation {
        val columns = textColumns(text)
        val s = scale.coerceIn(1, 3)
        val textWidth = columns.size * s
        val stepMs = (1000L / speedPxPerSec.coerceIn(5, 120)).coerceAtLeast(16L)

        val frames = ArrayList<Bitmap>()
        val durations = ArrayList<Long>()
        val pixels = IntArray(matrixSize * matrixSize)
        var left = matrixSize // x of the text's left edge: starts just outside the right edge
        while (left > -textWidth) {
            drawFrame(columns, s, matrixSize, left, pixels)
            frames.add(Bitmap.createBitmap(pixels, matrixSize, matrixSize, Bitmap.Config.ARGB_8888))
            durations.add(stepMs)
            left--
        }
        return GifAnimation(frames, durations)
    }

    /** One still frame with the start of the text, for the thumbnail in the list. */
    fun preview(text: String, matrixSize: Int, scale: Int): Bitmap {
        val columns = textColumns(text)
        val pixels = IntArray(matrixSize * matrixSize)
        drawFrame(columns, scale.coerceIn(1, 3), matrixSize, 0, pixels)
        return Bitmap.createBitmap(pixels, matrixSize, matrixSize, Bitmap.Config.ARGB_8888)
    }

    private fun drawFrame(columns: IntArray, scale: Int, size: Int, left: Int, pixels: IntArray) {
        java.util.Arrays.fill(pixels, BLACK)
        val textWidth = columns.size * scale
        val textHeight = PixelFont.HEIGHT * scale
        val top = (size - textHeight) / 2
        for (y in 0 until size) {
            val ty = y - top
            if (ty < 0 || ty >= textHeight) continue
            val bit = ty / scale
            for (x in 0 until size) {
                val tx = x - left
                if (tx < 0 || tx >= textWidth) continue
                if (((columns[tx / scale] shr bit) and 1) != 0) pixels[y * size + x] = WHITE
            }
        }
    }
}

package dev.glyphrotator.app.glyph

import android.graphics.Bitmap

/**
 * Un GIF ya decodificado a frames individuales, cada uno como bitmap cuadrado
 * (listo para `GlyphMatrixObject.setImageSource`) junto con su duración original en ms.
 */
data class GifAnimation(
    val frames: List<Bitmap>,
    val frameDurationsMs: List<Long>
) {
    init {
        require(frames.size == frameDurationsMs.size) {
            "frames y frameDurationsMs deben tener el mismo tamaño"
        }
    }

    val isEmpty: Boolean get() = frames.isEmpty()

    /**
     * Merges runs of identical consecutive frames into one frame lasting their combined time.
     *
     * A GIF is shrunk to the 25x25 matrix, and at that size many neighbouring frames end up
     * pixel-for-pixel identical. Sending the same picture again changes nothing on the Matrix
     * but still wakes the CPU, so the animation looks exactly the same with fewer repaints.
     * If every frame turns out identical it becomes a single still image.
     */
    fun withoutDuplicateFrames(): GifAnimation {
        if (frames.size < 2) return this
        val keptFrames = ArrayList<Bitmap>(frames.size)
        val keptDurations = ArrayList<Long>(frames.size)
        for (i in frames.indices) {
            val previous = keptFrames.lastOrNull()
            if (previous != null && previous.sameAs(frames[i])) {
                keptDurations[keptDurations.lastIndex] = keptDurations.last() + frameDurationsMs[i]
            } else {
                keptFrames.add(frames[i])
                keptDurations.add(frameDurationsMs[i])
            }
        }
        return if (keptFrames.size == frames.size) this else GifAnimation(keptFrames, keptDurations)
    }
}

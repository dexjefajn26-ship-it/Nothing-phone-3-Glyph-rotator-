package dev.glyphrotator.app.glyph

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Plays a [GifAnimation] in a loop on the Glyph Matrix, respecting each frame's original
 * duration, until [stop] is called or another animation replaces it with [play].
 *
 * Thread safety matters here. [play] and [stop] are called from the main thread (screen
 * broadcasts) and from background coroutines (timers, decoding) at the same time. The old
 * version did `job?.cancel(); job = launch { ... }` without any locking, so two calls racing
 * each other could both start a loop and only one handle was kept. The other loop kept
 * painting forever, which showed up as two GIFs drawn on top of each other, one of them
 * running too fast.
 *
 * Now every loop carries a generation number. A frame is only painted while holding [lock]
 * and only if the loop's generation is still the current one, so a stale loop can never draw
 * again, and after [stop] returns nothing more will be painted.
 */
class GlyphGifPlayer(
    private val scope: CoroutineScope,
    private val controller: GlyphMatrixController,
    /** Shortest time a frame may stay up (ms), read before every frame so changes apply live. */
    private val minFrameIntervalMs: () -> Long = { 0L },
    /** Where each new animation loop runs; read on every [play], so it can change live. */
    private val loopContext: () -> CoroutineContext = { EmptyCoroutineContext }
) {
    private val lock = Any()
    private var job: Job? = null
    private var generation = 0L

    /** Index of the last painted frame, so an animation can be resumed where it was. */
    @Volatile
    var currentIndex: Int = 0
        private set

    fun play(animation: GifAnimation, startIndex: Int = 0) {
        synchronized(lock) {
            generation++
            job?.cancel()
            job = null
            if (animation.isEmpty) return
            val myGeneration = generation
            val frameCount = animation.frames.size
            job = scope.launch(loopContext()) {
                var index = startIndex % frameCount
                while (isActive) {
                    val durationMs = synchronized(lock) {
                        if (myGeneration != generation) return@launch
                        currentIndex = index
                        controller.showFrame(animation.frames[index])
                        animation.frameDurationsMs[index]
                    }
                    // A still image is painted once. Repainting the same frame over and over
                    // only keeps the CPU busy for nothing.
                    if (frameCount == 1) return@launch

                    // Frame-rate cap: frames shorter than the minimum are skipped, not slowed
                    // down, so the animation keeps its original speed with fewer repaints.
                    val ownMs = durationMs.coerceAtLeast(1L)
                    val waitMs = maxOf(ownMs, minFrameIntervalMs())
                    delay(waitMs)
                    var surplusMs = waitMs - ownMs
                    index = (index + 1) % frameCount
                    while (surplusMs > 0L) {
                        val nextMs = animation.frameDurationsMs[index].coerceAtLeast(1L)
                        if (surplusMs < nextMs) break
                        surplusMs -= nextMs
                        index = (index + 1) % frameCount
                    }
                }
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            generation++
            job?.cancel()
            job = null
        }
    }
}

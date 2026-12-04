package dev.glyphrotator.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/**
 * The app icon drawn as a live dot matrix: a round 25x25 disc of LEDs with two arrows circling
 * the edge. When [isActive] is true a comet of light orbits the outer ring (the arrows keep
 * rotating); when it is false every dot is dim.
 */
class GlyphDotsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private class Dot(val x: Int, val y: Int, val angleDeg: Float, val radiusCells: Float)

    private val dots: List<Dot> = buildList {
        PATTERN.forEachIndexed { y, row ->
            row.forEachIndexed { x, ch ->
                if (ch == '#') {
                    val dx = x - CENTER
                    val dy = y - CENTER
                    val angle = (Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble())).toFloat() + 360f) % 360f
                    add(Dot(x, y, angle, hypot(dx.toFloat(), dy.toFloat())))
                }
            }
        }
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var sweepDeg = 0f
    private var animator: ValueAnimator? = null

    var isActive: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            updateAnimation()
            invalidate()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val size = when {
            MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED -> w
            else -> h
        }
        setMeasuredDimension(size, size)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimation()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    private fun updateAnimation() {
        if (isActive && isAttachedToWindow) {
            if (animator == null) {
                animator = ValueAnimator.ofFloat(0f, 360f).apply {
                    duration = SWEEP_PERIOD_MS
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        sweepDeg = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        } else {
            animator?.cancel()
            animator = null
        }
    }

    override fun onDraw(canvas: Canvas) {
        val size = min(width, height).toFloat()
        val pitch = size / GRID
        val radius = pitch * 0.40f
        val offsetX = (width - size) / 2f
        val offsetY = (height - size) / 2f

        for (dot in dots) {
            paint.color = if (isActive) Color.WHITE else DIM_COLOR
            paint.alpha = if (isActive) alphaFor(dot) else 255
            canvas.drawCircle(
                offsetX + (dot.x + 0.5f) * pitch,
                offsetY + (dot.y + 0.5f) * pitch,
                radius,
                paint
            )
        }
    }

    /** The inner disc stays lit; the outer ring dims except for a comet trailing the sweep. */
    private fun alphaFor(dot: Dot): Int {
        if (dot.radiusCells < RING_START) return 255
        val behind = (sweepDeg - dot.angleDeg + 360f) % 360f
        return if (behind < TAIL_DEG) {
            (255 - (behind / TAIL_DEG) * (255 - RING_BASE_ALPHA)).toInt()
        } else {
            RING_BASE_ALPHA
        }
    }

    private companion object {
        const val GRID = 25f
        const val CENTER = 12
        const val RING_START = 7.5f
        const val TAIL_DEG = 110f
        const val RING_BASE_ALPHA = 70
        const val SWEEP_PERIOD_MS = 5_000L
        val DIM_COLOR = Color.parseColor("#2A2A2A")

        /** '#' = lit LED, '.' = dark LED (the arrows), ' ' = outside the round matrix. */
        val PATTERN = listOf(
            "         #######         ",
            "       ###########       ",
            "     ##...##########     ",
            "    ###....#####..###    ",
            "   ###.....#####...###   ",
            "  ###...#.#######...###  ",
            "  ##..#############..##  ",
            " ##...#############...## ",
            " ##..###############..## ",
            "##..#################..##",
            "##..#################..##",
            "##..#################..##",
            "##..#################..##",
            "##..#################..##",
            "##..#################..##",
            "##..#################..##",
            " ##..###############..## ",
            " ##...#############...## ",
            "  ##..#############..##  ",
            "  ###...#######.#...###  ",
            "   ###...#####.....###   ",
            "    ###..#####....###    ",
            "     ##########...##     ",
            "       ###########       ",
            "         #######         ",
        )
    }
}

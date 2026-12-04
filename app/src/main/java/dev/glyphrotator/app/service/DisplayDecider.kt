package dev.glyphrotator.app.service

/** What the Glyph Matrix should be showing at a given moment. */
enum class DisplayMode {
    /** Nothing: the Matrix is blank. */
    OFF,

    /** The user's GIFs/images, rotating. */
    CAROUSEL,
}

/** The phone/app state that decides what to show. */
data class DisplayInputs(
    /** Another Glyph app (GlyphMuseum) is in the foreground and owns the Matrix. */
    val externalGlyphAppActive: Boolean = false,
    /** A notification just arrived and the system is drawing its own animation. */
    val notificationFlashActive: Boolean = false,
    /** The user asked to preview one specific design. Wins over the main switch. */
    val previewActive: Boolean = false,
    /** The app's main switch. True by default so tests focus on what they measure. */
    val rotationEnabled: Boolean = true
)

/**
 * The single source of truth for what is shown on the Matrix. It lives apart from the service
 * and has no Android dependencies on purpose, so every combination can be unit tested.
 *
 * The screen being locked, unlocked or off does not matter any more: GIFs rotate in all three
 * states.
 */
object DisplayDecider {

    fun decide(inputs: DisplayInputs): DisplayMode = when {
        // Another Glyph app is in front: leave the Matrix to it.
        inputs.externalGlyphAppActive -> DisplayMode.OFF

        // A fresh notification: the system animation wins, otherwise both images get drawn
        // at once and overlap.
        inputs.notificationFlashActive -> DisplayMode.OFF

        // An explicit request to see one design beats the main switch.
        inputs.previewActive -> DisplayMode.CAROUSEL

        // Switch off: never light anything up on our own.
        !inputs.rotationEnabled -> DisplayMode.OFF

        else -> DisplayMode.CAROUSEL
    }
}

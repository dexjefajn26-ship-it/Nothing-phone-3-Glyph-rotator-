package dev.glyphrotator.app.data

import android.net.Uri

/**
 * One entry in the list. Either a GIF/image (a file copied into the app) or a scrolling text
 * that is drawn by the app itself, in which case [text] is set and [uri] is only a placeholder.
 */
data class GifItem(
    val id: String,
    val uri: Uri,
    val displayName: String,
    /** Whether it takes part in the rotation. A disabled item stays in the list. */
    val enabled: Boolean = true,
    val text: TextSpec? = null
)

/** What a scrolling-text item needs to be drawn. */
data class TextSpec(
    val text: String,
    /** 1 = small (8 px tall letters), 2 = medium, 3 = large. */
    val scale: Int,
    /** How fast the text moves, in pixels per second. */
    val speedPxPerSec: Int
)

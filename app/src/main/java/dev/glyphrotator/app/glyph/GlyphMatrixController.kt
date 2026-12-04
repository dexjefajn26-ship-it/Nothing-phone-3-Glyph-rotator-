package dev.glyphrotator.app.glyph

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.nothing.ketchum.Common
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphException
import com.nothing.ketchum.GlyphMatrixFrame
import com.nothing.ketchum.GlyphMatrixManager
import com.nothing.ketchum.GlyphMatrixObject

/**
 * Envuelve el ciclo de vida de [GlyphMatrixManager] para el Nothing Phone (3)
 * (`Glyph.DEVICE_23112`) y expone una API mínima para pintar bitmaps cuadrados
 * en la Glyph Matrix usando `setAppMatrixFrame`, tal y como recomienda el SDK
 * para control directo desde una app (a diferencia de `setMatrixFrame`, pensado
 * para Glyph Toys). Requiere Nothing OS 20250801 o posterior.
 */
class GlyphMatrixController(context: Context) {

    private val appContext = context.applicationContext

    /**
     * La conexión la lleva [GlyphMatrixConnection], compartida con el Glyph Toy del botón
     * físico. Antes cada uno montaba la suya sobre el mismo singleton del SDK, y el segundo
     * en llegar se quedaba esperando un callback que ya se había disparado: por eso al tener
     * el toy enlazado el servicio no volvía a pintar nada.
     */
    private val manager: GlyphMatrixManager?
        get() = GlyphMatrixConnection.requireManager()

    val isConnected: Boolean
        get() = GlyphMatrixConnection.isConnected

    /** Brightness (0-255) applied to every following frame. */
    @Volatile
    var brightness: Int = 255

    /** Tamaño (en píxeles) del lado de la matriz cuadrada de este dispositivo (25 en Phone 3). */
    val matrixSize: Int
        get() = Common.getDeviceMatrixLength()

    /** Inicia la conexión con la Matrix. [onReady] se invoca una vez lista. */
    fun connect(onReady: () -> Unit) {
        GlyphMatrixConnection.connect(appContext, onReady)
    }

    /** Reintenta si la conexión no llegó a establecerse. */
    fun reconnect() {
        GlyphMatrixConnection.retry(appContext)
    }

    /**
     * Whether prepared frames are kept and reused. Building a [GlyphMatrixFrame] means wrapping
     * the bitmap in an SDK object and letting the SDK turn it into per-LED values, and a looping
     * GIF repeats that for the same few frames all night. With the cache on, each frame is
     * built once and only re-sent afterwards. Experimental: see [configureFrameCache].
     */
    @Volatile
    private var frameCacheEnabled = false

    private class CachedFrame(val brightness: Int, val frame: GlyphMatrixFrame)

    // Weak keys: when a GIF is removed and its bitmaps are dropped, their entries can go too.
    private val frameCache = java.util.WeakHashMap<Bitmap, CachedFrame>()

    /** Turns the frame cache on or off. Either way the stored frames are thrown away. */
    fun configureFrameCache(enabled: Boolean) {
        frameCacheEnabled = enabled
        clearFrameCache()
    }

    private fun clearFrameCache() {
        synchronized(frameCache) { frameCache.clear() }
    }

    private fun buildFrame(bitmap: Bitmap, brightness: Int): GlyphMatrixFrame {
        val glyphObject = GlyphMatrixObject.Builder()
            .setImageSource(bitmap)
            .setScale(100)
            .setOrientation(0)
            .setPosition(0, 0)
            .setBrightness(brightness)
            .setReverse(false)
            .build()

        return GlyphMatrixFrame.Builder()
            .addTop(glyphObject)
            .build(appContext)
    }

    /** The frame for [bitmap] at the current brightness, from the cache when it is enabled. */
    private fun obtainFrame(bitmap: Bitmap): GlyphMatrixFrame {
        val currentBrightness = brightness
        if (!frameCacheEnabled) return buildFrame(bitmap, currentBrightness)

        synchronized(frameCache) {
            val cached = frameCache[bitmap]
            if (cached != null && cached.brightness == currentBrightness) return cached.frame

            // Safety net on top of the weak keys: never let the cache grow without bound.
            if (frameCache.size >= MAX_CACHED_FRAMES) frameCache.clear()
            val frame = buildFrame(bitmap, currentBrightness)
            frameCache[bitmap] = CachedFrame(currentBrightness, frame)
            return frame
        }
    }

    /** Pinta un bitmap cuadrado (ya recortado/escalado al tamaño de la matriz) en la capa superior. */
    fun showFrame(bitmap: Bitmap) {
        val gmm = manager ?: return
        if (!isConnected) return

        try {
            gmm.setAppMatrixFrame(obtainFrame(bitmap))
        } catch (e: GlyphException) {
            Log.e(TAG, "setAppMatrixFrame falló", e)
            // If a reused frame is what failed, don't keep sending it.
            if (frameCacheEnabled) clearFrameCache()
        }
    }

    /**
     * Manda un frame en negro.
     *
     * La Matrix conserva encendido lo último que se le pintó: cerrar la sesión no la apaga,
     * solo deja de mandarle cosas, así que sin esto el último dibujo se queda ahí fijo y
     * parece que la app sigue funcionando cuando ya está parada.
     */
    private fun paintBlank() {
        val gmm = manager ?: return
        if (!isConnected) return
        val blank = Bitmap.createBitmap(matrixSize, matrixSize, Bitmap.Config.ARGB_8888)
        blank.eraseColor(android.graphics.Color.BLACK)
        val glyphObject = GlyphMatrixObject.Builder()
            .setImageSource(blank)
            .setScale(100)
            .setOrientation(0)
            .setPosition(0, 0)
            .setBrightness(0)
            .setReverse(false)
            .build()
        try {
            gmm.setAppMatrixFrame(
                GlyphMatrixFrame.Builder().addTop(glyphObject).build(appContext)
            )
        } catch (e: GlyphException) {
            Log.w(TAG, "No se pudo pintar el frame en negro", e)
        }
    }

    /**
     * Manda un frame en crudo: un valor de brillo por LED físico.
     *
     * La Matrix tiene 489 LEDs colocados en círculo, no una cuadrícula de 625. Las animaciones
     * exportadas desde Glyph Museum vienen en ese formato, así que se envían tal cual en vez
     * de dibujarlas en un bitmap y dejar que el sistema recorte.
     */
    fun showRawFrame(leds: IntArray) {
        val gmm = manager ?: return
        if (!isConnected) return
        try {
            gmm.setAppMatrixFrame(leds)
        } catch (e: GlyphException) {
            Log.e(TAG, "setAppMatrixFrame(int[]) falló", e)
        }
    }

    /** Apaga el dibujo actual sin cerrar la conexión (para pantalla apagada o batería crítica). */
    fun clear() {
        val gmm = manager ?: return
        paintBlank()
        try {
            gmm.closeAppMatrix()
        } catch (e: GlyphException) {
            Log.w(TAG, "closeAppMatrix falló al limpiar", e)
        }
    }

    /** Libera la conexión con el servicio de Glyph Matrix. Llamar siempre desde onDestroy. */
    fun release() {
        clearFrameCache()
        val gmm = manager ?: return
        // En negro antes de cerrar: una vez cerrada la sesión ya no se le puede mandar nada,
        // y lo que hubiera en pantalla se quedaría encendido para siempre.
        paintBlank()
        try {
            gmm.closeAppMatrix()
        } catch (e: GlyphException) {
            Log.w(TAG, "closeAppMatrix falló (puede ser normal si ya estaba cerrada)", e)
        }
        gmm.turnOff()
        // Sin `unInit()` a propósito: desmonta el singleton del SDK, y como el proceso de la
        // app sigue vivo, el siguiente arranque del servicio reutilizaba ese mismo objeto ya
        // desmontado y su `init()` no volvía a conectar nunca. La Matrix quedaba muerta hasta
        // cerrar la app del todo. Se deja la conexión montada: la pantalla ya está apagada.
    }

    private companion object {
        const val TAG = "GlyphMatrixController"

        /** Upper bound for the frame cache, on top of its weak keys. */
        const val MAX_CACHED_FRAMES = 1500

        /** Compartidos por todo el proceso: ver el comentario de [manager]. */
        @Volatile
        var sharedManager: GlyphMatrixManager? = null

        @Volatile
        var sharedConnected: Boolean = false
    }
}

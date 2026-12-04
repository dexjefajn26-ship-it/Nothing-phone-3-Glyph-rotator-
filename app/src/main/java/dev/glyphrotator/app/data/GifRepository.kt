package dev.glyphrotator.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import java.util.UUID

/**
 * Persiste la lista de GIFs elegidos por el usuario (como permisos URI persistentes de
 * Storage Access Framework) y el estado de la rotación, en SharedPreferences.
 */
class GifRepository(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var isRotationEnabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    /** Matrix brightness as a percentage (5-100). Multiplied on top of the system's setting. */
    var brightnessPct: Int
        get() = prefs.getInt(KEY_BRIGHTNESS_PCT, 100).coerceIn(5, 100)
        set(value) = prefs.edit().putInt(KEY_BRIGHTNESS_PCT, value.coerceIn(5, 100)).apply()

    /** Brightness in the SDK's 0-255 range. */
    val brightnessValue: Int
        get() = brightnessPct * 255 / 100

    /** Frame rate cap in fps. 0 means "original": every GIF plays at its own speed. */
    var maxFps: Int
        get() = prefs.getInt(KEY_MAX_FPS, 0).coerceAtLeast(0)
        set(value) = prefs.edit().putInt(KEY_MAX_FPS, value.coerceAtLeast(0)).apply()

    /** Reuse prepared Matrix frames instead of rebuilding them each time. Experimental, off by default. */
    var frameCacheEnabled: Boolean
        get() = prefs.getBoolean(KEY_FRAME_CACHE, false)
        set(value) = prefs.edit().putBoolean(KEY_FRAME_CACHE, value).apply()

    /** Run the frame loop at background priority (efficient CPU cores). Experimental, off by default. */
    var lowPowerCpu: Boolean
        get() = prefs.getBoolean(KEY_LOW_POWER_CPU, false)
        set(value) = prefs.edit().putBoolean(KEY_LOW_POWER_CPU, value).apply()

    /** Shortest time a frame may stay on the Matrix, derived from [maxFps] (0 = no limit). */
    val minFrameIntervalMs: Long
        get() = maxFps.let { if (it <= 0) 0L else 1000L / it }

    /** Seconds between automatic GIF changes. Default: 60 (one minute). */
    var rotationIntervalSec: Int
        get() = prefs.getInt(KEY_ROTATION_INTERVAL_SEC, DEFAULT_ROTATION_INTERVAL_SEC)
        set(value) = prefs.edit().putInt(KEY_ROTATION_INTERVAL_SEC, value.coerceIn(5, 3600)).apply()

    fun getAll(): List<GifItem> =
        currentIds().mapNotNull { id ->
            val uriString = prefs.getString(uriKey(id), null) ?: return@mapNotNull null
            val name = prefs.getString(nameKey(id), uriString) ?: uriString
            val text = prefs.getString(textKey(id), null)?.let {
                TextSpec(
                    text = it,
                    scale = prefs.getInt(textScaleKey(id), DEFAULT_TEXT_SCALE),
                    speedPxPerSec = prefs.getInt(textSpeedKey(id), DEFAULT_TEXT_SPEED)
                )
            }
            GifItem(id, Uri.parse(uriString), name, prefs.getBoolean(enabledKey(id), true), text)
        }

    /** The items that take part in the rotation. */
    fun getEnabled(): List<GifItem> = getAll().filter { it.enabled }

    fun setEnabled(id: String, enabled: Boolean) {
        prefs.edit().putBoolean(enabledKey(id), enabled).apply()
    }

    /** Adds a scrolling text. It is drawn by the app, so nothing is copied or stored as a file. */
    fun addTextGif(text: String, scale: Int, speedPxPerSec: Int): GifItem {
        val id = UUID.randomUUID().toString()
        val uri = Uri.parse("glyphtext://$id")
        prefs.edit()
            .putString(KEY_IDS, (currentIds() + id).joinToString(SEPARATOR))
            .putString(uriKey(id), uri.toString())
            .putString(nameKey(id), text)
            .putString(textKey(id), text)
            .putInt(textScaleKey(id), scale)
            .putInt(textSpeedKey(id), speedPxPerSec)
            .apply()
        return GifItem(id, uri, text, true, TextSpec(text, scale, speedPxPerSec))
    }

    /**
     * Añade un GIF **copiándolo dentro de la app**, no guardando una referencia al original.
     *
     * Guardar solo la URI parecía lo limpio y tenía un fallo grave: al desinstalar, Android
     * revoca para siempre los permisos de lectura sobre los archivos del usuario, pero la copia
     * de seguridad **sí** restaura la lista. Resultado: reinstalabas y la app tenía catorce GIFs
     * apuntando a sitios que ya no podía abrir. No daba error, simplemente no se veía nada.
     *
     * Copiándolos, la lista y los archivos viajan juntos: sobreviven a reinstalar, a cambiar de
     * móvil, y a que muevas o borres el original de la galería. Ocupan poco —son GIFs de unos
     * pocos cientos de kilobytes— y a cambio dejan de depender de un permiso frágil.
     *
     * Si la copia falla se guarda la URI original como antes: mejor que funcione hoy y se rompa
     * al reinstalar, que no funcione en absoluto.
     */
    fun addGif(uri: Uri, displayName: String): GifItem {
        val id = UUID.randomUUID().toString()
        val stored = copyIntoApp(uri, id) ?: run {
            try {
                appContext.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: SecurityException) {
                Log.w(TAG, "No se pudo persistir el permiso de lectura para $uri", e)
            }
            uri
        }

        val ids = currentIds() + id
        prefs.edit()
            .putString(KEY_IDS, ids.joinToString(SEPARATOR))
            .putString(uriKey(id), stored.toString())
            .putString(nameKey(id), displayName)
            .apply()
        return GifItem(id, stored, displayName)
    }

    /** Copia el contenido a la carpeta privada de la app y devuelve su URI, o null si falla. */
    private fun copyIntoApp(uri: Uri, id: String): Uri? = runCatching {
        val folder = java.io.File(appContext.filesDir, DESIGNS_FOLDER).apply { mkdirs() }
        val destination = java.io.File(folder, id)
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            destination.outputStream().use { output -> input.copyTo(output) }
        } ?: return@runCatching null
        Uri.fromFile(destination)
    }.onFailure { Log.w(TAG, "No se pudo copiar $uri dentro de la app", it) }.getOrNull()

    /**
     * Quita de la lista lo que ya no se puede abrir.
     *
     * Hace falta para los que ya tienen la app: sus listas apuntan a archivos del usuario cuyos
     * permisos murieron al reinstalar, y sin esto se quedan con una lista llena de entradas
     * muertas y una Matrix en negro, sin ninguna pista de qué pasa.
     *
     * Devuelve cuántas se quitaron, para poder avisar en vez de borrar en silencio.
     */
    fun purgeUnreadable(): Int {
        val broken = getAll().filter { item ->
            item.text == null && runCatching {
                appContext.contentResolver.openInputStream(item.uri)?.use { true } ?: false
            }.getOrDefault(false).not()
        }
        broken.forEach { removeGif(it.id) }
        return broken.size
    }

    fun removeGif(id: String) {
        val item = getAll().find { it.id == id }
        if (item != null && item.text == null) {
            try {
                appContext.contentResolver.releasePersistableUriPermission(
                    item.uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: SecurityException) {
                Log.w(TAG, "No se pudo liberar el permiso de lectura para ${item.uri}", e)
            }
        }

        // Also delete the copy we made inside the app, so removed GIFs don't pile up on disk.
        if (item != null && item.uri.scheme == "file") {
            runCatching {
                val file = java.io.File(item.uri.path ?: "")
                val folder = java.io.File(appContext.filesDir, DESIGNS_FOLDER)
                if (file.parentFile?.canonicalPath == folder.canonicalPath) file.delete()
            }
        }

        val ids = currentIds() - id
        val editor = prefs.edit()
            .putString(KEY_IDS, ids.joinToString(SEPARATOR))
            .remove(uriKey(id))
            .remove(nameKey(id))
            .remove(enabledKey(id))
            .remove(textKey(id))
            .remove(textScaleKey(id))
            .remove(textSpeedKey(id))
        if (prefs.getString(KEY_LAST_GIF_ID, null) == id) {
            editor.remove(KEY_LAST_GIF_ID)
        }
        editor.apply()
    }

    fun setLastGifId(id: String) {
        prefs.edit().putString(KEY_LAST_GIF_ID, id).apply()
    }

    fun getLastGifId(): String? = prefs.getString(KEY_LAST_GIF_ID, null)

    private fun currentIds(): List<String> =
        (prefs.getString(KEY_IDS, "") ?: "").split(SEPARATOR).filter { it.isNotBlank() }

    private fun uriKey(id: String) = "uri_$id"
    private fun nameKey(id: String) = "name_$id"
    private fun enabledKey(id: String) = "enabled_$id"
    private fun textKey(id: String) = "text_$id"
    private fun textScaleKey(id: String) = "text_scale_$id"
    private fun textSpeedKey(id: String) = "text_speed_$id"

    private companion object {
        /** Carpeta privada donde se copian los diseños importados. */
        const val DESIGNS_FOLDER = "designs"

        const val TAG = "GifRepository"
        const val PREFS_NAME = "glyph_rotator_prefs"
        const val KEY_IDS = "gif_ids"
        const val KEY_ENABLED = "rotation_enabled"
        const val KEY_LAST_GIF_ID = "last_gif_id"
        const val KEY_ROTATION_INTERVAL_SEC = "rotation_interval_sec"
        const val KEY_BRIGHTNESS_PCT = "brightness_pct"
        const val KEY_MAX_FPS = "max_fps"
        const val KEY_FRAME_CACHE = "frame_cache"
        const val KEY_LOW_POWER_CPU = "low_power_cpu"
        const val DEFAULT_ROTATION_INTERVAL_SEC = 60
        const val DEFAULT_TEXT_SCALE = 2
        const val DEFAULT_TEXT_SPEED = 25
        const val SEPARATOR = ","
    }
}

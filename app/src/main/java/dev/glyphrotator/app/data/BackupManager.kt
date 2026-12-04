package dev.glyphrotator.app.data

import android.content.Context
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Saves the whole setup (GIFs, scrolling texts, settings) into one zip file and brings it back.
 *
 * The zip holds `backup.json` plus every GIF/image as `media/<n>`. Scrolling texts live only
 * in the JSON, since the app draws them itself.
 *
 * Restoring never deletes anything: the items from the file are added to the current list and
 * the settings from the file are applied.
 */
object BackupManager {

    private const val TAG = "BackupManager"
    private const val JSON_ENTRY = "backup.json"
    private const val MEDIA_PREFIX = "media/"
    private const val VERSION = 1

    data class ImportResult(val added: Int, val skipped: Int)

    /** Writes the backup to [output] and returns how many items it contains. */
    fun export(context: Context, repository: GifRepository, output: OutputStream): Int {
        val itemsJson = JSONArray()
        ZipOutputStream(output).use { zip ->
            repository.getAll().forEachIndexed { index, item ->
                val json = JSONObject()
                    .put("name", item.displayName)
                    .put("enabled", item.enabled)
                val text = item.text
                if (text != null) {
                    json.put("text", text.text)
                        .put("scale", text.scale)
                        .put("speed", text.speedPxPerSec)
                    itemsJson.put(json)
                } else {
                    val bytes = runCatching {
                        context.contentResolver.openInputStream(item.uri)?.use { it.readBytes() }
                    }.getOrNull()
                    if (bytes == null) {
                        Log.w(TAG, "Skipping ${item.displayName}: could not be read")
                    } else {
                        val entryName = "$MEDIA_PREFIX$index"
                        zip.putNextEntry(ZipEntry(entryName))
                        zip.write(bytes)
                        zip.closeEntry()
                        json.put("media", entryName)
                        itemsJson.put(json)
                    }
                }
            }

            val root = JSONObject()
                .put("version", VERSION)
                .put(
                    "settings",
                    JSONObject()
                        .put("rotationIntervalSec", repository.rotationIntervalSec)
                        .put("brightnessPct", repository.brightnessPct)
                        .put("maxFps", repository.maxFps)
                        .put("frameCache", repository.frameCacheEnabled)
                        .put("lowPowerCpu", repository.lowPowerCpu)
                )
                .put("items", itemsJson)
            zip.putNextEntry(ZipEntry(JSON_ENTRY))
            zip.write(root.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return itemsJson.length()
    }

    /** Reads a backup from [input]. Returns null if it is not a valid backup. */
    fun restore(context: Context, repository: GifRepository, input: InputStream): ImportResult? {
        val tempDir = File(context.cacheDir, "restore")
        tempDir.deleteRecursively()
        tempDir.mkdirs()
        try {
            var jsonText: String? = null
            val media = HashMap<String, File>()
            ZipInputStream(input).use { zip ->
                var counter = 0
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        if (entry.name == JSON_ENTRY) {
                            jsonText = zip.readBytes().toString(Charsets.UTF_8)
                        } else if (entry.name.startsWith(MEDIA_PREFIX)) {
                            // The entry name is never used as a path, so a crafted file can't
                            // write outside the temp folder.
                            val file = File(tempDir, "m${counter++}")
                            file.outputStream().use { zip.copyTo(it) }
                            media[entry.name] = file
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }

            val root = JSONObject(jsonText ?: return null)
            if (root.optInt("version", 0) !in 1..VERSION) return null

            root.optJSONObject("settings")?.let { settings ->
                if (settings.has("rotationIntervalSec")) repository.rotationIntervalSec = settings.getInt("rotationIntervalSec")
                if (settings.has("brightnessPct")) repository.brightnessPct = settings.getInt("brightnessPct")
                if (settings.has("maxFps")) repository.maxFps = settings.getInt("maxFps")
                if (settings.has("frameCache")) repository.frameCacheEnabled = settings.getBoolean("frameCache")
                if (settings.has("lowPowerCpu")) repository.lowPowerCpu = settings.getBoolean("lowPowerCpu")
            }

            var added = 0
            var skipped = 0
            val items = root.optJSONArray("items") ?: JSONArray()
            for (i in 0 until items.length()) {
                val json = items.getJSONObject(i)
                val enabled = json.optBoolean("enabled", true)
                val item: GifItem? = if (json.has("text")) {
                    repository.addTextGif(
                        json.getString("text"),
                        json.optInt("scale", 2).coerceIn(1, 3),
                        json.optInt("speed", 25).coerceIn(5, 120)
                    )
                } else {
                    media[json.optString("media")]?.let { file ->
                        repository.addGif(Uri.fromFile(file), json.optString("name", "GIF"))
                    }
                }
                if (item == null) {
                    skipped++
                } else {
                    if (!enabled) repository.setEnabled(item.id, false)
                    added++
                }
            }
            return ImportResult(added, skipped)
        } catch (e: JSONException) {
            Log.w(TAG, "Not a valid backup", e)
            return null
        } catch (e: java.io.IOException) {
            Log.w(TAG, "Could not read the backup", e)
            return null
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

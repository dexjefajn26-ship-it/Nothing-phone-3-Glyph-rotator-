package dev.glyphrotator.app.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import com.nothing.ketchum.Common
import dev.glyphrotator.app.R
import dev.glyphrotator.app.data.BackupManager
import dev.glyphrotator.app.data.GifItem
import dev.glyphrotator.app.data.GifRepository
import dev.glyphrotator.app.databinding.ActivityMainBinding
import dev.glyphrotator.app.databinding.DialogTextGifBinding
import dev.glyphrotator.app.service.GlyphRotationService

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var repository: GifRepository
    private lateinit var adapter: GifAdapter

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                proceedEnablingRotation()
            } else {
                binding.switchRotation.isChecked = false
            }
        }

    private val openGifsLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            handlePickedUris(uris)
        }

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            if (uri != null) exportBackup(uri)
        }

    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importBackup(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repository = GifRepository(this)
        adapter = GifAdapter(onRemove = ::onRemoveGif, onPreview = ::onPreviewGif, onToggle = ::onToggleGif)
        binding.recyclerGifs.layoutManager = LinearLayoutManager(this)
        binding.recyclerGifs.adapter = adapter

        binding.buttonAddGif.setOnClickListener {
            openGifsLauncher.launch(arrayOf("image/gif", "image/png", "image/jpeg", "image/webp"))
        }

        binding.buttonCreateText.setOnClickListener { showTextGifDialog() }
        binding.buttonExport.setOnClickListener { exportLauncher.launch("glyph-rotator-backup.zip") }
        binding.buttonImport.setOnClickListener {
            importLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        }
        binding.buttonNextGif.setOnClickListener {
            if (repository.isRotationEnabled) {
                GlyphRotationService.next(this)
            } else {
                Toast.makeText(this, R.string.toast_next_needs_rotation, Toast.LENGTH_SHORT).show()
            }
        }

        refreshList()
        setupSettings()
        binding.switchRotation.isChecked = repository.isRotationEnabled
        refreshStatus()
        binding.switchRotation.setOnCheckedChangeListener { _, isChecked -> onToggleRotation(isChecked) }

        binding.buttonTurnOff.setOnClickListener {
            binding.switchRotation.isChecked = false
        }

        binding.buttonRefresh.setOnClickListener {
            if (!repository.isRotationEnabled) {
                binding.switchRotation.isChecked = true
            } else {
                GlyphRotationService.refresh(this)
                Toast.makeText(this, R.string.toast_refreshed, Toast.LENGTH_SHORT).show()
            }
        }

        binding.buttonFixBattery.setOnClickListener {
            if (isIgnoringBatteryOptimizations()) {
                Toast.makeText(this, R.string.toast_battery_already_ok, Toast.LENGTH_SHORT).show()
                refreshBatteryOptimizationWarning()
            } else {
                requestBatteryOptimizationExemption()
            }
        }

        if (!Common.is23112() && !Common.is25111p()) {
            Toast.makeText(this, R.string.toast_unsupported_device, Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshList()
        refreshBatteryOptimizationWarning()

        // If you are looking at this screen the phone is on: a good moment for the service to
        // re-check its state and recover on its own if it had got stuck.
        if (repository.isRotationEnabled) {
            GlyphRotationService.refresh(this)
        }
    }

    private fun refreshList() {
        // First drop the entries that can no longer be opened. This happens after a reinstall:
        // Android revokes the permissions on the user's files, but the backup restores the
        // list, leaving entries that point at nothing.
        val removed = repository.purgeUnreadable()
        if (removed > 0) {
            Toast.makeText(
                this,
                resources.getQuantityString(R.plurals.toast_gifs_purged, removed, removed),
                Toast.LENGTH_LONG
            ).show()
        }

        val items = repository.getAll()
        adapter.submitList(items)
        binding.textEmpty.isVisible = items.isEmpty()
        binding.recyclerGifs.isVisible = items.isNotEmpty()
        binding.textGifCount.text = resources.getQuantityString(R.plurals.label_gif_count, items.size, items.size)
    }

    /** Updates the live disc and the status line under it. */
    private fun refreshStatus() {
        val enabled = repository.isRotationEnabled
        binding.glyphView.isActive = enabled
        binding.textStatus.setText(if (enabled) R.string.status_on else R.string.status_off)
    }

    /** Sliders for interval, brightness and frame rate. Changes are saved as you drag. */
    private fun setupSettings() {
        val intervalIndex = INTERVALS_SEC.indexOfFirst { it >= repository.rotationIntervalSec }
            .let { if (it < 0) INTERVALS_SEC.lastIndex else it }
        binding.sliderInterval.value = intervalIndex.toFloat()
        binding.textIntervalValue.text = formatInterval(INTERVALS_SEC[intervalIndex])
        binding.sliderInterval.addOnChangeListener { _, value, fromUser ->
            val seconds = INTERVALS_SEC[value.toInt()]
            binding.textIntervalValue.text = formatInterval(seconds)
            if (fromUser) repository.rotationIntervalSec = seconds
        }

        val brightness = ((repository.brightnessPct + 2) / 5 * 5).coerceIn(5, 100)
        binding.sliderBrightness.value = brightness.toFloat()
        binding.textBrightnessValue.text = getString(R.string.value_percent, brightness)
        binding.sliderBrightness.addOnChangeListener { _, value, fromUser ->
            binding.textBrightnessValue.text = getString(R.string.value_percent, value.toInt())
            if (fromUser) repository.brightnessPct = value.toInt()
        }

        val fpsIndex = FPS_STEPS.indexOfFirst { it == repository.maxFps }
            .let { if (it < 0) FPS_STEPS.lastIndex else it }
        binding.sliderFps.value = fpsIndex.toFloat()
        binding.textFpsValue.text = formatFps(FPS_STEPS[fpsIndex])
        binding.sliderFps.addOnChangeListener { _, value, fromUser ->
            val fps = FPS_STEPS[value.toInt()]
            binding.textFpsValue.text = formatFps(fps)
            if (fromUser) repository.maxFps = fps
        }

        binding.switchFrameCache.isChecked = repository.frameCacheEnabled
        binding.switchFrameCache.setOnCheckedChangeListener { _, isChecked ->
            repository.frameCacheEnabled = isChecked
            if (repository.isRotationEnabled) GlyphRotationService.settingsChanged(this)
        }

        binding.switchLowPower.isChecked = repository.lowPowerCpu
        binding.switchLowPower.setOnCheckedChangeListener { _, isChecked ->
            repository.lowPowerCpu = isChecked
            if (repository.isRotationEnabled) GlyphRotationService.settingsChanged(this)
        }

        // Tell the service once you let go, not on every step while dragging.
        val applyOnRelease = object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) {
                if (repository.isRotationEnabled) GlyphRotationService.settingsChanged(this@MainActivity)
            }
        }
        binding.sliderInterval.addOnSliderTouchListener(applyOnRelease)
        binding.sliderBrightness.addOnSliderTouchListener(applyOnRelease)
        binding.sliderFps.addOnSliderTouchListener(applyOnRelease)
    }

    private fun formatInterval(seconds: Int): String =
        if (seconds < 60) getString(R.string.value_seconds, seconds)
        else getString(R.string.value_minutes, seconds / 60)

    private fun formatFps(fps: Int): String =
        if (fps == 0) getString(R.string.value_fps_original) else getString(R.string.value_fps, fps)

    /** Switches one GIF in or out of the rotation without removing it from the list. */
    private fun onToggleGif(item: GifItem, enabled: Boolean) {
        repository.setEnabled(item.id, enabled)
        refreshList()
        if (repository.isRotationEnabled) GlyphRotationService.notifyListChanged(this)
    }

    /** Asks for a text and how it should look, then adds it to the list as a scrolling GIF. */
    private fun showTextGifDialog() {
        val dialogBinding = DialogTextGifBinding.inflate(layoutInflater)
        val sizeLabels = intArrayOf(R.string.text_size_small, R.string.text_size_medium, R.string.text_size_large)
        val speedLabels = intArrayOf(
            R.string.text_speed_slow, R.string.text_speed_normal, R.string.text_speed_fast, R.string.text_speed_very_fast
        )

        dialogBinding.sliderTextSize.value = 1f
        dialogBinding.textSizeValue.setText(sizeLabels[1])
        dialogBinding.sliderTextSize.addOnChangeListener { _, value, _ ->
            dialogBinding.textSizeValue.setText(sizeLabels[value.toInt()])
        }
        dialogBinding.sliderTextSpeed.value = 1f
        dialogBinding.textSpeedValue.setText(speedLabels[1])
        dialogBinding.sliderTextSpeed.addOnChangeListener { _, value, _ ->
            dialogBinding.textSpeedValue.setText(speedLabels[value.toInt()])
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_text_title)
            .setView(dialogBinding.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.dialog_create) { _, _ ->
                val text = dialogBinding.inputText.text.toString().trim()
                if (text.isEmpty()) {
                    Toast.makeText(this, R.string.toast_text_empty, Toast.LENGTH_SHORT).show()
                } else {
                    val scale = dialogBinding.sliderTextSize.value.toInt() + 1
                    val speed = TEXT_SPEEDS_PX_PER_SEC[dialogBinding.sliderTextSpeed.value.toInt()]
                    repository.addTextGif(text, scale, speed)
                    refreshList()
                    if (repository.isRotationEnabled) GlyphRotationService.notifyListChanged(this)
                    Toast.makeText(this, getString(R.string.toast_text_added, text), Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun exportBackup(uri: Uri) {
        Thread {
            val count = runCatching {
                contentResolver.openOutputStream(uri)?.use { BackupManager.export(this, repository, it) }
            }.getOrNull()
            runOnUiThread {
                if (count == null) {
                    Toast.makeText(this, R.string.toast_export_failed, Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, getString(R.string.toast_export_done, count), Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun importBackup(uri: Uri) {
        Thread {
            val result = runCatching {
                contentResolver.openInputStream(uri)?.use { BackupManager.restore(this, repository, it) }
            }.getOrNull()
            runOnUiThread {
                if (result == null) {
                    Toast.makeText(this, R.string.toast_import_failed, Toast.LENGTH_LONG).show()
                } else {
                    val message = if (result.skipped == 0) {
                        getString(R.string.toast_import_done, result.added)
                    } else {
                        getString(R.string.toast_import_skipped, result.added, result.skipped)
                    }
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    if (repository.isRotationEnabled) {
                        GlyphRotationService.notifyListChanged(this)
                        GlyphRotationService.settingsChanged(this)
                    }
                    // Settings may have changed: rebuild the screen so every slider shows them.
                    recreate()
                }
            }
        }.start()
    }

    private fun handlePickedUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        uris.forEach { uri ->
            repository.addGif(uri, queryDisplayName(uri) ?: uri.lastPathSegment ?: "GIF")
        }
        refreshList()
        GlyphRotationService.notifyListChanged(this)
    }

    private fun queryDisplayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    /** Shows that design on the Matrix right away, to check how it looks. */
    private fun onPreviewGif(item: GifItem) {
        if (!repository.isRotationEnabled) {
            Toast.makeText(this, R.string.toast_preview_needs_rotation, Toast.LENGTH_SHORT).show()
            return
        }
        GlyphRotationService.preview(this, item)
        Toast.makeText(this, getString(R.string.toast_preview_showing, item.displayName), Toast.LENGTH_SHORT).show()
    }

    private fun onRemoveGif(item: GifItem) {
        repository.removeGif(item.id)
        refreshList()

        if (repository.getAll().isEmpty() && repository.isRotationEnabled) {
            repository.isRotationEnabled = false
            binding.switchRotation.isChecked = false
            GlyphRotationService.stop(this)
            Toast.makeText(this, R.string.toast_rotation_disabled_no_gifs, Toast.LENGTH_LONG).show()
        } else {
            GlyphRotationService.notifyListChanged(this)
        }
    }

    private fun onToggleRotation(enabled: Boolean) {
        if (!enabled) {
            repository.isRotationEnabled = false
            GlyphRotationService.stop(this)
            refreshStatus()
            return
        }

        if (repository.getEnabled().isEmpty()) {
            Toast.makeText(this, R.string.toast_add_gif_first, Toast.LENGTH_LONG).show()
            binding.switchRotation.isChecked = false
            return
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }

        proceedEnablingRotation()
    }

    private fun proceedEnablingRotation() {
        binding.switchRotation.isChecked = true
        repository.isRotationEnabled = true
        refreshStatus()
        GlyphRotationService.start(this)
        maybeRequestBatteryOptimizationExemption()
        maybeRequestNotificationListenerAccess()
    }

    /**
     * Needed so the service finds out about new notifications and steps aside while the system
     * draws its own animation on the Matrix. Android doesn't let an app grant this to itself:
     * we only open the system screen and the user decides.
     */
    private fun maybeRequestNotificationListenerAccess() {
        val enabled = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        if (enabled) return
        Toast.makeText(this, R.string.toast_request_notification_access, Toast.LENGTH_LONG).show()
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            // Some manufacturers/ROMs don't expose this screen; not critical.
        }
    }

    private fun isIgnoringBatteryOptimizations(): Boolean =
        getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) ?: false

    private fun maybeRequestBatteryOptimizationExemption() {
        if (isIgnoringBatteryOptimizations()) return
        requestBatteryOptimizationExemption()
    }

    private fun requestBatteryOptimizationExemption() {
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
            )
        } catch (e: ActivityNotFoundException) {
            // Some manufacturers/ROMs don't expose this screen; fall back to the app settings.
            try {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                )
            } catch (e2: ActivityNotFoundException) {
                // Nowhere to go; the in-app warning stays visible.
            }
        }
    }

    /**
     * Shows the warning only while Android can still kill the service. It is the most common
     * reason for the rotation to look "dead" after hours without touching the phone.
     */
    private fun refreshBatteryOptimizationWarning() {
        // Hide the whole card, not just the text, or an empty red-bordered box would remain.
        binding.cardBatteryWarning.isVisible = !isIgnoringBatteryOptimizations()
    }

    private companion object {
        /** Choices for "Change GIF every", in seconds. */
        val INTERVALS_SEC = intArrayOf(30, 60, 120, 180, 300, 600, 900, 1800)

        /** Scroll speeds for text GIFs (slow to very fast), in pixels per second. */
        val TEXT_SPEEDS_PX_PER_SEC = intArrayOf(15, 25, 40, 60)

        /** Choices for the frame-rate cap; 0 = original speed. */
        val FPS_STEPS = intArrayOf(5, 8, 10, 12, 15, 20, 25, 0)
    }
}

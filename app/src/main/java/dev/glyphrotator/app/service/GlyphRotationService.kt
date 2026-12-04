package dev.glyphrotator.app.service

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.nothing.ketchum.Common
import dev.glyphrotator.app.R
import dev.glyphrotator.app.data.GifItem
import dev.glyphrotator.app.data.GifRepository
import dev.glyphrotator.app.glyph.GifAnimation
import dev.glyphrotator.app.glyph.GlyphGifPlayer
import dev.glyphrotator.app.glyph.GlyphMatrixController
import dev.glyphrotator.app.glyph.MatrixImageProcessor
import dev.glyphrotator.app.glyph.MediaFrameDecoder
import dev.glyphrotator.app.glyph.TextScrollRenderer
import dev.glyphrotator.app.ui.MainActivity
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service that keeps the Glyph Matrix alive with a looping GIF/image and swaps it
 * for another random one (never the same twice in a row) on a timer, and again whenever the
 * screen turns on or off. It does the same with the screen unlocked, locked or off.
 *
 * While the screen is off it holds a partial wake lock. Without it Android suspends the CPU
 * and the frame timers only fire when something wakes the phone, which looks like the
 * animation stuttering (short movement, pause, short movement).
 *
 * It steps aside while a notification animation is playing (so the two don't overlap) and
 * while GlyphMuseum is in the foreground. Registered as a `specialUse` foreground service so
 * Android's battery management doesn't kill it.
 */
class GlyphRotationService : Service() {

    private var repository: GifRepository? = null
    private var controller: GlyphMatrixController? = null
    private var player: GlyphGifPlayer? = null
    private var receiverRegistered = false
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var currentGifId: String? = null

    // One thread at background priority for the frame loop in "low-power CPU mode". Android
    // normally puts such threads on the efficient cores with a small share of the CPU, which is
    // plenty for pushing a 25x25 frame a few times a second.
    private val lowPowerDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            runnable.run()
        }, "glyph-frames-lowpower")
    }.asCoroutineDispatcher()

    // Concurrent on purpose: preloading writes from several coroutines at once while the
    // rotation reads from another.
    private val decodedAnimationCache = ConcurrentHashMap<String, GifAnimation>()

    // These are touched by broadcast receivers (main thread) and by background coroutines,
    // so they are @Volatile to make sure every thread sees the latest value.
    @Volatile private var isScreenOn = false
    @Volatile private var isExternalGlyphAppActive = false
    @Volatile private var isPreviewActive = false
    @Volatile private var isShowingCarousel = false
    @Volatile private var currentAnimates = true
    @Volatile private var currentMode: DisplayMode = DisplayMode.OFF
    @Volatile private var lastRotationAt = 0L

    private var wakeLock: PowerManager.WakeLock? = null
    private var rotationTimerJob: Job? = null
    private var previewJob: Job? = null
    private var notificationFlashJob: Job? = null

    private var lastKnownForegroundPackage: String? = null
    private var lastForegroundQueryEnd = 0L

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> {
                    isScreenOn = true
                    updateDisplay(forceNewGif = true)
                }
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenOn = false
                    // Redraw (with a new GIF) when the screen goes off so the Matrix can't be
                    // left on a stale frame.
                    updateDisplay(forceNewGif = true)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        // startForeground() must be called as soon as possible: a service started with
        // startForegroundService() that doesn't call it in time crashes the app, even if we
        // then decide to stop it because the device is unsupported.
        startForeground(NOTIFICATION_ID, buildNotification())

        if (!Common.is23112() && !Common.is25111p()) {
            Log.e(TAG, "This device is not a supported Nothing phone: stopping the service")
            stopSelf()
            return
        }

        val repo = GifRepository(applicationContext)
        val ctrl = GlyphMatrixController(applicationContext)
        repository = repo
        controller = ctrl
        ctrl.brightness = repo.brightnessValue
        ctrl.configureFrameCache(repo.frameCacheEnabled)
        player = GlyphGifPlayer(
            serviceScope,
            ctrl,
            minFrameIntervalMs = { repo.minFrameIntervalMs },
            loopContext = { if (repo.lowPowerCpu) lowPowerDispatcher else Dispatchers.Default }
        )

        ContextCompat.registerReceiver(
            this,
            screenStateReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true

        ctrl.connect {
            isScreenOn = getSystemService(PowerManager::class.java)?.isInteractive ?: true
            updateDisplay(forceNewGif = true)
            warmDecodedAnimationCache()
        }

        startScreenPolling()
        startExternalGlyphAppPolling()
        startRotationTimer()

        // When a notification arrives we step aside, and we have to come back on our own once
        // it is over: nothing tells us the system animation has finished.
        NotificationFlash.onChanged = {
            updateDisplay()
            notificationFlashJob?.cancel()
            notificationFlashJob = serviceScope.launch {
                // A second notification during the animation extends the window. Keep waiting
                // until the real end; waiting only for the first deadline used to leave the
                // display switched off until the screen was toggled.
                while (NotificationFlash.remainingMs() > 0L) {
                    delay(NotificationFlash.remainingMs())
                }
                updateDisplay(forceNewGif = true)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val repo = repository ?: return START_STICKY
        val ctrl = controller ?: return START_STICKY

        // A null intent means Android restarted the service after killing it (START_STICKY).
        // No screen broadcast arrived, so the real state has to be read again.
        if (intent == null) {
            syncScreenState(force = true)
            warmDecodedAnimationCache()
            return START_STICKY
        }

        when (intent.action) {
            ACTION_REFRESH -> {
                if (!ctrl.isConnected) ctrl.connect { syncScreenState(force = true) }
                warmDecodedAnimationCache()
                syncScreenState(force = true)
            }

            ACTION_NEXT -> {
                // "Next GIF": same as the timer firing now.
                if (ctrl.isConnected && currentMode == DisplayMode.CAROUSEL && !isPreviewActive) {
                    rotateToRandomDesign()
                }
            }

            ACTION_SETTINGS_CHANGED -> {
                ctrl.brightness = repo.brightnessValue
                ctrl.configureFrameCache(repo.frameCacheEnabled)
                startRotationTimer() // picks up a new interval right away
                val animation = currentGifId?.let { decodedAnimationCache[it] }
                if (animation != null && currentMode == DisplayMode.CAROUSEL && !isPreviewActive) {
                    // Repaint so a new brightness shows even on a still image.
                    player?.play(animation, player?.currentIndex ?: 0)
                }
            }

            ACTION_PREVIEW -> {
                val item = intent.getStringExtra(EXTRA_PREVIEW_ID)
                    ?.let { id -> repo.getAll().firstOrNull { it.id == id } }
                if (item != null) {
                    triggerPreview(
                        item,
                        intent.getLongExtra(EXTRA_PREVIEW_MS, PREVIEW_MS),
                        intent.getStringExtra(EXTRA_PREVIEW_MODE)
                            ?.let { name ->
                                runCatching { MatrixImageProcessor.RenderMode.valueOf(name) }.getOrNull()
                            }
                            ?: MatrixImageProcessor.RenderMode.LUMINANCE
                    )
                }
            }

            ACTION_LIST_CHANGED -> {
                val all = repo.getAll()
                decodedAnimationCache.keys.retainAll(all.map { it.id }.toSet())
                if (all.isEmpty()) {
                    stopSelf()
                } else {
                    warmDecodedAnimationCache()
                    // If what is on the Matrix was removed or switched off, move on.
                    if (repo.getEnabled().none { it.id == currentGifId } && ctrl.isConnected &&
                        currentMode == DisplayMode.CAROUSEL && !isPreviewActive
                    ) {
                        rotateToRandomDesign()
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        NotificationFlash.onChanged = null
        if (receiverRegistered) {
            unregisterReceiver(screenStateReceiver)
            receiverRegistered = false
        }
        notificationFlashJob?.cancel()
        previewJob?.cancel()
        rotationTimerJob?.cancel()
        releaseWakeLock()
        player?.stop()
        serviceScope.cancel()
        lowPowerDispatcher.close()
        controller?.release()
        super.onDestroy()
    }

    // =========================================================================================
    // Screen state
    // =========================================================================================

    /**
     * Safety net in case a screen broadcast gets lost (service started while the screen was
     * already off, process restarted by the system...). A slow poll is enough: every real
     * change also fires a broadcast.
     */
    private fun startScreenPolling() {
        serviceScope.launch {
            while (isActive) {
                delay(SCREEN_POLL_MS)
                syncScreenState()
            }
        }
    }

    private fun syncScreenState(force: Boolean = false) {
        val actuallyOn = getSystemService(PowerManager::class.java)?.isInteractive ?: return
        if (!force && actuallyOn == isScreenOn) return
        isScreenOn = actuallyOn
        updateDisplay(forceNewGif = true)
    }

    /**
     * Leaves the Matrix free while GlyphMuseum is in the foreground, so its designs can be
     * tried without us writing to the Matrix at the same time. Needs the "Usage access"
     * permission (it can't be requested at runtime, only the Settings screen can be opened).
     */
    private fun startExternalGlyphAppPolling() {
        if (!hasUsageAccess()) return
        val usageStatsManager = getSystemService(UsageStatsManager::class.java) ?: return
        serviceScope.launch {
            while (isActive) {
                // With the screen off no app is in the foreground, and every query goes to
                // the usage stats service, which isn't cheap.
                if (!isScreenOn) {
                    if (isExternalGlyphAppActive) {
                        isExternalGlyphAppActive = false
                        updateDisplay(forceNewGif = true)
                    }
                    delay(EXTERNAL_APP_POLL_IDLE_MS)
                    continue
                }

                val active = currentForegroundPackage(usageStatsManager) == GLYPH_MUSEUM_PACKAGE
                if (active != isExternalGlyphAppActive) {
                    isExternalGlyphAppActive = active
                    updateDisplay(forceNewGif = true)
                }
                delay(EXTERNAL_APP_POLL_ACTIVE_MS)
            }
        }
    }

    private fun hasUsageAccess(): Boolean {
        val appOps = getSystemService(AppOpsManager::class.java) ?: return false
        val mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * Which app is in the foreground right now.
     *
     * `queryEvents` only returns *changes*, not the current state, so the last package seen is
     * remembered and only replaced when a new event arrives.
     */
    private fun currentForegroundPackage(usageStatsManager: UsageStatsManager): String? {
        val end = System.currentTimeMillis()
        val begin = lastForegroundQueryEnd.takeIf { it > 0L } ?: (end - FOREGROUND_LOOKBACK_MS)
        lastForegroundQueryEnd = end

        val events = usageStatsManager.queryEvents(begin, end)
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> lastKnownForegroundPackage = event.packageName
                UsageEvents.Event.ACTIVITY_PAUSED ->
                    if (lastKnownForegroundPackage == event.packageName) lastKnownForegroundPackage = null
            }
        }
        return lastKnownForegroundPackage
    }

    // =========================================================================================
    // What to show
    // =========================================================================================

    /**
     * Synchronized: this is called from the main thread (broadcasts) and from background
     * coroutines (timers, polling). Two calls running at once could both start a design.
     */
    @Synchronized
    private fun updateDisplay(forceNewGif: Boolean = false) {
        val ctrl = controller ?: return
        if (!ctrl.isConnected) return

        val mode = DisplayDecider.decide(
            DisplayInputs(
                externalGlyphAppActive = isExternalGlyphAppActive,
                notificationFlashActive = NotificationFlash.isActive(),
                previewActive = isPreviewActive,
                rotationEnabled = repository?.isRotationEnabled != false
            )
        )
        currentMode = mode

        updateWakeLock()

        when (mode) {
            DisplayMode.OFF -> stopAndClear()
            DisplayMode.CAROUSEL -> {
                // A preview is already drawing itself: don't interrupt it halfway.
                if (isPreviewActive) return
                if (forceNewGif || !isShowingCarousel) rotateToRandomDesign()
            }
        }
    }

    private fun stopAndClear() {
        player?.stop()
        controller?.clear()
        isShowingCarousel = false
        previewJob?.cancel()
        isPreviewActive = false
    }

    /**
     * Every [GifRepository.rotationIntervalSec] seconds, swaps the GIF for another one while
     * the carousel is showing. The time is measured with elapsedRealtime, so time spent with
     * the CPU asleep still counts.
     */
    private fun startRotationTimer() {
        rotationTimerJob?.cancel()
        rotationTimerJob = serviceScope.launch {
            while (isActive) {
                val intervalMs = (repository?.rotationIntervalSec ?: 60) * 1000L
                val wait = intervalMs - (SystemClock.elapsedRealtime() - lastRotationAt)
                if (wait > 0) {
                    delay(wait)
                    continue
                }
                val canRotate = currentMode == DisplayMode.CAROUSEL &&
                    !isPreviewActive &&
                    controller?.isConnected == true &&
                    (repository?.getEnabled()?.size ?: 0) > 1
                if (canRotate) {
                    rotateToRandomDesign() // sets lastRotationAt
                } else {
                    lastRotationAt = SystemClock.elapsedRealtime()
                }
            }
        }
    }

    /**
     * Shows one specific design for a few seconds so it can be checked without waiting for the
     * rotation to pick it. It follows the same priorities as everything else (a notification
     * or GlyphMuseum in front still win).
     */
    private fun triggerPreview(
        item: GifItem,
        durationMs: Long = PREVIEW_MS,
        mode: MatrixImageProcessor.RenderMode = MatrixImageProcessor.RenderMode.LUMINANCE,
    ) {
        val ctrl = controller ?: return
        val gifPlayer = player ?: return

        previewJob?.cancel()
        isPreviewActive = true

        previewJob = serviceScope.launch {
            try {
                // With rotation off the service has just been started: the connection to the
                // Matrix takes a moment, and frames sent before it is ready are dropped
                // silently.
                if (!awaitMatrixReady(ctrl)) {
                    warnMatrixBusy()
                    isPreviewActive = false
                    return@launch
                }
                gifPlayer.play(decodeItem(item, ctrl.matrixSize, mode))
            } catch (e: Exception) {
                Log.e(TAG, "Preview failed for ${item.displayName}", e)
            }

            // The time counts from when something is visible, not from the request.
            delay(durationMs)
            isPreviewActive = false
            if (repository?.isRotationEnabled == false) {
                // A preview with rotation off is a one-off: leave everything as it was.
                synchronized(this@GlyphRotationService) { stopAndClear() }
                stopSelf()
            } else {
                updateDisplay(forceNewGif = true)
            }
        }
    }

    /**
     * Waits for the Matrix connection, up to [timeoutMs]. The SDK connects asynchronously, so
     * a freshly started service can't draw yet.
     */
    private suspend fun awaitMatrixReady(
        ctrl: GlyphMatrixController,
        timeoutMs: Long = MATRIX_READY_TIMEOUT_MS,
    ): Boolean {
        var waited = 0L
        while (!ctrl.isConnected && waited < timeoutMs) {
            // Retry every second instead of just waiting: the first attempt can end up with
            // no callback and then never arrives on its own.
            if (waited > 0 && waited % MATRIX_RECONNECT_EVERY_MS == 0L) ctrl.reconnect()
            delay(MATRIX_READY_POLL_MS)
            waited += MATRIX_READY_POLL_MS
        }
        return ctrl.isConnected
    }

    /**
     * Tells the user the Matrix couldn't be taken. It happens when another Glyph app holds it:
     * the SDK gives no error, it just never calls the connection callback.
     */
    private fun warnMatrixBusy() {
        Log.w(TAG, "The Matrix did not connect: another Glyph app probably has it")
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(
                applicationContext,
                R.string.toast_matrix_busy,
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    /**
     * Keeps the CPU awake only while something is actually animating with the screen off. A
     * still image is painted once and needs no wake lock.
     */
    private fun updateWakeLock() {
        if (currentMode == DisplayMode.CAROUSEL && !isScreenOn && currentAnimates) {
            acquireWakeLock()
        } else {
            releaseWakeLock()
        }
    }

    /** Starts an animation and adjusts the wake lock to whether it really animates. */
    private fun playAnimation(animation: GifAnimation) {
        currentAnimates = animation.frames.size > 1
        player?.play(animation)
        updateWakeLock()
    }

    @Synchronized
    @Suppress("WakelockTimeout")
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:glyph-carousel")
            .apply {
                setReferenceCounted(false)
                acquire()
            }
    }

    @Synchronized
    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        if (lock.isHeld) lock.release()
        wakeLock = null
    }

    /**
     * Picks a random GIF/image (never the previous one) from the list. Decoded frames are
     * cached in memory: the first time a GIF is shown it takes as long as decoding needs, and
     * after that it is instant.
     */
    private fun rotateToRandomDesign() {
        val repo = repository ?: return
        val ctrl = controller ?: return
        val gifPlayer = player ?: return
        val all = repo.getEnabled()
        if (all.isEmpty()) {
            // Everything is switched off: leave the Matrix dark.
            player?.stop()
            ctrl.clear()
            isShowingCarousel = false
            currentAnimates = false
            updateWakeLock()
            return
        }

        val next = if (all.size == 1) {
            all.first()
        } else {
            all.filter { it.id != currentGifId }.randomOrNull() ?: all.random()
        }
        currentGifId = next.id
        repo.setLastGifId(next.id)
        lastRotationAt = SystemClock.elapsedRealtime()
        isShowingCarousel = true

        val cached = decodedAnimationCache[next.id]
        if (cached != null) {
            playAnimation(cached)
            return
        }

        serviceScope.launch {
            try {
                val animation = decodeItem(next, ctrl.matrixSize)
                decodedAnimationCache[next.id] = animation
                // Only play it if it is still the chosen one and we are still supposed to be
                // drawing (a notification may have arrived while it was decoding).
                if (currentGifId == next.id && currentMode == DisplayMode.CAROUSEL && !isPreviewActive) {
                    playAnimation(animation)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Could not decode ${next.displayName}", e)
            }
        }
    }

    /**
     * Turns a list entry into frames: a scrolling text is drawn by the app, anything else is a
     * GIF/image file that gets decoded. Identical neighbouring frames are merged either way.
     */
    private suspend fun decodeItem(
        item: GifItem,
        size: Int,
        mode: MatrixImageProcessor.RenderMode = MatrixImageProcessor.RenderMode.LUMINANCE,
    ): GifAnimation {
        val text = item.text
        val animation = if (text != null) {
            withContext(Dispatchers.Default) {
                TextScrollRenderer.render(text.text, size, text.scale, text.speedPxPerSec)
            }
        } else {
            MediaFrameDecoder.decode(applicationContext, item.uri, size, mode)
        }
        return animation.withoutDuplicateFrames()
    }

    /** Preloads every GIF/image in parallel so rotating is instant. */
    private fun warmDecodedAnimationCache() {
        val repo = repository ?: return
        val ctrl = controller ?: return
        val pending = repo.getEnabled().filterNot { decodedAnimationCache.containsKey(it.id) }
        pending.forEach { item ->
            serviceScope.launch {
                try {
                    decodedAnimationCache[item.id] = decodeItem(item, ctrl.matrixSize)
                } catch (e: Exception) {
                    Log.e(TAG, "Could not preload ${item.displayName}", e)
                }
            }
        }
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)

        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val nextIntent = PendingIntent.getForegroundService(
            this,
            1,
            Intent(this, GlyphRotationService::class.java).setAction(ACTION_NEXT),
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(contentIntent)
            .addAction(R.drawable.ic_notification, getString(R.string.notification_action_next), nextIntent)
            .build()
    }

    companion object {
        private const val TAG = "GlyphRotationService"
        private const val CHANNEL_ID = "glyph_rotation_channel"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_LIST_CHANGED = "dev.glyphrotator.app.action.LIST_CHANGED"
        private const val ACTION_REFRESH = "dev.glyphrotator.app.action.REFRESH"
        private const val ACTION_PREVIEW = "dev.glyphrotator.app.action.PREVIEW"
        private const val ACTION_NEXT = "dev.glyphrotator.app.action.NEXT"
        private const val ACTION_SETTINGS_CHANGED = "dev.glyphrotator.app.action.SETTINGS_CHANGED"
        private const val EXTRA_PREVIEW_ID = "preview_id"
        private const val EXTRA_PREVIEW_MS = "preview_ms"
        private const val EXTRA_PREVIEW_MODE = "preview_mode"

        /** How long a preview stays on the Matrix. */
        private const val PREVIEW_MS = 15_000L

        /** Margin for the SDK to connect before drawing. */
        private const val MATRIX_READY_TIMEOUT_MS = 8_000L
        private const val MATRIX_READY_POLL_MS = 50L
        private const val MATRIX_RECONNECT_EVERY_MS = 1_000L

        /** Slow safety-net poll of the screen state. */
        private const val SCREEN_POLL_MS = 15_000L

        private const val EXTERNAL_APP_POLL_ACTIVE_MS = 1_500L
        private const val EXTERNAL_APP_POLL_IDLE_MS = 30_000L
        private const val FOREGROUND_LOOKBACK_MS = 60_000L
        private const val GLYPH_MUSEUM_PACKAGE = "com.pauwma.glyphmuseum"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, GlyphRotationService::class.java))
        }

        // Lint warns about "new instance" thinking of SAM listeners, but this is the normal
        // Android pattern: the Intent identifies the service by component, not by identity.
        @Suppress("ImplicitSamInstance")
        fun stop(context: Context) {
            context.stopService(Intent(context, GlyphRotationService::class.java))
        }

        /** Tells the service (if running) that the GIF list changed from the UI. */
        fun notifyListChanged(context: Context) {
            val intent = Intent(context, GlyphRotationService::class.java).setAction(ACTION_LIST_CHANGED)
            ContextCompat.startForegroundService(context, intent)
        }

        /**
         * Restarts the service if needed and makes it re-read the real state. Called when the
         * app is opened: if you are looking at the screen, the phone is on.
         */
        fun refresh(context: Context) {
            val intent = Intent(context, GlyphRotationService::class.java).setAction(ACTION_REFRESH)
            ContextCompat.startForegroundService(context, intent)
        }

        /** Tells the service (if running) that interval, brightness or frame rate changed. */
        fun settingsChanged(context: Context) {
            val intent = Intent(context, GlyphRotationService::class.java).setAction(ACTION_SETTINGS_CHANGED)
            ContextCompat.startForegroundService(context, intent)
        }

        /** Switches to another GIF right now, without waiting for the timer. */
        fun next(context: Context) {
            val intent = Intent(context, GlyphRotationService::class.java).setAction(ACTION_NEXT)
            ContextCompat.startForegroundService(context, intent)
        }

        /** Shows that design on the Matrix right now, for [durationMs]. */
        fun preview(
            context: Context,
            item: GifItem,
            durationMs: Long = PREVIEW_MS,
            mode: MatrixImageProcessor.RenderMode = MatrixImageProcessor.RenderMode.LUMINANCE,
        ) {
            val intent = Intent(context, GlyphRotationService::class.java)
                .setAction(ACTION_PREVIEW)
                .putExtra(EXTRA_PREVIEW_ID, item.id)
                .putExtra(EXTRA_PREVIEW_MS, durationMs)
                .putExtra(EXTRA_PREVIEW_MODE, mode.name)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}

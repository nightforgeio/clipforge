package com.clipforge.feature.recorder

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import kotlinx.coroutines.CoroutineStart
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.RecorderSettings
import com.clipforge.core.data.StorageLevel
import com.clipforge.core.data.StoragePolicy
import com.clipforge.core.ui.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Foreground service that owns a recording session (countdown -> record -> save). */
class RecordingService : Service(), OverlayController.Callbacks, ScreenRecorderEngine.Listener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private val clock = PauseClock()

    private var session: Job? = null
    private var ticker: Job? = null
    private var projection: MediaProjection? = null
    private var engine: ScreenRecorderEngine? = null
    private var writer: SegmentWriter? = null
    private var replay: ReplayRecorder? = null
    private var overlay: OverlayController? = null
    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null
    private var replayOnly = false
    private var stopping = false
    private val replaySaving = java.util.concurrent.atomic.AtomicBoolean(false)
    private var settings = RecorderSettings()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_START) {
            begin(intent)
            return START_NOT_STICKY
        }
        if (session == null) {
            // Stray pause/stop/marker actions with no active session must not leave an empty service alive.
            stopSelf()
            return START_NOT_STICKY
        }
        when (action) {
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
            ACTION_STOP -> stopSession(null)
            ACTION_MARKER -> onMarker()
            ACTION_SAVE_REPLAY -> onSaveReplay()
            ACTION_HIDE_CONTROLS -> setControlsHidden(true)
            ACTION_SHOW_CONTROLS -> setControlsHidden(false)
        }
        return START_NOT_STICKY
    }

    /* ---------------- start ---------------- */

    private fun begin(intent: Intent) {
        if (session != null) return
        settings = AppGraph.settings.current.recorder
        replayOnly = intent.getBooleanExtra(EXTRA_REPLAY_ONLY, false)
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_DATA, Intent::class.java) else intent.getParcelableExtra(EXTRA_DATA)
        val micGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        RecorderNotifications.ensureChannels(this)
        RecorderBus.reset()
        RecorderBus.update { it.copy(phase = Phase.COUNTDOWN, replayMode = replayOnly, replayWindowSec = replayWindow()) }
        try {
            var type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
            if (Build.VERSION.SDK_INT >= 30 && micGranted && (settings.micEnabled || settings.internalAudioEnabled)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            val camGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            if (Build.VERSION.SDK_INT >= 29 && settings.facecamEnabled && camGranted) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            ServiceCompat.startForeground(this, RecorderNotifications.ID_RECORDING, notification(), type)
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed", e)
            fail(Failure.UNKNOWN, e.message)
            return
        }
        val job = scope.launch(start = CoroutineStart.LAZY) { runSession(resultCode, data, micGranted) }
        session = job
        job.start()
    }

    private fun replayWindow() = if (replayOnly) settings.replaySec.coerceAtLeast(30) else settings.replaySec

    private suspend fun runSession(resultCode: Int, data: Intent?, micGranted: Boolean) {
        val s = settings
        if (resultCode != Activity.RESULT_OK || data == null) { fail(Failure.PROJECTION_FAILED); return }
        if (!replayOnly && !StoragePolicy.canStart(StoragePolicy.freeBytes(AppGraph.recordingsDir))) { fail(Failure.LOW_STORAGE); return }

        val canOverlay = Settings.canDrawOverlays(this)
        if (canOverlay) overlay = OverlayController(this, this, s.overlayPrivacy, s.autoFadeSec.coerceIn(0, 60) * 1_000L)
        else if (s.floatingButton || s.watermarkEnabled) setWarning(Warning.NO_OVERLAY_PERMISSION, true)
        if ((s.micEnabled || s.internalAudioEnabled) && !micGranted) setWarning(Warning.NO_AUDIO_PERMISSION, true)
        val camGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (s.facecamEnabled && (!camGranted || !canOverlay)) setWarning(Warning.FACE_CAM_UNAVAILABLE, true)
        if (s.facecamEnabled && canOverlay && camGranted) overlay?.showFacecam(s.facecamSize, s.facecamFront)

        var n = s.countdownSec
        while (n > 0) {
            RecorderBus.update { it.copy(phase = Phase.COUNTDOWN, countdown = n) }
            overlay?.showCountdown(n)
            refreshNotification()
            delay(1000)
            n--
        }
        if (s.countdownSec > 0) { overlay?.hideCountdown(); delay(250) } // let the number disappear before capture starts

        val setup = withContext(NonCancellable + Dispatchers.Default) { setupEngine(resultCode, data, micGranted) }
        if (setup != null) { fail(setup.first, setup.second); return }
        val eng = engine ?: return

        val canPause = !replayOnly
        if (s.floatingButton && !RecorderBus.state.value.controlsHidden) overlay?.showBubble(replay != null, canPause)
        overlay?.setPaused(false)
        if (s.watermarkEnabled) overlay?.showWatermark(s.watermarkText.ifBlank { getString(R.string.app_watermark_default) })
        registerThermal()
        RecorderBus.update { it.copy(phase = Phase.RECORDING, countdown = 0, planLabel = planLabel(eng.actualPlan)) }
        refreshNotification()
        startTicker()
    }

    /** Returns null on success or the failure to report. Runs off the main thread. */
    private fun setupEngine(resultCode: Int, data: Intent, micGranted: Boolean): Pair<Failure, String?>? =
        RecordingRecovery.duringSession { setupEngineLocked(resultCode, data, micGranted) }

    private fun setupEngineLocked(resultCode: Int, data: Intent, micGranted: Boolean): Pair<Failure, String?>? {
        val s = settings
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val proj = mpm.getMediaProjection(resultCode, data) ?: return Failure.PROJECTION_FAILED to null
            projection = proj
            val dev = DeviceProbe.deviceInfo(this)
            val plan = PlanBuilder.build(s, dev, DeviceProbe.encoderLimits())
            val wantInternal = s.internalAudioEnabled && Build.VERSION.SDK_INT >= 29
            if (s.internalAudioEnabled && !wantInternal) setWarning(Warning.INTERNAL_AUDIO_NOT_SUPPORTED, true)
            val audioPlan = AudioPlan(
                mic = s.micEnabled && micGranted, internal = wantInternal && micGranted,
                micGain = s.micVolumePct / 100f, internalGain = s.internalVolumePct / 100f, noiseSuppression = s.noiseReduction,
            )
            val eng = ScreenRecorderEngine(proj, plan, audioPlan, clock, this)
            // Publish before prepare/start so the catch below can always release partially acquired resources.
            engine = eng
            val prep = eng.prepare()
            if (audioPlan.mic && !prep.mic) setWarning(Warning.MIC_UNAVAILABLE, true)
            if (audioPlan.internal && !prep.internal) setWarning(Warning.INTERNAL_AUDIO_UNAVAILABLE, true)

            if (!replayOnly) {
                val base = "ClipForge_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
                val w = SegmentWriter(
                    AppGraph.recordingsDir, base, clock, s.autoSplitMinutes, prep.any,
                    onDropPressure = { onDropPressure() }, onError = { msg -> main.post { stopSession(Failure.WRITE_FAILED, msg) } },
                )
                writer = w
                eng.addSink(w); w.begin()
            }
            if (replayWindow() > 0) { replay = ReplayRecorder(replayWindow()).also { eng.addSink(it) } }
            eng.start()
            return null
        } catch (e: Exception) {
            Log.e(TAG, "engine setup failed", e)
            runCatching { writer?.finish() }; writer = null
            runCatching { engine?.stop() }; engine = null
            replay = null
            return (if (e is SecurityException) Failure.PROJECTION_FAILED else Failure.ENCODER_FAILED) to e.message
        }
    }

    private fun planLabel(p: RecordingPlan) = "${p.shortSide}p · ${p.fps} fps · ${"%.1f".format(Locale.US, p.videoBitrateKbps / 1000.0)} Mbps"

    /* ---------------- running ---------------- */

    private fun startTicker() {
        ticker = scope.launch {
            var tick = 0
            while (isActive) {
                delay(500)
                tick++
                val dropped = writer?.droppedSamples ?: 0
                RecorderBus.update {
                    it.copy(
                        elapsedMs = clock.recordedElapsedUs() / 1000, markers = writer?.markerCount ?: it.markers,
                        droppedSamples = dropped, replayBufferedSec = replay?.bufferedSeconds() ?: 0,
                    )
                }
                if (dropped > 0) setWarning(Warning.FRAMES_DROPPED, true)
                if (tick % 20 == 0 && !replayOnly) checkStorage()
                if (tick % 20 == 0) WidgetUpdater.update(this@RecordingService)
                val autoStopMs = settings.autoStopMinutes.toLong() * 60_000L
                if (!replayOnly && autoStopMs > 0L && clock.recordedElapsedUs() / 1000 >= autoStopMs) {
                    stopSession(null)
                    break
                }
            }
        }
    }

    private fun checkStorage() {
        val free = StoragePolicy.freeBytes(AppGraph.recordingsDir)
        when (StoragePolicy.level(free, settings.lowStorageWarnMb)) {
            StorageLevel.CRITICAL -> stopSession(Failure.STORAGE_FULL_STOP)
            StorageLevel.LOW -> setWarning(Warning.LOW_STORAGE, true)
            StorageLevel.OK -> setWarning(Warning.LOW_STORAGE, false)
        }
    }

    private fun onDropPressure() {
        val e = engine ?: return
        e.setBitrateKbps(ThermalPolicy.reducedBitrate(e.currentBitrateKbps))
        setWarning(Warning.BITRATE_REDUCED, true)
    }

    private fun registerThermal() {
        if (Build.VERSION.SDK_INT < 29 || !settings.thermalProtection) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val l = PowerManager.OnThermalStatusChangedListener { status -> main.post { onThermal(status) } }
        thermalListener = l
        pm.addThermalStatusListener(l)
    }

    private fun onThermal(status: Int) {
        when (ThermalPolicy.decide(status)) {
            ThermalAction.NONE -> setWarning(Warning.THERMAL_WARM, false)
            ThermalAction.WARN -> setWarning(Warning.THERMAL_WARM, true)
            ThermalAction.REDUCE_BITRATE -> { setWarning(Warning.THERMAL_WARM, true); onDropPressure() }
            ThermalAction.STOP -> stopSession(Failure.THERMAL_STOP)
        }
    }

    private fun setWarning(w: Warning, on: Boolean) = RecorderBus.update { it.copy(warnings = if (on) it.warnings + w else it.warnings - w) }

    private fun pause() {
        if (replayOnly || RecorderBus.state.value.phase != Phase.RECORDING) return
        engine?.pause()
        RecorderBus.update { it.copy(phase = Phase.PAUSED) }
        overlay?.setPaused(true)
        refreshNotification()
    }

    private fun resume() {
        if (replayOnly || RecorderBus.state.value.phase != Phase.PAUSED) return
        engine?.resume()
        RecorderBus.update { it.copy(phase = Phase.RECORDING) }
        overlay?.setPaused(false)
        refreshNotification()
    }

    override fun onTogglePause() { if (RecorderBus.state.value.phase == Phase.PAUSED) resume() else pause() }
    override fun onStop() = stopSession(null)

    override fun onMarker() {
        val w = writer ?: return
        if (RecorderBus.state.value.phase != Phase.RECORDING) return
        w.addMarker()
        RecorderBus.update { it.copy(markers = w.markerCount) }
        refreshNotification()
    }

    override fun onHideControls() { setControlsHidden(true) }
    override fun onFacecamFailure() { main.post { setWarning(Warning.FACE_CAM_UNAVAILABLE, true) } }

    private fun setControlsHidden(hidden: Boolean) {
        if (hidden) overlay?.hideBubble()
        else if (settings.floatingButton) {
            val overlayNow = overlay
            if (overlayNow != null && RecorderBus.state.value.phase in listOf(Phase.RECORDING, Phase.PAUSED)) {
                overlayNow.showBubble(replay != null, !replayOnly)
                overlayNow.setPaused(RecorderBus.state.value.phase == Phase.PAUSED)
            }
        }
        RecorderBus.update { it.copy(controlsHidden = hidden) }
        refreshNotification()
    }

    override fun onSaveReplay() {
        val r = replay ?: return
        if (!replaySaving.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            val f = uniqueReplayFile()
            val ok = try { r.saveTo(f) } catch (e: Exception) { Log.e(TAG, "replay save failed", e); f.delete(); false }
            replaySaving.set(false)
            if (ok) {
                RecorderBus.emit(RecorderEvent.ReplaySaved(f))
                RecorderNotifications.result(this@RecordingService, getString(R.string.notif_replay_saved), f.name)
            } else {
                RecorderBus.emit(RecorderEvent.ReplayNotReady)
                RecorderNotifications.result(this@RecordingService, getString(R.string.rec_replay_not_ready), "")
            }
        }
    }

    private fun uniqueReplayFile(): File {
        val dir = AppGraph.recordingsDir
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        var f = File(dir, "ClipForge_replay_$stamp.mp4")
        var n = 2
        while (f.exists()) f = File(dir, "ClipForge_replay_${stamp}_${n++}.mp4")
        return f
    }

    /* ---------------- engine callbacks ---------------- */

    override fun onFatalError(failure: Failure, detail: String?) { main.post { stopSession(failure, detail) } }
    override fun onProjectionStopped() { main.post { stopSession(null) } }
    override fun onAudioFailure() { main.post { setWarning(Warning.AUDIO_CAPTURE_STOPPED, true) } }

    /* ---------------- stop ---------------- */

    private fun fail(failure: Failure, detail: String? = null) {
        RecorderBus.emit(RecorderEvent.Failed(failure, detail))
        // Clean partial engine/writer state as well (previously only bus state was cleared).
        scope.launch {
            val partial = withContext(Dispatchers.IO) {
                runCatching { engine?.stop() }
                writer?.finish().orEmpty()
            }
            teardown(partial)
        }
    }

    private fun stopSession(failure: Failure?, detail: String? = null) {
        if (stopping) return
        stopping = true
        ticker?.cancel()
        RecorderBus.update { it.copy(phase = Phase.STOPPING) }
        refreshNotification()
        overlay?.release(); overlay = null
        val job = session
        scope.launch {
            job?.cancelAndJoin() // an in-flight engine setup is non-cancellable, so it finishes before teardown
            val markers = writer?.markerCount ?: 0
            val files = withContext(Dispatchers.IO) {
                runCatching { engine?.stop() }
                writer?.finish().orEmpty()
            }
            if (failure != null) RecorderBus.emit(RecorderEvent.Failed(failure, detail))
            if (files.isNotEmpty()) {
                RecorderBus.emit(RecorderEvent.Saved(files, markers))
                RecorderNotifications.result(this@RecordingService, getString(R.string.notif_saved), files.joinToString { it.name })
            }
            teardown(files)
        }
    }

    private fun teardown(@Suppress("UNUSED_PARAMETER") files: List<File>) {
        ticker?.cancel()
        unregisterThermal()
        overlay?.release(); overlay = null
        runCatching { projection?.stop() }
        projection = null; engine = null; writer = null; replay = null; session = null
        RecorderBus.reset()
        runCatching { WidgetUpdater.update(this, force = true) }
        stopping = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun unregisterThermal() {
        thermalListener?.let { l -> if (Build.VERSION.SDK_INT >= 29) runCatching { (getSystemService(Context.POWER_SERVICE) as PowerManager).removeThermalStatusListener(l) } }
        thermalListener = null
    }

    /* ---------------- notification ---------------- */

    private fun notification(): Notification =
        RecorderNotifications.recording(this, RecorderBus.state.value, !replayOnly, replay != null)

    private fun refreshNotification() {
        runCatching { WidgetUpdater.update(this) }
        try {
            (getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).notify(RecorderNotifications.ID_RECORDING, notification())
        } catch (_: SecurityException) { /* notifications blocked: recording continues */ }
    }

    override fun onDestroy() {
        ticker?.cancel()
        val e = engine; val w = writer; val proj = projection
        engine = null; writer = null; replay = null; projection = null; session = null
        overlay?.release(); overlay = null
        unregisterThermal()
        // Codec stop / muxer finish join worker threads; never block the main thread in onDestroy.
        if (e != null || w != null || proj != null) {
            AppGraph.appScope.launch(Dispatchers.IO) {
                runCatching { e?.stop() }
                runCatching { w?.finish() }
                runCatching { proj?.stop() }
            }
        }
        RecorderBus.reset()
        runCatching { WidgetUpdater.update(this, force = true) }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "RecordingService"
        const val ACTION_START = "com.clipforge.recorder.START"
        const val ACTION_PAUSE = "com.clipforge.recorder.PAUSE"
        const val ACTION_RESUME = "com.clipforge.recorder.RESUME"
        const val ACTION_STOP = "com.clipforge.recorder.STOP"
        const val ACTION_MARKER = "com.clipforge.recorder.MARKER"
        const val ACTION_SAVE_REPLAY = "com.clipforge.recorder.SAVE_REPLAY"
        const val ACTION_HIDE_CONTROLS = "com.clipforge.recorder.HIDE_CONTROLS"
        const val ACTION_SHOW_CONTROLS = "com.clipforge.recorder.SHOW_CONTROLS"
        const val EXTRA_CAPTURE_MODE = "capture_mode"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "projection_data"
        const val EXTRA_REPLAY_ONLY = "replay_only"
    }
}

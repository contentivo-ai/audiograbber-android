package ai.contentivo.audiograbber.service

import ai.contentivo.audiograbber.App
import ai.contentivo.audiograbber.Format
import ai.contentivo.audiograbber.GrabberState
import ai.contentivo.audiograbber.JobCancelled
import ai.contentivo.audiograbber.JobStatus
import ai.contentivo.audiograbber.Naming
import ai.contentivo.audiograbber.R
import ai.contentivo.audiograbber.RecordingStatus
import ai.contentivo.audiograbber.audio.CaptureFormat
import ai.contentivo.audiograbber.audio.M4aWriter
import ai.contentivo.audiograbber.audio.MediaFiles
import ai.contentivo.audiograbber.audio.Pcm
import ai.contentivo.audiograbber.audio.PcmDecoder
import ai.contentivo.audiograbber.audio.PlaybackCapture
import ai.contentivo.audiograbber.data.Recording
import ai.contentivo.audiograbber.data.Segment
import ai.contentivo.audiograbber.data.TranscriptState
import ai.contentivo.audiograbber.transcribe.Transcriber
import ai.contentivo.audiograbber.ui.MainActivity
import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * The background worker. It records what the phone is playing and runs transcriptions, and it
 * keeps going while the user is in another app.
 *
 * Android only lets long background work run inside a "foreground service", which must show a
 * notification and declare what kind of work it is doing. This service declares
 * `mediaProjection` while recording and `dataSync` while transcribing.
 *
 * Everything is driven by intents (see the companion object): record, stop, transcribe, cancel.
 * Fields without a thread note are only touched on the main thread.
 */
class GrabberService : Service() {

    private val app: App get() = application as App
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Transcriptions run one at a time: the speech model uses every core it is given. */
    private val transcribeLock = Mutex()
    private val cancelFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private val lastNotificationAt = AtomicLong(0)

    /** Set from any thread to end the capture loop. */
    @Volatile
    private var stopRequested = false

    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var isRecording = false
    private var recordingStartedAt = 0L
    private var activeJobs = 0
    private var foregroundTypes = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null) handle(intent)
        settle()
        return START_NOT_STICKY
    }

    private fun handle(intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID)
        when (intent.action) {
            ACTION_RECORD -> startRecording(intent)
            ACTION_STOP -> stopRequested = true
            ACTION_TRANSCRIBE -> {
                // This request arrives through startForegroundService, which requires the service
                // to show its notification promptly even if the request turns out to be a no-op.
                enterForeground(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                if (id != null) enqueue(id, intent.getStringExtra(EXTRA_LANGUAGE))
            }
            ACTION_CANCEL -> if (id != null) cancelFlags[id]?.set(true)
        }
    }

    override fun onDestroy() {
        stopRequested = true
        scope.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ recording

    private fun startRecording(intent: Intent) {
        if (isRecording) return
        val permission = IntentCompat.getParcelableExtra(intent, EXTRA_DATA, Intent::class.java)
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)

        isRecording = true
        recordingStartedAt = System.currentTimeMillis()
        // Android requires the mediaProjection foreground service to be running before the
        // capture permission is redeemed.
        if (permission == null || !enterForeground()) {
            isRecording = false
            GrabberState.message.value = "Couldn't start recording"
            return
        }

        var record: AudioRecord? = null
        var uri: Uri? = null
        try {
            val granted = getSystemService(MediaProjectionManager::class.java).getMediaProjection(resultCode, permission)
                ?: throw IOException("the capture permission was not granted")
            projection = granted
            val callback = object : MediaProjection.Callback() {
                // Android ends the capture itself when the user revokes it or, on newer versions,
                // locks the phone. Treat that as "stop and save".
                override fun onStop() {
                    stopRequested = true
                }
            }
            projectionCallback = callback
            granted.registerCallback(callback, main)

            val recorder = PlaybackCapture.create(granted)
            record = recorder
            val fileName = Naming.fileName(recordingStartedAt)
            val target = MediaFiles.createPending(contentResolver, fileName)
            uri = target

            stopRequested = false
            GrabberState.recording.value = RecordingStatus(SystemClock.elapsedRealtime(), 0f, false)
            val startedAt = recordingStartedAt
            thread(name = "audiograbber-capture") { capture(recorder, target, fileName, startedAt) }
        } catch (e: Exception) {
            Log.e(TAG, "Could not start recording", e)
            record?.release()
            uri?.let { MediaFiles.delete(contentResolver, it) }
            endProjection()
            isRecording = false
            GrabberState.recording.value = null
            GrabberState.message.value = "Couldn't start recording: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /** Runs on its own thread: reads audio, shows the level, and writes the file until stopped. */
    private fun capture(record: AudioRecord, uri: Uri, fileName: String, startedAt: Long) {
        var frames = 0L
        var heardSound = false
        var saved = false
        var error: String? = null
        try {
            val descriptor = contentResolver.openFileDescriptor(uri, "rw") ?: throw IOException("could not open the audio file")
            descriptor.use { pfd ->
                val writer = M4aWriter(pfd.fileDescriptor, CaptureFormat.SAMPLE_RATE, CaptureFormat.CHANNELS, CaptureFormat.BIT_RATE)
                try {
                    record.startRecording()
                    val buffer = ByteArray(CaptureFormat.READ_BYTES)
                    var silentFrames = 0L
                    var lastUpdate = 0L
                    while (!stopRequested) {
                        val read = record.read(buffer, 0, buffer.size)
                        if (read < 0) throw IOException("audio capture stopped unexpectedly (code $read)")
                        if (read == 0) continue

                        val peak = Pcm.peak(buffer, read)
                        writer.write(buffer, read)
                        val got = read / CaptureFormat.FRAME_BYTES
                        frames += got
                        if (peak >= SILENCE_PEAK) {
                            heardSound = true
                            silentFrames = 0
                        } else {
                            silentFrames += got
                        }

                        val now = SystemClock.elapsedRealtime()
                        if (now - lastUpdate >= UI_UPDATE_MS) {
                            lastUpdate = now
                            val silent = silentFrames >= CaptureFormat.SAMPLE_RATE * SILENCE_NOTICE_SECONDS
                            GrabberState.recording.update { it?.copy(level = Pcm.level(peak), silent = silent) }
                        }
                    }
                } finally {
                    saved = writer.finish()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Recording failed", e)
            error = e.message ?: e.javaClass.simpleName
        } finally {
            runCatching { record.stop() }
            record.release()
        }
        val ok = saved && error == null
        main.post { onRecordingFinished(uri, fileName, startedAt, frames, heardSound, ok, error) }
    }

    private fun onRecordingFinished(
        uri: Uri,
        fileName: String,
        startedAt: Long,
        frames: Long,
        heardSound: Boolean,
        ok: Boolean,
        error: String?,
    ) {
        endProjection()
        isRecording = false
        GrabberState.recording.value = null

        val durationMs = frames * 1000 / CaptureFormat.SAMPLE_RATE
        when {
            !ok -> {
                MediaFiles.delete(contentResolver, uri)
                GrabberState.message.value = "Recording failed: ${error ?: "the file could not be saved"}"
            }
            durationMs < MIN_KEEP_MS -> {
                MediaFiles.delete(contentResolver, uri)
                GrabberState.message.value = "Under 3 seconds, so it wasn't kept"
            }
            else -> try {
                val size = MediaFiles.publish(contentResolver, uri)
                val recording = Recording(
                    id = UUID.randomUUID().toString(),
                    title = Format.defaultTitle(startedAt),
                    fileName = fileName,
                    uri = uri.toString(),
                    startedAt = startedAt,
                    durationMs = durationMs,
                    sizeBytes = size,
                )
                app.store.save(recording)
                if (!heardSound) {
                    GrabberState.message.value = "Saved, but it was silent throughout. The app that was playing may block capture."
                } else {
                    GrabberState.message.value = "Saved ${recording.title}"
                    if (app.settings.data.value.autoTranscribe) enqueue(recording.id, null)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Could not save the recording", e)
                MediaFiles.delete(contentResolver, uri)
                GrabberState.message.value = "Recording failed: ${e.message ?: "the file could not be saved"}"
            }
        }
        settle()
    }

    private fun endProjection() {
        val active = projection ?: return
        projectionCallback?.let { runCatching { active.unregisterCallback(it) } }
        runCatching { active.stop() }
        projection = null
        projectionCallback = null
    }

    // ------------------------------------------------------------------ transcription

    private fun enqueue(id: String, languageOverride: String?) {
        val recording = app.store.get(id) ?: return
        if (cancelFlags.containsKey(id)) return // already waiting or running

        val cancel = AtomicBoolean(false)
        cancelFlags[id] = cancel
        activeJobs++
        setJob(id, JobStatus("Waiting", null))
        if (!enterForeground()) {
            // Android refused background work (it can when the app is not on screen).
            cancelFlags.remove(id)
            activeJobs--
            GrabberState.jobs.update { it - id }
            GrabberState.message.value = "Open AudioGrabber and tap Transcribe to get the transcript"
            return
        }

        scope.launch {
            val outcome = runCatching {
                transcribeLock.withLock { transcribe(recording, languageOverride, cancel) }
            }
            main.post { onTranscribed(id, outcome) }
        }
    }

    private class Transcript(val segments: List<Segment>, val language: String, val modelId: String)

    /** Runs on a background thread. Downloads the model if needed, then decodes and transcribes. */
    private fun transcribe(recording: Recording, languageOverride: String?, cancel: AtomicBoolean): Transcript {
        if (cancel.get()) throw JobCancelled()
        val settings = app.settings.data.value
        val model = app.catalog.model(settings.modelId)
        val language = languageOverride ?: settings.language

        val files = app.models.ensure(app.catalog.vadUrl, model, isCancelled = { cancel.get() }) { label, fraction ->
            setJob(recording.id, JobStatus(label, fraction))
        }

        setJob(recording.id, JobStatus("Loading speech model", null))
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        val segments = ArrayList<Segment>()
        return Transcriber(files, language, threads).use { transcriber ->
            var lastPercent = -1
            PcmDecoder.decode(this, Uri.parse(recording.uri), isCancelled = { cancel.get() }) { samples, fraction ->
                transcriber.accept(samples) { segments.add(it) }
                val percent = fraction?.let { (it * 100).toInt() } ?: 0
                if (percent != lastPercent) {
                    lastPercent = percent
                    setJob(recording.id, JobStatus("Transcribing", fraction))
                }
            }
            transcriber.finish { segments.add(it) }
            Transcript(segments, transcriber.detectedLanguage.ifEmpty { language }, model.id)
        }
    }

    private fun onTranscribed(id: String, outcome: Result<Transcript>) {
        cancelFlags.remove(id)
        activeJobs--
        GrabberState.jobs.update { it - id }

        val recording = app.store.get(id) // null when it was deleted meanwhile
        if (recording != null) {
            val failure = outcome.exceptionOrNull()
            val transcript = outcome.getOrNull()
            try {
                when {
                    transcript != null -> {
                        app.store.save(
                            recording.copy(
                                state = TranscriptState.DONE,
                                segments = transcript.segments,
                                language = transcript.language,
                                modelId = transcript.modelId,
                                error = "",
                            )
                        )
                        GrabberState.message.value = if (transcript.segments.isEmpty()) {
                            "No speech found in ${recording.title}"
                        } else {
                            "Transcript ready: ${recording.title}"
                        }
                    }
                    failure is JobCancelled || failure is kotlinx.coroutines.CancellationException -> {
                        GrabberState.message.value = "Transcription cancelled"
                    }
                    else -> {
                        Log.e(TAG, "Transcription failed", failure)
                        val reason = failure?.message ?: failure?.javaClass?.simpleName ?: "unknown error"
                        app.store.save(recording.copy(state = TranscriptState.FAILED, error = reason))
                        GrabberState.message.value = "Transcription failed: $reason"
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Could not save the transcript", e)
                GrabberState.message.value = "Could not save the transcript: ${e.message}"
            }
        }
        settle()
    }

    /** Safe to call from any thread. */
    private fun setJob(id: String, status: JobStatus) {
        GrabberState.jobs.update { it + (id to status) }
        val now = SystemClock.elapsedRealtime()
        val last = lastNotificationAt.get()
        if (now - last >= NOTIFICATION_UPDATE_MS && lastNotificationAt.compareAndSet(last, now)) {
            main.post {
                if (foregroundTypes != 0) {
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
                }
            }
        }
    }

    // ------------------------------------------------------------------ foreground state

    /**
     * Shows the notification and tells Android which kinds of work are running.
     * Returns false when Android refuses.
     */
    private fun enterForeground(extraTypes: Int = 0): Boolean {
        var types = extraTypes
        if (isRecording) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (activeJobs > 0) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        if (types == foregroundTypes) return true
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), types)
            foregroundTypes = types
            true
        } catch (e: Exception) {
            Log.e(TAG, "Android refused the foreground service", e)
            false
        }
    }

    /** Brings the notification in line with the work left, and shuts down when there is none. */
    private fun settle() {
        if (isRecording || activeJobs > 0) {
            enterForeground()
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
        } else {
            foregroundTypes = 0
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        RecordTile.refresh(this)
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, App.NOTIFICATION_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_record)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        val job = GrabberState.jobs.value.values.firstOrNull()
        when {
            isRecording -> {
                val stop = PendingIntent.getService(this, 1, stopIntent(this), PendingIntent.FLAG_IMMUTABLE)
                builder.setContentTitle("Recording phone audio")
                    .setUsesChronometer(true)
                    .setWhen(recordingStartedAt)
                    .setShowWhen(true)
                    .addAction(0, "Stop", stop)
                if (job != null) builder.setContentText(job.label)
            }
            job != null -> {
                builder.setContentTitle(job.label)
                val fraction = job.fraction
                if (fraction == null) builder.setProgress(0, 0, true) else builder.setProgress(100, (fraction * 100).toInt(), false)
            }
            else -> builder.setContentTitle(getString(R.string.app_name))
        }
        return builder.build()
    }

    companion object {
        private const val TAG = "GrabberService"
        private const val NOTIFICATION_ID = 1

        private const val ACTION_RECORD = "ai.contentivo.audiograbber.RECORD"
        private const val ACTION_STOP = "ai.contentivo.audiograbber.STOP"
        private const val ACTION_TRANSCRIBE = "ai.contentivo.audiograbber.TRANSCRIBE"
        private const val ACTION_CANCEL = "ai.contentivo.audiograbber.CANCEL"
        private const val EXTRA_RESULT_CODE = "resultCode"
        private const val EXTRA_DATA = "data"
        private const val EXTRA_ID = "id"
        private const val EXTRA_LANGUAGE = "language"

        /** Peaks below this (about -60 dB) count as silence. */
        private const val SILENCE_PEAK = 32
        private const val SILENCE_NOTICE_SECONDS = 5
        private const val MIN_KEEP_MS = 3_000L
        private const val UI_UPDATE_MS = 100L
        private const val NOTIFICATION_UPDATE_MS = 1_000L

        /** Start recording. [permission] is the result of Android's capture prompt. Send with startForegroundService. */
        fun recordIntent(context: Context, resultCode: Int, permission: Intent): Intent =
            Intent(context, GrabberService::class.java).setAction(ACTION_RECORD)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_DATA, permission)

        /** Stop and save the current recording. Send with startService. */
        fun stopIntent(context: Context): Intent =
            Intent(context, GrabberService::class.java).setAction(ACTION_STOP)

        /** Transcribe a recording; [language] overrides the setting for this run. Send with startForegroundService. */
        fun transcribeIntent(context: Context, id: String, language: String? = null): Intent =
            Intent(context, GrabberService::class.java).setAction(ACTION_TRANSCRIBE)
                .putExtra(EXTRA_ID, id)
                .putExtra(EXTRA_LANGUAGE, language)

        /** Cancel a waiting or running transcription. Send with startService. */
        fun cancelIntent(context: Context, id: String): Intent =
            Intent(context, GrabberService::class.java).setAction(ACTION_CANCEL)
                .putExtra(EXTRA_ID, id)
    }
}

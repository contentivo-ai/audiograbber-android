package ai.contentivo.audiograbber

import ai.contentivo.audiograbber.data.ModelCatalog
import ai.contentivo.audiograbber.data.ModelStore
import ai.contentivo.audiograbber.data.RecordingStore
import ai.contentivo.audiograbber.data.Settings
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/** Created once when the app process starts. Holds the objects every screen and the service share. */
class App : Application() {

    lateinit var catalog: ModelCatalog
        private set
    lateinit var settings: Settings
        private set
    lateinit var store: RecordingStore
        private set
    lateinit var models: ModelStore
        private set

    override fun onCreate() {
        super.onCreate()
        catalog = ModelCatalog.fromAssets(this)
        settings = Settings(this, catalog)
        store = RecordingStore(File(filesDir, "recordings"))
        models = ModelStore(File(filesDir, "models"))

        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL,
            getString(R.string.channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val NOTIFICATION_CHANNEL = "status"
    }
}

/** What the recorder is doing right now. Null in [GrabberState.recording] means "not recording". */
data class RecordingStatus(
    /** Clock reading (SystemClock.elapsedRealtime) when the recording began, for the timer. */
    val startedElapsedMs: Long,
    /** Loudness of the latest audio, 0..1, for the meter. */
    val level: Float,
    /** True when nothing audible has arrived for a few seconds. */
    val silent: Boolean,
)

/** Progress of one transcription. [fraction] is null while the length of the step is unknown. */
data class JobStatus(val label: String, val fraction: Float?)

/**
 * Live state shared between the background service (which writes it) and the screens and
 * quick-settings tile (which read it). It lives in memory only and resets when the app restarts.
 */
object GrabberState {
    val recording = MutableStateFlow<RecordingStatus?>(null)

    /** Recording id to progress, for every transcription that is waiting or running. */
    val jobs = MutableStateFlow<Map<String, JobStatus>>(emptyMap())

    /** The latest one-line result, such as "Saved ..." or an error. */
    val message = MutableStateFlow<String?>(null)
}

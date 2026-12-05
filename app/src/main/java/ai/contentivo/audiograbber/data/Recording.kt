package ai.contentivo.audiograbber.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Whether a recording has a transcript. "Running" is not stored: see GrabberState.jobs. */
enum class TranscriptState { NONE, DONE, FAILED }

/** One stretch of speech: when it starts and what was said. */
data class Segment(val startMs: Long, val text: String)

/** Everything the app remembers about one recording. The audio itself lives in Music/AudioGrabber. */
data class Recording(
    val id: String,
    val title: String,
    val fileName: String,
    val uri: String,
    val startedAt: Long,
    val durationMs: Long,
    val sizeBytes: Long,
    val state: TranscriptState = TranscriptState.NONE,
    val language: String = "",
    val modelId: String = "",
    val error: String = "",
    val segments: List<Segment> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("fileName", fileName)
        put("uri", uri)
        put("startedAt", startedAt)
        put("durationMs", durationMs)
        put("sizeBytes", sizeBytes)
        put("state", state.name)
        put("language", language)
        put("modelId", modelId)
        put("error", error)
        put("segments", JSONArray().apply {
            for (segment in segments) {
                put(JSONObject().put("startMs", segment.startMs).put("text", segment.text))
            }
        })
    }

    companion object {
        fun fromJson(json: JSONObject): Recording {
            val array = json.optJSONArray("segments") ?: JSONArray()
            val segments = (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                Segment(item.getLong("startMs"), item.getString("text"))
            }
            return Recording(
                id = json.getString("id"),
                title = json.getString("title"),
                fileName = json.getString("fileName"),
                uri = json.getString("uri"),
                startedAt = json.getLong("startedAt"),
                durationMs = json.getLong("durationMs"),
                sizeBytes = json.getLong("sizeBytes"),
                state = runCatching { TranscriptState.valueOf(json.optString("state")) }.getOrDefault(TranscriptState.NONE),
                language = json.optString("language"),
                modelId = json.optString("modelId"),
                error = json.optString("error"),
                segments = segments,
            )
        }
    }
}

/**
 * The app's list of recordings: one small JSON file per recording in private storage.
 * [recordings] always holds the current list, newest first, so screens can simply observe it.
 */
class RecordingStore(private val directory: File) {

    private val lock = Any()
    private val state = MutableStateFlow<List<Recording>>(emptyList())
    val recordings: StateFlow<List<Recording>> = state.asStateFlow()

    init {
        directory.mkdirs()
        state.value = directory.listFiles { file -> file.name.endsWith(".json") }
            .orEmpty()
            .mapNotNull { file -> runCatching { Recording.fromJson(JSONObject(file.readText())) }.getOrNull() }
            .sortedByDescending { it.startedAt }
    }

    fun get(id: String): Recording? = state.value.firstOrNull { it.id == id }

    /** Adds a recording or replaces the one with the same id. */
    fun save(recording: Recording) = synchronized(lock) {
        val target = fileFor(recording.id)
        val partial = File(directory, target.name + ".tmp")
        partial.writeText(recording.toJson().toString())
        if (!partial.renameTo(target)) {
            partial.delete()
            throw java.io.IOException("Could not save the recording details")
        }
        state.value = (state.value.filter { it.id != recording.id } + recording).sortedByDescending { it.startedAt }
    }

    fun delete(id: String) = synchronized(lock) {
        fileFor(id).delete()
        state.value = state.value.filter { it.id != id }
    }

    private fun fileFor(id: String) = File(directory, "$id.json")
}

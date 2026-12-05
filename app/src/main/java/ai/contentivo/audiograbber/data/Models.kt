package ai.contentivo.audiograbber.data

import ai.contentivo.audiograbber.JobCancelled
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** One speech model the user can choose, and where its three files are downloaded from. */
data class ModelSpec(
    val id: String,
    val label: String,
    val description: String,
    val encoderUrl: String,
    val decoderUrl: String,
    val tokensUrl: String,
)

data class LanguageOption(val code: String, val label: String)

/**
 * The speech models and languages on offer, read from `assets/models.json`.
 * Changing a download address or adding a language is an edit to that file, not to code.
 */
class ModelCatalog(
    val vadUrl: String,
    val defaultModelId: String,
    val defaultLanguage: String,
    val models: List<ModelSpec>,
    val languages: List<LanguageOption>,
) {
    /** The model with this id, or the default when the id is unknown (for example after an update). */
    fun model(id: String): ModelSpec =
        models.firstOrNull { it.id == id } ?: models.first { it.id == defaultModelId }

    companion object {
        fun parse(text: String): ModelCatalog {
            val json = JSONObject(text)
            val modelArray = json.getJSONArray("models")
            val models = (0 until modelArray.length()).map { index ->
                val item = modelArray.getJSONObject(index)
                ModelSpec(
                    id = item.getString("id"),
                    label = item.getString("label"),
                    description = item.getString("description"),
                    encoderUrl = item.getString("encoderUrl"),
                    decoderUrl = item.getString("decoderUrl"),
                    tokensUrl = item.getString("tokensUrl"),
                )
            }
            val languageArray = json.getJSONArray("languages")
            val languages = (0 until languageArray.length()).map { index ->
                val item = languageArray.getJSONObject(index)
                LanguageOption(item.getString("code"), item.getString("label"))
            }
            val defaultModel = json.getString("defaultModel")
            require(models.any { it.id == defaultModel }) { "models.json: defaultModel '$defaultModel' is not in models" }
            return ModelCatalog(json.getString("vadUrl"), defaultModel, json.getString("defaultLanguage"), models, languages)
        }

        fun fromAssets(context: Context): ModelCatalog =
            parse(context.assets.open("models.json").bufferedReader().use { it.readText() })
    }
}

/** The four files one transcription needs, once they are on the phone. */
class ModelFiles(val vad: File, val encoder: File, val decoder: File, val tokens: File)

/** Downloads speech-model files on first use and keeps them in the app's private storage. */
class ModelStore(private val root: File) {

    /**
     * Returns the files for [model], downloading whichever are missing.
     * [onProgress] gets a short label and how far the current file is (0..1).
     */
    fun ensure(
        vadUrl: String,
        model: ModelSpec,
        isCancelled: () -> Boolean,
        onProgress: (label: String, fraction: Float?) -> Unit,
    ): ModelFiles {
        val directory = File(root, model.id).apply { mkdirs() }
        val files = ModelFiles(
            vad = File(root, "silero_vad.onnx"),
            encoder = File(directory, "encoder.onnx"),
            decoder = File(directory, "decoder.onnx"),
            tokens = File(directory, "tokens.txt"),
        )
        val missing = listOf(
            vadUrl to files.vad,
            model.encoderUrl to files.encoder,
            model.decoderUrl to files.decoder,
            model.tokensUrl to files.tokens,
        ).filter { (_, file) -> !file.isFile }

        missing.forEachIndexed { index, (url, file) ->
            val label = "Downloading speech model (${index + 1} of ${missing.size})"
            onProgress(label, null)
            download(url, file, isCancelled) { fraction -> onProgress(label, fraction) }
        }
        return files
    }

    private fun download(url: String, target: File, isCancelled: () -> Boolean, onFraction: (Float) -> Unit) {
        val partial = File(target.parentFile, target.name + ".part")
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            instanceFollowRedirects = true
        }
        try {
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) throw IOException("Speech model download failed (HTTP $status)")
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var lastPercent = -1
                    while (true) {
                        if (isCancelled()) throw JobCancelled()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (total > 0) {
                            val percent = (done * 100 / total).toInt()
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onFraction(percent / 100f)
                            }
                        }
                    }
                }
            }
            if (total > 0 && partial.length() != total) throw IOException("Speech model download was incomplete")
            if (!partial.renameTo(target)) throw IOException("Could not store the speech model")
        } catch (e: java.net.UnknownHostException) {
            throw IOException("No internet connection for the one-time speech model download")
        } finally {
            connection.disconnect()
            partial.delete()
        }
    }
}

data class SettingsData(val modelId: String, val language: String, val autoTranscribe: Boolean)

/** The user's choices, kept across restarts. [data] always holds the current values. */
class Settings(context: Context, catalog: ModelCatalog) {

    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(
        SettingsData(
            modelId = catalog.model(prefs.getString(KEY_MODEL, null) ?: catalog.defaultModelId).id,
            language = prefs.getString(KEY_LANGUAGE, null) ?: catalog.defaultLanguage,
            autoTranscribe = prefs.getBoolean(KEY_AUTO, true),
        )
    )
    val data: StateFlow<SettingsData> = state.asStateFlow()

    fun update(change: (SettingsData) -> SettingsData) {
        val next = change(state.value)
        prefs.edit()
            .putString(KEY_MODEL, next.modelId)
            .putString(KEY_LANGUAGE, next.language)
            .putBoolean(KEY_AUTO, next.autoTranscribe)
            .apply()
        state.value = next
    }

    private companion object {
        const val KEY_MODEL = "modelId"
        const val KEY_LANGUAGE = "language"
        const val KEY_AUTO = "autoTranscribe"
    }
}

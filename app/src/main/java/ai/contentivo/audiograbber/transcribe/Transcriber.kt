package ai.contentivo.audiograbber.transcribe

import ai.contentivo.audiograbber.data.ModelFiles
import ai.contentivo.audiograbber.data.Segment
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.Closeable

/**
 * Turns a stream of 16 kHz mono audio into timestamped text, entirely on the phone.
 *
 * Whisper can only read about 30 seconds at a time, so a voice-activity detector (VAD) first cuts
 * the audio into stretches of speech. Each stretch is then transcribed on its own, which also
 * gives every piece of text a start time and skips music and silence.
 *
 * Feed audio with [accept], call [finish] at the end, then [close].
 */
class Transcriber(files: ModelFiles, language: String, threads: Int) : Closeable {

    /** The language Whisper reported, when it was asked to detect it. */
    var detectedLanguage: String = ""
        private set

    private val vad: Vad = Vad(
        config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = files.vad.absolutePath,
                threshold = 0.5f,
                minSilenceDuration = 0.4f,
                minSpeechDuration = 0.25f,
                windowSize = WINDOW,
                maxSpeechDuration = 20f,
            ),
            sampleRate = SAMPLE_RATE,
            numThreads = 1,
            provider = "cpu",
        ),
    )
    private val recognizer: OfflineRecognizer
    private var pending = FloatArray(0)

    init {
        recognizer = try {
            OfflineRecognizer(
                config = OfflineRecognizerConfig(
                    modelConfig = OfflineModelConfig(
                        whisper = OfflineWhisperModelConfig(
                            encoder = files.encoder.absolutePath,
                            decoder = files.decoder.absolutePath,
                            language = language, // empty means "detect it"
                            task = "transcribe",
                        ),
                        tokens = files.tokens.absolutePath,
                        numThreads = threads,
                        provider = "cpu",
                        modelType = "whisper",
                    ),
                ),
            )
        } catch (e: Throwable) {
            vad.release()
            throw e
        }
    }

    /** Adds audio. [onSegment] is called for each stretch of speech that completes. */
    fun accept(samples: FloatArray, onSegment: (Segment) -> Unit) {
        val all = if (pending.isEmpty()) samples else pending + samples
        var offset = 0
        while (all.size - offset >= WINDOW) {
            vad.acceptWaveform(all.copyOfRange(offset, offset + WINDOW))
            offset += WINDOW
            drain(onSegment)
        }
        pending = all.copyOfRange(offset, all.size)
    }

    /** Transcribes whatever speech is still buffered once the audio has ended. */
    fun finish(onSegment: (Segment) -> Unit) {
        if (pending.isNotEmpty()) {
            vad.acceptWaveform(pending.copyOf(WINDOW)) // pads the last partial window with silence
            pending = FloatArray(0)
        }
        vad.flush()
        drain(onSegment)
    }

    override fun close() {
        vad.release()
        recognizer.release()
    }

    private fun drain(onSegment: (Segment) -> Unit) {
        while (!vad.empty()) {
            val speech = vad.front()
            vad.pop()
            val text = recognize(speech.samples)
            if (text.isNotEmpty()) onSegment(Segment(speech.start * 1000L / SAMPLE_RATE, text))
        }
    }

    private fun recognize(samples: FloatArray): String {
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            recognizer.decode(stream)
            val result = recognizer.getResult(stream)
            if (detectedLanguage.isEmpty()) {
                detectedLanguage = result.lang.removePrefix("<|").removeSuffix("|>")
            }
            return result.text.trim()
        } finally {
            stream.release()
        }
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val WINDOW = 512 // samples per VAD step, fixed by the Silero model
    }
}

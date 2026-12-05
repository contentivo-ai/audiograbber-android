package ai.contentivo.audiograbber.audio

import ai.contentivo.audiograbber.JobCancelled
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.IOException
import java.nio.ByteOrder

/** Reads a saved recording back as 16 kHz mono audio for the speech model. */
object PcmDecoder {

    private const val TIMEOUT_US = 10_000L

    /**
     * Decodes [uri] from start to end. [onSamples] receives each block of 16 kHz mono audio and
     * how far through the file it is (0..1, or null when the length is unknown).
     * Throws [JobCancelled] as soon as [isCancelled] returns true.
     */
    fun decode(
        context: Context,
        uri: Uri,
        isCancelled: () -> Boolean,
        onSamples: (samples: FloatArray, fraction: Float?) -> Unit,
    ) {
        val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IOException("The audio file is missing")
        descriptor.use { pfd ->
            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            try {
                extractor.setDataSource(pfd.fileDescriptor)
                val track = (0 until extractor.trackCount).firstOrNull { index ->
                    extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                } ?: throw IOException("The file has no audio track")
                extractor.selectTrack(track)

                val format = extractor.getTrackFormat(track)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: throw IOException("Unknown audio format")
                val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
                var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

                val decoder = MediaCodec.createDecoderByType(mime)
                codec = decoder
                decoder.configure(format, null, null, 0)
                decoder.start()

                val info = MediaCodec.BufferInfo()
                var resampler: MonoResampler? = null
                var shorts = ShortArray(0)
                var inputDone = false

                while (true) {
                    if (isCancelled()) throw JobCancelled()

                    if (!inputDone) {
                        val inputIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
                        if (inputIndex >= 0) {
                            val buffer = decoder.getInputBuffer(inputIndex) ?: throw IOException("Decoder returned no input buffer")
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outputIndex = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
                    if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val actual = decoder.outputFormat
                        sampleRate = actual.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    } else if (outputIndex >= 0) {
                        if (info.size > 0) {
                            val buffer = decoder.getOutputBuffer(outputIndex) ?: throw IOException("Decoder returned no output buffer")
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val view = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
                            val count = view.remaining()
                            if (shorts.size < count) shorts = ShortArray(count)
                            view.get(shorts, 0, count)

                            val active = resampler ?: MonoResampler(sampleRate, channels)
                            resampler = active
                            val samples = active.process(shorts, count)
                            if (samples.isNotEmpty()) {
                                val fraction = if (durationUs > 0) {
                                    (info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f)
                                } else {
                                    null
                                }
                                onSamples(samples, fraction)
                            }
                        }
                        decoder.releaseOutputBuffer(outputIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            } finally {
                codec?.let { active ->
                    runCatching { active.stop() }
                    active.release()
                }
                extractor.release()
            }
        }
    }
}

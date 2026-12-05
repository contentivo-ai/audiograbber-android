package ai.contentivo.audiograbber.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.FileDescriptor

/**
 * Compresses raw PCM to AAC and writes it into an .m4a file as the audio arrives.
 *
 * Two Android parts do the work: [MediaCodec] is the AAC encoder and [MediaMuxer] wraps the
 * encoded audio in the MP4 container. Call [write] for every block of audio, then [finish] once.
 */
class M4aWriter(target: FileDescriptor, private val sampleRate: Int, channels: Int, bitRate: Int) {

    private val frameBytes = channels * 2
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val muxer: MediaMuxer
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var muxerStarted = false
    private var framesWritten = 0L
    private var samplesMuxed = 0

    init {
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(target, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } catch (e: Exception) {
            codec.release()
            throw e
        }
    }

    /** Encodes the first [length] bytes of 16-bit PCM in [pcm]. */
    fun write(pcm: ByteArray, length: Int) {
        val usable = length - length % frameBytes
        var offset = 0
        while (offset < usable) {
            val index = codec.dequeueInputBuffer(TIMEOUT_US)
            if (index >= 0) {
                val buffer = codec.getInputBuffer(index) ?: error("encoder returned no input buffer")
                buffer.clear()
                var chunk = minOf(buffer.remaining(), usable - offset)
                chunk -= chunk % frameBytes
                buffer.put(pcm, offset, chunk)
                codec.queueInputBuffer(index, 0, chunk, timestampUs(), 0)
                framesWritten += chunk / frameBytes
                offset += chunk
            }
            drain(untilEnd = false)
        }
    }

    /**
     * Flushes the encoder and closes the file.
     * Returns true when the file holds playable audio.
     */
    fun finish(): Boolean {
        var complete = false
        try {
            while (true) {
                val index = codec.dequeueInputBuffer(TIMEOUT_US)
                if (index >= 0) {
                    codec.queueInputBuffer(index, 0, 0, timestampUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    break
                }
                drain(untilEnd = false)
            }
            drain(untilEnd = true)
            complete = samplesMuxed > 0
        } catch (e: Exception) {
            Log.e(TAG, "Could not flush the encoder", e)
        }
        runCatching { codec.stop() }
        codec.release()
        if (muxerStarted) {
            try {
                muxer.stop()
            } catch (e: Exception) {
                Log.e(TAG, "Could not finalise the file", e)
                complete = false
            }
        }
        muxer.release()
        return complete
    }

    private fun timestampUs(): Long = framesWritten * 1_000_000L / sampleRate

    /** Moves encoded audio from the encoder into the file. */
    private fun drain(untilEnd: Boolean) {
        var idleRounds = 0
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (untilEnd) TIMEOUT_US else 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!untilEnd) return
                    // An encoder that never signals the end must not hang the save forever.
                    if (++idleRounds > MAX_IDLE_ROUNDS) error("encoder did not finish")
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxerStarted = true
                }
                index >= 0 -> {
                    val buffer = codec.getOutputBuffer(index) ?: error("encoder returned no output buffer")
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!isConfig && info.size > 0 && muxerStarted) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buffer, info)
                        samplesMuxed++
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    private companion object {
        const val TAG = "M4aWriter"
        const val TIMEOUT_US = 10_000L
        const val MAX_IDLE_ROUNDS = 500 // 5 seconds
    }
}

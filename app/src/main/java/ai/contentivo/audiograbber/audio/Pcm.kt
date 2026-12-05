package ai.contentivo.audiograbber.audio

import kotlin.math.abs
import kotlin.math.sqrt

/** Small helpers for raw 16-bit little-endian PCM audio. */
object Pcm {

    /** Loudest sample (0..32768) in the first [length] bytes of [bytes]. */
    fun peak(bytes: ByteArray, length: Int): Int {
        var peak = 0
        var i = 0
        while (i + 1 < length) {
            val sample = (bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)
            val magnitude = abs(sample)
            if (magnitude > peak) peak = magnitude
            i += 2
        }
        return peak
    }

    /** Maps a peak to 0..1 for the on-screen meter. The square root makes quiet audio visible. */
    fun level(peak: Int): Float = sqrt(peak.coerceIn(0, 32768) / 32768f)
}

/**
 * Turns decoded audio (any channel count, [inRate] Hz) into mono [outRate] Hz floats, which is
 * what the speech model reads. It averages each run of input frames that falls into one output
 * sample; that is also a simple low-pass filter, which is enough for speech.
 *
 * It keeps its position between calls, so audio can be fed in chunks of any size.
 */
class MonoResampler(inRate: Int, private val channels: Int, outRate: Int = 16_000) {

    init {
        require(channels >= 1) { "channels must be at least 1" }
        require(inRate >= outRate) { "cannot resample $inRate Hz up to $outRate Hz" }
    }

    private val step = inRate.toDouble() / outRate
    private var sum = 0.0
    private var count = 0
    private var position = 0.0

    /** Converts the first [length] samples of interleaved [pcm]. */
    fun process(pcm: ShortArray, length: Int): FloatArray {
        val frames = length / channels
        val out = FloatArray((frames / step).toInt() + 2)
        var written = 0
        var index = 0
        repeat(frames) {
            var frame = 0
            for (channel in 0 until channels) frame += pcm[index + channel]
            index += channels
            sum += frame.toDouble() / channels / 32768.0
            count++
            position += 1.0
            if (position >= step) {
                out[written++] = (sum / count).toFloat()
                sum = 0.0
                count = 0
                position -= step
            }
        }
        return if (written == out.size) out else out.copyOf(written)
    }
}

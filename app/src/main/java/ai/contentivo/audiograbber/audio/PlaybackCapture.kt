package ai.contentivo.audiograbber.audio

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.ContentValues
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.IOException

/** The audio format every recording uses. */
object CaptureFormat {
    const val SAMPLE_RATE = 48_000
    const val CHANNELS = 2
    const val FRAME_BYTES = CHANNELS * 2 // 16-bit samples
    const val BIT_RATE = 128_000
    const val READ_BYTES = SAMPLE_RATE * FRAME_BYTES / 10 // 100 ms of audio per read
}

object PlaybackCapture {

    /**
     * Builds a recorder that hears what other apps are playing instead of the microphone.
     * [projection] is the permission the user granted on Android's capture prompt.
     * Only media, game and untagged audio can be captured; calls and alarms are excluded by Android.
     */
    @SuppressLint("MissingPermission") // ConsentActivity only starts a recording once RECORD_AUDIO is granted
    fun create(projection: MediaProjection): AudioRecord {
        val capture = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(CaptureFormat.SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val minimum = AudioRecord.getMinBufferSize(
            CaptureFormat.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val record = AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minimum, CaptureFormat.READ_BYTES) * 2)
            .setAudioPlaybackCaptureConfig(capture)
            .build()
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IOException("Android would not open audio capture")
        }
        return record
    }
}

/** Creates and finalises recordings in the phone's shared Music/AudioGrabber folder. */
object MediaFiles {

    const val FOLDER = "AudioGrabber"

    /** Adds a hidden, still-being-written file and returns its address. */
    fun createPending(resolver: ContentResolver, fileName: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
            put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/" + FOLDER)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        return resolver.insert(collection, values) ?: throw IOException("Could not create the audio file")
    }

    /** Makes a finished file visible to other apps and returns its size in bytes. */
    fun publish(resolver: ContentResolver, uri: Uri): Long {
        val values = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
        resolver.update(uri, values, null, null)
        return resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
    }

    /** Renames a file. Returns false when Android refuses, for example after the file was removed. */
    fun rename(resolver: ContentResolver, uri: Uri, fileName: String): Boolean = try {
        val values = ContentValues().apply { put(MediaStore.Audio.Media.DISPLAY_NAME, fileName) }
        resolver.update(uri, values, null, null) > 0
    } catch (e: Exception) {
        false
    }

    fun delete(resolver: ContentResolver, uri: Uri) {
        runCatching { resolver.delete(uri, null, null) }
    }
}

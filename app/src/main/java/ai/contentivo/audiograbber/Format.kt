package ai.contentivo.audiograbber

import ai.contentivo.audiograbber.data.Segment
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Raised inside a transcription job when the user cancels it. */
class JobCancelled : Exception("Cancelled")

/** How recordings are named on disk. */
object Naming {

    private const val PREFIX = "AudioGrabber_"
    private const val EXTENSION = ".m4a"
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss", Locale.ROOT)
    private val stampedLength = PREFIX.length + "yyyy-MM-dd_HH-mm-ss".length

    /** For example `AudioGrabber_2026-12-05_12-40-09.m4a`. */
    fun fileName(startedAtMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        PREFIX + stamp.format(Instant.ofEpochMilli(startedAtMs).atZone(zone)) + EXTENSION

    /**
     * Keeps the date and time from [fileName] and appends [title], so files still sort by time:
     * `AudioGrabber_2026-12-05_12-40-09_Cooking_reel.m4a`.
     */
    fun renamed(fileName: String, title: String): String {
        val base = fileName.removeSuffix(EXTENSION).take(stampedLength)
        val slug = title.trim().replace(Regex("[^\\p{L}\\p{N}]+"), "_").trim('_').take(40).trim('_')
        return if (slug.isEmpty()) base + EXTENSION else base + "_" + slug + EXTENSION
    }
}

/** Text shown to the user. */
object Format {

    /** `1:05`, or `1:02:05` from one hour up. */
    fun clock(ms: Long): String {
        val total = (ms.coerceAtLeast(0) / 1000)
        val hours = total / 3600
        val minutes = total % 3600 / 60
        val seconds = total % 60
        return if (hours > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
        }
    }

    fun size(bytes: Long): String = when {
        bytes >= 1_000_000 -> String.format(Locale.ROOT, "%.1f MB", bytes / 1_000_000.0)
        bytes >= 1_000 -> String.format(Locale.ROOT, "%d KB", bytes / 1_000)
        else -> "$bytes B"
    }

    fun dateTime(ms: Long, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String =
        DateTimeFormatter.ofPattern("d MMM, HH:mm", locale).format(Instant.ofEpochMilli(ms).atZone(zone))

    fun defaultTitle(startedAtMs: Long, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String =
        "Recording " + dateTime(startedAtMs, zone, locale)

    /** The transcript as plain text, one timestamped line per segment, for sharing and copying. */
    fun transcriptText(title: String, segments: List<Segment>): String = buildString {
        append(title).append("\n\n")
        for (segment in segments) {
            append('[').append(clock(segment.startMs)).append("] ").append(segment.text).append('\n')
        }
    }.trimEnd()
}

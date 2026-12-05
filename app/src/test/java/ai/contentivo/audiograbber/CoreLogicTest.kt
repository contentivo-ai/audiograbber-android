package ai.contentivo.audiograbber

import ai.contentivo.audiograbber.audio.MonoResampler
import ai.contentivo.audiograbber.audio.Pcm
import ai.contentivo.audiograbber.data.ModelCatalog
import ai.contentivo.audiograbber.data.Recording
import ai.contentivo.audiograbber.data.RecordingStore
import ai.contentivo.audiograbber.data.Segment
import ai.contentivo.audiograbber.data.TranscriptState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.util.Locale

/** Tests for the parts of the app that need no phone: maths, naming, text and storage. */
class CoreLogicTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val utc = ZoneId.of("UTC")
    private val started = 1_796_474_409_000L // 2026-12-05 12:40:09 UTC

    // ---- audio maths

    @Test
    fun `peak finds the loudest sample of either sign`() {
        // little-endian 16-bit samples: 100, -20000, 3
        val bytes = byteArrayOf(100, 0, 0xE0.toByte(), 0xB1.toByte(), 3, 0)
        assertEquals(20000, Pcm.peak(bytes, bytes.size))
        assertEquals(100, Pcm.peak(bytes, 2))
        assertEquals(0, Pcm.peak(ByteArray(8), 8))
    }

    @Test
    fun `level stays between zero and one`() {
        assertEquals(0f, Pcm.level(0), 0f)
        assertEquals(1f, Pcm.level(32768), 0f)
        assertEquals(1f, Pcm.level(99999), 0f)
    }

    @Test
    fun `resampler turns 48 kHz stereo into 16 kHz mono`() {
        val oneSecond = ShortArray(48_000 * 2) { 16384 }
        val out = MonoResampler(48_000, 2).process(oneSecond, oneSecond.size)
        assertEquals(16_000, out.size)
        assertTrue(out.all { kotlin.math.abs(it - 0.5f) < 1e-4f })
    }

    @Test
    fun `resampler averages the two channels`() {
        val stereo = ShortArray(48_000 * 2) { index -> if (index % 2 == 0) 16384 else 0 }
        val out = MonoResampler(48_000, 2).process(stereo, stereo.size)
        assertTrue(out.all { kotlin.math.abs(it - 0.25f) < 1e-4f })
    }

    @Test
    fun `resampler gives the same result however the audio is chunked`() {
        val audio = ShortArray(44_100) { index -> ((index % 200) * 100).toShort() }
        val whole = MonoResampler(44_100, 1).process(audio, audio.size)

        val chunked = MonoResampler(44_100, 1)
        val pieces = ArrayList<Float>()
        var offset = 0
        for (size in listOf(1, 999, 4096, 7, 38_997)) {
            pieces += chunked.process(audio.copyOfRange(offset, offset + size), size).toList()
            offset += size
        }
        assertEquals(44_100, offset)
        assertTrue(kotlin.math.abs(whole.size - 16_000) <= 1)
        assertEquals(whole.toList(), pieces)
    }

    @Test
    fun `resampler refuses to upsample`() {
        assertThrows(IllegalArgumentException::class.java) { MonoResampler(8_000, 1) }
    }

    // ---- naming and text

    @Test
    fun `file names carry the start date and time`() {
        assertEquals("AudioGrabber_2026-12-05_12-40-09.m4a", Naming.fileName(started, utc))
    }

    @Test
    fun `renaming keeps the timestamp and replaces an earlier title`() {
        val original = "AudioGrabber_2026-12-05_12-40-09.m4a"
        val first = Naming.renamed(original, "Cooking reel: jollof!")
        assertEquals("AudioGrabber_2026-12-05_12-40-09_Cooking_reel_jollof.m4a", first)
        assertEquals("AudioGrabber_2026-12-05_12-40-09_Second.m4a", Naming.renamed(first, "Second"))
        assertEquals(original, Naming.renamed(first, " ?! "))
    }

    @Test
    fun `clock shows hours only when needed`() {
        assertEquals("0:00", Format.clock(0))
        assertEquals("1:05", Format.clock(65_400))
        assertEquals("1:02:05", Format.clock(3_725_000))
        assertEquals("0:00", Format.clock(-5))
    }

    @Test
    fun `sizes read naturally`() {
        assertEquals("512 B", Format.size(512))
        assertEquals("12 KB", Format.size(12_300))
        assertEquals("1.9 MB", Format.size(1_940_000))
    }

    @Test
    fun `default title and transcript text`() {
        assertEquals("Recording 5 Dec, 12:40", Format.defaultTitle(started, utc, Locale.UK))
        val text = Format.transcriptText("Clip", listOf(Segment(0, "Hello."), Segment(65_000, "Second line.")))
        assertEquals("Clip\n\n[0:00] Hello.\n[1:05] Second line.", text)
    }

    // ---- storage

    private fun sample(id: String, startedAt: Long) = Recording(
        id = id,
        title = "Title $id",
        fileName = "AudioGrabber_$id.m4a",
        uri = "content://media/external/audio/media/$id",
        startedAt = startedAt,
        durationMs = 42_000,
        sizeBytes = 123_456,
    )

    @Test
    fun `a recording survives a round trip through JSON`() {
        val recording = sample("a", 10).copy(
            state = TranscriptState.DONE,
            language = "en",
            modelId = "base",
            segments = listOf(Segment(0, "One"), Segment(1500, "Two \"quoted\"")),
        )
        assertEquals(recording, Recording.fromJson(JSONObject(recording.toJson().toString())))
    }

    @Test
    fun `an unknown state falls back to no transcript`() {
        val json = sample("a", 10).toJson().put("state", "RUNNING")
        assertEquals(TranscriptState.NONE, Recording.fromJson(json).state)
    }

    @Test
    fun `the store keeps recordings newest first and reloads them`() {
        val directory = folder.newFolder("recordings")
        val store = RecordingStore(directory)
        store.save(sample("old", 100))
        store.save(sample("new", 200))
        store.save(sample("old", 100).copy(title = "Renamed"))
        File(directory, "broken.json").writeText("{ not json")

        assertEquals(listOf("new", "old"), store.recordings.value.map { it.id })
        assertEquals("Renamed", store.get("old")?.title)

        val reloaded = RecordingStore(directory)
        assertEquals(listOf("new", "old"), reloaded.recordings.value.map { it.id })

        reloaded.delete("new")
        assertNull(reloaded.get("new"))
        assertEquals(listOf("old"), RecordingStore(directory).recordings.value.map { it.id })
    }

    // ---- model catalogue

    @Test
    fun `the shipped model catalogue is valid`() {
        val catalog = ModelCatalog.parse(File("src/main/assets/models.json").readText())
        assertTrue(catalog.models.isNotEmpty())
        assertEquals(catalog.defaultModelId, catalog.model("no-such-model").id)
        assertTrue(catalog.languages.any { it.code == catalog.defaultLanguage })
        val urls = catalog.models.flatMap { listOf(it.encoderUrl, it.decoderUrl, it.tokensUrl) } + catalog.vadUrl
        assertTrue(urls.all { it.startsWith("https://") })
        assertEquals(catalog.models.size, catalog.models.map { it.id }.toSet().size)
    }
}

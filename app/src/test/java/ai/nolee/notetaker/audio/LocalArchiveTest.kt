package ai.nolee.notetaker.audio

import ai.nolee.notetaker.recording.WavFile
import java.io.File
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalArchiveTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun offlinePlaybackSourceSurvivesRetryAndCanBeTranscribedLater() {
        val pending = temp.newFolder("pending")
        val archive = temp.newFolder("audio")
        val wav = File(pending, "segment-000.wav")
        val samples = ByteArray(32000)
        for (i in 0 until 16000) {
            val sample = (sin(i * 0.17) * 12000).toInt()
            samples[2*i] = sample.toByte()
            samples[2*i+1] = (sample shr 8).toByte()
        }
        WavFile(wav).apply { write(samples); close() }
        LocalArchive.save(pending, archive)
        val opus = File(archive, "segment-000.opus")
        assertFalse(wav.exists())
        assertTrue(File(archive, ".ready").exists())
        val bytes = opus.readBytes()
        assertTrue(bytes.size in 100..15999)
        LocalArchive.save(pending, archive)
        assertArrayEquals(bytes, opus.readBytes())
        val decoded = temp.newFile()
        LocalArchive.toWav(opus, decoded)
        assertEquals(32044L, decoded.length())
        assertTrue(decoded.readBytes().drop(44).any { it.toInt() != 0 })
    }

    @Test fun activeCaptureIsNeverArchived() {
        val pending = temp.newFolder("recording")
        File(pending, ".active").createNewFile()
        val wav = File(pending, "segment-000.wav").apply { writeBytes(ByteArray(1024)) }
        assertThrows(IllegalStateException::class.java) { LocalArchive.save(pending, temp.newFolder()) }
        assertTrue(wav.exists())
    }
}

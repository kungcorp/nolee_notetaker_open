package ai.nolee.notetaker.model

import ai.nolee.notetaker.model.Filing.Evidence.*
import org.junit.Assert.*
import org.junit.Test

class FilingTest {
    private val transcript = "\n## Transcript\n\nSpeaker 1: hello\nfolder: work\n## Action items\nquoted text"
    private val note = "---\ndate: today\nfolder: \"work\"\n---\n\n# Design\n## Action items\n- [ ] Call\n" + transcript

    @Test fun absenceRequiresCompleteCoverage() {
        assertEquals(UNKNOWN, Filing.combine(emptyList()))
        assertEquals(UNKNOWN, Filing.combine(listOf(OTHERS, UNKNOWN)))
        assertEquals(OWNER, Filing.combine(listOf(UNKNOWN, OWNER, OTHERS)))
        assertEquals(OTHERS, Filing.combine(listOf(OTHERS, OTHERS)))
    }

    @Test fun manualWinsAndInconclusiveMatchesDoNotForceAmbient() {
        assertEquals("ambient", Filing.decide("work", OTHERS, null))
        assertEquals("personal", Filing.decide("work", OTHERS, "personal"))
        assertEquals("work", Filing.decide("work", UNKNOWN, null))
        assertEquals("personal", Filing.decide("personal", OWNER, null))
        assertEquals("inbox", Filing.decide("invalid", UNKNOWN, null))
    }

    @Test fun movingToAmbientPreservesTranscriptAndDropsGeneratedTasks() {
        val ambient = Filing.change(note,"ambient")
        assertFalse(ambient.contains("- [ ] Call"))
        assertTrue(ambient.endsWith(transcript))
        assertEquals("ambient", Filing.manual(ambient))
        assertEquals(ambient, Filing.change(ambient,"ambient"))
        val restored = Filing.change(ambient,"work", Filing.actions(note))
        assertEquals("work", Filing.manual(restored))
        assertTrue(restored.contains("- [ ] Call"))
        assertTrue(restored.endsWith(transcript))
    }

    @Test fun ordinaryRefilePreservesTasksAndRejectsInvalidInput() {
        assertNull(Filing.manual(note))
        assertTrue(Filing.change(note,"personal").contains("- [ ] Call"))
        assertThrows(IllegalArgumentException::class.java) { Filing.change(note,"inbox") }
        assertThrows(IllegalArgumentException::class.java) { Filing.change(transcript,"work") }
    }
}

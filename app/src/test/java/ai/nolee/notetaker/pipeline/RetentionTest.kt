package ai.nolee.notetaker.pipeline

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class RetentionTest {
    private val synced = 1_800_000_000_000L
    private val cutoff = synced + TimeUnit.DAYS.toMillis(30)

    @Test fun requiresThirtyFullDaysAfterSuccessfulUpload() {
        assertFalse(Retention.due(cutoff - 1, synced, 30, false))
        assertTrue(Retention.due(cutoff, synced, 30, false))
        assertFalse(Retention.due(cutoff, synced, 365, false))
    }

    @Test fun neverPurgePendingUnknownDisabledOrFutureSessions() {
        assertFalse(Retention.due(cutoff, synced, 30, true))
        assertFalse(Retention.due(cutoff, 0, 30, false))
        assertFalse(Retention.due(cutoff, synced, 0, false))
        assertFalse(Retention.due(synced, cutoff, 30, false))
    }
}

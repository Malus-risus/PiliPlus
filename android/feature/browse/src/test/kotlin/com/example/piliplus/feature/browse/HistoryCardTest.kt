package com.example.piliplus.feature.browse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HistoryCardTest {
    @Test fun durationControlsTheBadgeAndOnlyNonzeroProgressDrawsABar() {
        val video = BrowseCardMetadata(durationSeconds = 120)
        assertNull(video.copy(durationSeconds = 0, progressSeconds = -1.0).historyProgress())
        assertEquals(HistoryProgress("00:00/02:00", null), video.historyProgress())
        assertEquals(HistoryProgress("00:00/02:00", null), video.copy(progressSeconds = 0.0).historyProgress())
        assertEquals(HistoryProgress("00:30/02:00", .25f), video.copy(progressSeconds = 30.0).historyProgress())
        assertEquals(HistoryProgress("已看完", 1f), video.copy(progressSeconds = -1.0).historyProgress())
        assertEquals(HistoryProgress("02:01/02:00", 1f), video.copy(progressSeconds = 121.0).historyProgress())
    }
}

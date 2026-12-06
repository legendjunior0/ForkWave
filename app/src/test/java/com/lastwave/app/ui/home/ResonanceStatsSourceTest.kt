package com.lastwave.app.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class ResonanceStatsSourceTest {
    @Test
    fun selectedResonanceIsPreservedWhenConnected() {
        assertEquals(
            HomeStatsSource.RESONANCE,
            resolveStatsSource(
                preferredId = "RESONANCE",
                lastFmConnected = true,
                listenBrainzConnected = false,
                libreFmConnected = false,
                resonanceConnected = true,
            ),
        )
    }

    @Test
    fun selectedLastFmRemainsAvailableAlongsideResonance() {
        assertEquals(
            HomeStatsSource.LAST_FM,
            resolveStatsSource(
                preferredId = "LAST_FM",
                lastFmConnected = true,
                listenBrainzConnected = false,
                libreFmConnected = false,
                resonanceConnected = true,
            ),
        )
    }

    @Test
    fun disconnectedResonanceFallsBackWithoutSelectingUnavailableProvider() {
        assertEquals(
            HomeStatsSource.LAST_FM,
            resolveStatsSource(
                preferredId = "RESONANCE",
                lastFmConnected = true,
                listenBrainzConnected = false,
                libreFmConnected = false,
                resonanceConnected = false,
            ),
        )
    }
}

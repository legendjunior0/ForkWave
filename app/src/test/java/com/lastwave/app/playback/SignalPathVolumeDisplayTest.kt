package com.lastwave.app.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SignalPathVolumeDisplayTest {
    private fun report(systemVolume: Int) = evaluateSignalPath(
        SignalPathInput(
            sourceLabel = "FLAC",
            sourceRateHz = 44_100,
            sourceBitDepth = 16,
            isLossless = true,
            appOutputRateHz = 48_000,
            platformMixerRateHz = 48_000,
            dspBypassEnabled = false,
            crossfadeMixing = false,
            speed = 1f,
            appVolume = 1f,
            systemVolume = systemVolume,
            systemVolumeMax = 15,
            systemVolumeFixed = false,
            dac = null,
            routedToDac = false,
            routeVerified = false,
            driftPpm = null,
            glitchCount = 0,
            isPlaying = true,
        ),
    )

    @Test
    fun systemVolumeDetailUsesAndroidVolumeIndexNotAppGain() {
        assertThat(report(7).volumeDetail).isEqualTo("7/15 (47%)")
    }

    @Test
    fun zeroSystemVolumeIsReportedAsMuted() {
        assertThat(report(0).volumeDetail).isEqualTo("0/15 (Muted)")
    }

    @Test
    fun maximumSystemVolumeIsReportedAsFullScale() {
        assertThat(report(15).volumeDetail).isEqualTo("15/15 (100%)")
    }
}

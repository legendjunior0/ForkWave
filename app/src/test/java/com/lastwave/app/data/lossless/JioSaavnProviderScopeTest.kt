package com.lastwave.app.data.lossless

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class JioSaavnProviderScopeTest {
    @Test
    fun `detects named and URL configured JioSaavn addons`() {
        assertThat(LosslessMusicApi.isJioSaavnAddon("JioSaavn Server")).isTrue()
        assertThat(LosslessMusicApi.isJioSaavnAddon("https://api.saavn.example")).isTrue()
    }

    @Test
    fun `does not enable strict matching for unrelated addon servers`() {
        assertThat(LosslessMusicApi.isJioSaavnAddon("LastWave")).isFalse()
        assertThat(LosslessMusicApi.isJioSaavnAddon("Spotify catalog addon")).isFalse()
        assertThat(LosslessMusicApi.isJioSaavnAddon("YouTube Music")).isFalse()
    }
}

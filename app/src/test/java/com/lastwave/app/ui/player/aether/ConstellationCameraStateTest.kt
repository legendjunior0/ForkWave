package com.lastwave.app.ui.player.aether

import androidx.compose.ui.geometry.Offset
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ConstellationCameraStateTest {

    @Test
    fun handoffKeepsCameraButTransfersAnimationOwnership() {
        val state = ConstellationCameraState()
        val first = state.acquire("track-a", Offset.Zero, FluidSpring.Drift)
        first.camera.retarget(Offset(320f, 180f))
        first.camera.step(0.16f)
        state.updateViewport(first, 800f)

        val beforeHandoff = first.camera.value
        val second = state.acquire("track-a", Offset.Zero, FluidSpring.Drift)

        assertThat(second.camera).isSameInstanceAs(first.camera)
        assertThat(state.isActive(first)).isFalse()
        assertThat(state.isActive(second)).isTrue()

        state.updateViewport(second, 400f)
        assertThat(second.camera.value.x).isWithin(0.001f).of(beforeHandoff.x * 0.5f)
        assertThat(second.camera.value.y).isWithin(0.001f).of(beforeHandoff.y * 0.5f)

        state.release(first)
        assertThat(state.isActive(second)).isTrue()
    }

    @Test
    fun aDifferentTrackStartsWithAFreshCamera() {
        val state = ConstellationCameraState()
        val first = state.acquire("track-a", Offset.Zero, FluidSpring.Drift)
        first.camera.snap(Offset(320f, 180f))

        val second = state.acquire("track-b", Offset.Zero, FluidSpring.Drift)

        assertThat(second.camera === first.camera).isFalse()
        assertThat(second.camera.value).isEqualTo(Offset.Zero)
    }
}

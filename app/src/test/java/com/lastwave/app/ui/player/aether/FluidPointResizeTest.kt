package com.lastwave.app.ui.player.aether

import androidx.compose.ui.geometry.Offset
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FluidPointResizeTest {

    @Test
    fun rescalePreservesSpringProgressAndVelocityAcrossViewportChanges() {
        val uninterrupted = FluidPoint(Offset(120f, 80f), FluidSpring.Drift)
        val resized = FluidPoint(Offset(120f, 80f), FluidSpring.Drift)

        uninterrupted.retarget(Offset(420f, 260f))
        resized.retarget(Offset(420f, 260f))
        uninterrupted.step(0.18f)
        resized.step(0.18f)

        resized.rescale(scaleX = 2f, scaleY = 0.5f)
        uninterrupted.step(0.12f)
        resized.step(0.12f)

        assertThat(resized.value.x).isWithin(0.001f).of(uninterrupted.value.x * 2f)
        assertThat(resized.value.y).isWithin(0.001f).of(uninterrupted.value.y * 0.5f)
        assertThat(resized.velocity.x).isWithin(0.001f).of(uninterrupted.velocity.x * 2f)
        assertThat(resized.velocity.y).isWithin(0.001f).of(uninterrupted.velocity.y * 0.5f)
    }
}

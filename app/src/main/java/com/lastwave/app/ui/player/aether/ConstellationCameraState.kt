package com.lastwave.app.ui.player.aether

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset

/**
 * Keeps the constellation camera alive while the player crossfades between its inline and
 * dedicated lyrics layouts. AnimatedContent can keep both renderers composed at once, so only
 * the newest session is allowed to advance the shared spring.
 */
internal class ConstellationCameraState {
    internal class Session internal constructor(
        internal val generation: Long,
        val camera: FluidPoint,
    )

    private var generation = 0L
    private var sceneKey: String? = null
    private var camera: FluidPoint? = null
    private var viewportWidth = 0f

    fun acquire(sceneKey: String, initial: Offset, spring: FluidSpring): Session {
        if (camera == null || this.sceneKey != sceneKey) {
            this.sceneKey = sceneKey
            camera = FluidPoint(initial, spring)
            viewportWidth = 0f
        }
        generation += 1
        return Session(generation, checkNotNull(camera))
    }

    fun isActive(session: Session): Boolean = session.generation == generation

    fun updateViewport(session: Session, width: Float) {
        if (!isActive(session) || !width.isFinite() || width <= 0f) return
        if (viewportWidth > 0f) {
            val widthScale = width / viewportWidth
            session.camera.rescale(widthScale, widthScale)
        }
        viewportWidth = width
    }

    fun release(session: Session) {
        if (isActive(session)) generation += 1
    }
}

internal val LocalConstellationCameraState = staticCompositionLocalOf<ConstellationCameraState?> { null }

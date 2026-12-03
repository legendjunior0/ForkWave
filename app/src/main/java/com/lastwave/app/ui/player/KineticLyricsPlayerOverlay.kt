package com.lastwave.app.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lastwave.app.lyrics.kinetic.KineticLyricsStage
import com.lastwave.app.playback.MusicPlayer

/**
 * Keeps kinetic rendering scoped to the artwork/video pane. Only this child
 * observes the high-frequency playback progress flow; the player screen itself
 * does not recompose for every playhead tick.
 */
@Composable
internal fun KineticLyricsPlayerOverlay(
    player: MusicPlayer,
    lrc: String,
    offsetMs: Long,
    seed: Int,
    modifier: Modifier = Modifier,
) {
    val progress by player.progressState.collectAsStateWithLifecycle()
    KineticLyricsStage(
        lrc = lrc,
        positionMs = (progress.positionMs + offsetMs).coerceAtLeast(0L),
        seed = seed,
        modifier = modifier,
    )
}

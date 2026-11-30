package com.lastwave.app.ui.player

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lastwave.app.data.lyrics.LyricLine
import com.lastwave.app.data.lyrics.LyricSyllable
import com.lastwave.app.playback.PlaybackProgressState
import com.lastwave.app.ui.theme.lyricsUnifiedFontFamily
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import com.lastwave.app.ui.player.aether.AetherConstellations
import com.lastwave.app.ui.player.aetherline.ContinuousLine
import com.lastwave.app.ui.player.aetherline.LineScript

/**
 * LastWave entry point for the AETHER renderers copied from the BitChord fork.
 * The frame clock consumes the same player progress stream as the stock lyrics
 * view; the AETHER renderers retain their own frame interpolation and path motion.
 */
@Composable
internal fun AetherLyricsRenderer(
    lines: List<LyricLine>,
    trackKey: String,
    progressFlow: StateFlow<PlaybackProgressState>,
    durationMs: Long,
    isPlaying: Boolean,
    lyricsStyle: LyricsStyle,
    lyricsOffsetMs: Long,
    subLines: List<String?>?,
    displayMode: LyricsDisplayMode,
    subReveal: () -> Float,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    darkBackground: Boolean = false,
) {
    val position = remember { mutableLongStateOf(progressFlow.value.positionMs + lyricsOffsetMs) }
    LaunchedEffect(progressFlow, lyricsOffsetMs) {
        progressFlow.collect { progress ->
            position.longValue = progress.positionMs + lyricsOffsetMs
        }
    }
    val positionState: State<Long> = remember {
        derivedStateOf { position.longValue }
    }
    val displayLines = remember(lines) { lines.map(::includeBackingSyllables) }
    val script = remember(displayLines, durationMs) {
        LineScript.synced(displayLines, durationMs.takeIf { it > 0L })
    }

    Box(modifier.fillMaxSize()) {
        when (lyricsStyle) {
            LyricsStyle.CONSTELLATIONS -> AetherConstellations(
                lines = displayLines,
                position = positionState,
                playing = isPlaying,
                darkBackground = darkBackground,
                modifier = Modifier.fillMaxSize(),
            )
            LyricsStyle.HANDWRITING -> ContinuousLine(
                positionNow = { position.longValue },
                script = script,
                trackKey = trackKey,
                advancing = isPlaying,
                description = "Lyrics written by hand",
                darkBackground = darkBackground,
                modifier = Modifier.fillMaxSize(),
            )
            else -> Unit
        }

        // Keep the sync indicator visible and consistent for both AETHER modes.
        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 14.dp, end = 18.dp),
            shape = CircleShape,
            color = Color(0xFF123E5C).copy(alpha = 0.88f),
            contentColor = Color(0xFFD8F3FF),
        ) {
            Text(
                text = "WORD SYNC",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelSmall.copy(
                    letterSpacing = 0.6f.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                ),
            )
        }

        if (lines.isNotEmpty()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(lines, lyricsOffsetMs) {
                        detectTapGestures { tap ->
                            val fraction = (tap.y / size.height.coerceAtLeast(1)).coerceIn(0f, 0.9999f)
                            val index = (fraction * lines.size).toInt().coerceIn(lines.indices)
                            onSeek(lines[index].timeMs)
                        }
                    },
            )

            val activeIndex by remember(lines) {
                derivedStateOf {
                    lines.indexOfLast { it.timeMs <= position.longValue }.coerceAtLeast(0)
                }
            }
            val translated = when (displayMode) {
                LyricsDisplayMode.Original -> null
                LyricsDisplayMode.Translated -> subLines?.getOrNull(activeIndex)
                LyricsDisplayMode.Romanized -> subLines?.getOrNull(activeIndex)
                    ?: lines.getOrNull(activeIndex)?.transliteration
            }?.takeIf { it.isNotBlank() }
            if (translated != null) {
                Text(
                    text = translated,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 26.dp, vertical = 28.dp)
                        .alpha(subReveal().coerceIn(0f, 1f)),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = lyricsUnifiedFontFamily(italic = true),
                        fontStyle = FontStyle.Italic,
                        color = Color.White.copy(alpha = 0.78f),
                        textAlign = TextAlign.Center,
                    ),
                )
            }
        }
    }
}

/** Backing words remain visible in AETHER scenes instead of being discarded by the adapter. */
private fun includeBackingSyllables(line: LyricLine): LyricLine {
    val backing = line.syllables.filter { it.isBackground && it.text.isNotBlank() }
    if (backing.isEmpty()) return line

    val extra = buildString {
        backing.forEach { syllable ->
            val token = syllable.text.trim()
            if (token.isEmpty() || line.text.contains(token, ignoreCase = true) || contains(token, ignoreCase = true)) return@forEach
            if (isNotEmpty() && !syllable.appendToPrevious) append(' ')
            append(token)
        }
    }
    if (extra.isBlank()) return line
    val mergedSyllables: List<LyricSyllable> = line.syllables.map { it.copy(isBackground = false) }
    return line.copy(text = (line.text.trim() + " " + extra).trim(), syllables = mergedSyllables)
}

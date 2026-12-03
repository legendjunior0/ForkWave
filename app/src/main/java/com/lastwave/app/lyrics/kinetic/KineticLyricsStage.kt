package com.lastwave.app.lyrics.kinetic

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.absoluteValue

/**
 * Playback-position-driven kinetic LRC overlay. Designed to be layered over a
 * landscape music-video surface; it does not own or replace the app's Media3 player.
 */
private data class KineticCue(val text: String, val startMs: Long, val endMs: Long)

private fun parseKineticLrc(lrc: String, durationMs: Long): List<KineticCue> {
    val regex = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    val timed = buildList {
        lrc.lineSequence().forEach { line ->
            val stamps = regex.findAll(line).toList()
            if (stamps.isEmpty()) return@forEach
            val lyric = regex.replace(line, "").replace(Regex("""\[[a-zA-Z]+:[^]]*]"""), "").trim()
            if (lyric.isBlank()) return@forEach
            stamps.forEach { m ->
                val fraction = m.groupValues[3]
                val millis = when (fraction.length) {
                    1 -> fraction.toLong() * 100
                    2 -> fraction.toLong() * 10
                    3 -> fraction.toLong()
                    else -> 0L
                }
                add((m.groupValues[1].toLong() * 60_000) + m.groupValues[2].toLong() * 1_000 + millis to lyric)
            }
        }
    }.sortedBy { it.first }
    return timed.mapIndexed { i, item ->
        KineticCue(item.second, item.first, timed.getOrNull(i + 1)?.first ?: (durationMs.coerceAtLeast(item.first + 2_500)))
    }
}

/**
 * Pass the current Media3 player position on each playback update.
 * Seed is stable per song; increment it for the existing "Shuffle style" action.
 */
@Composable
fun KineticLyricsStage(
    lrc: String,
    positionMs: Long,
    durationMs: Long,
    seed: Int,
    modifier: Modifier = Modifier,
    heavyFont: FontFamily = FontFamily.SansSerif,
    lightFont: FontFamily = FontFamily.SansSerif,
    backdrop: @Composable () -> Unit = {}
) {
    val cues = remember(lrc, durationMs) { parseKineticLrc(lrc, durationMs) }
    val index = cues.indexOfLast { positionMs >= it.startMs && positionMs < it.endMs }
    val cue = cues.getOrNull(index)
    val styleKey = remember(cue?.text, index, seed) {
        (seed * 1_000_003L + index * 7_919L + cue?.text.hashCode()).toInt().absoluteValue
    }
    Box(modifier.fillMaxSize()) {
        backdrop()
        Box(
            Modifier.fillMaxSize().background(Color(0xFF031010).copy(alpha = 0.28f)),
            contentAlignment = Alignment.Center
        ) {
            if (cue != null) {
                val words = cue.text.trim().split(Regex("\\s+"))
                val longWord = words.firstOrNull { it.count(Char::isLetterOrDigit) >= 6 }
                val huge = longWord != null && styleKey % 100 < 43 && index % 2 == 0
                val display = when (styleKey % 4) {
                    0 -> cue.text.uppercase()
                    1 -> cue.text.split(" ").joinToString("\\n")
                    else -> cue.text
                }
                val elapsed = (positionMs - cue.startMs).coerceAtLeast(0L)
                val progress = (elapsed / 260f).coerceIn(0f, 1f)
                Text(
                    text = if (huge) longWord!!.uppercase() else display,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .graphicsLayer {
                            val motion = styleKey % 6
                            val entry = 1f - progress
                            alpha = progress.coerceAtLeast(0.08f)
                            scaleX = when (motion) { 0 -> 0.72f + progress * 0.28f; 2 -> 1.35f - progress * 0.35f; else -> 1f }
                            scaleY = scaleX
                            translationY = if (motion == 1) entry * 110f else 0f
                            translationX = if (motion == 3) entry * 90f * (if (styleKey % 2 == 0) 1 else -1) else 0f
                            rotationZ = if (motion == 4) entry * 2.5f else 0f
                        },
                    color = if (huge) Color(0xFF031010) else Color(0xFF55D5C7),
                    fontFamily = if (huge || styleKey % 4 == 2) heavyFont else lightFont,
                    fontWeight = if (huge) FontWeight.Black else FontWeight.Bold,
                    fontSize = if (huge) 84.sp else if (styleKey % 4 == 1) 56.sp else 38.sp,
                    lineHeight = 0.95f.em,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

// Adapted from AETHER's GPL-3.0 Continuous Line lyrics renderer.
package com.lastwave.app.ui.player.aetherline

import com.lastwave.app.data.lyrics.LyricLine
import com.lastwave.app.ui.player.aether.AetherWordTiming

internal class LinePhrase(
    val line: Int,
    val text: String,
    val startMs: Long,
    val wordStarts: LongArray,
    val endMs: Long,
    val estimated: Boolean,
)

internal class LineScript(
    val phrases: List<LinePhrase>,
    val songEndMs: Long?,
    val timed: Boolean,
) {
    fun phraseOf(line: Int): Int = phrases.indexOfFirst { it.line == line }

    companion object {
        const val MIN_CONNECTOR_MS = 240L
        const val OPEN_OUTRO_MS = 12_000L
        const val PLAIN_STEP_MS = 6_000L

        fun synced(lines: List<LyricLine>, durationMs: Long? = null): LineScript {
            val phrases = ArrayList<LinePhrase>()
            for (i in lines.indices) {
                val line = lines[i]
                if (AetherWordTiming.words(line).isEmpty()) continue
                val next = lines.getOrNull(i + 1)?.timeMs?.takeIf { it > line.timeMs }
                phrases += phrase(i, line, next)
            }
            for (k in 0 until phrases.size - 1) {
                val a = phrases[k]
                val b = phrases[k + 1]
                if (b.startMs - a.endMs < MIN_CONNECTOR_MS) {
                    val last = a.wordStarts.last()
                    val end = maxOf(
                        last + (a.endMs - last) / 2,
                        b.startMs - MIN_CONNECTOR_MS,
                    ).coerceAtMost(b.startMs)
                    phrases[k] = LinePhrase(a.line, a.text, a.startMs, a.wordStarts, maxOf(end, last), a.estimated)
                }
            }
            return LineScript(phrases, durationMs?.takeIf { it > 0L }, timed = true)
        }

        fun plain(lines: List<String>): LineScript {
            val phrases = lines.mapIndexedNotNull { i, text ->
                val line = LyricLine(timeMs = i * PLAIN_STEP_MS + PLAIN_STEP_MS, text = text)
                if (AetherWordTiming.words(line).isEmpty()) null
                else phrase(i, line, line.timeMs + PLAIN_STEP_MS / 2)
            }
            return LineScript(phrases, null, timed = false)
        }

        fun instrumental(durationMs: Long?): LineScript =
            LineScript(emptyList(), durationMs?.takeIf { it > 0L }, timed = true)

        private fun phrase(index: Int, line: LyricLine, next: Long?): LinePhrase {
            val starts = AetherWordTiming.starts(line, next)
            return LinePhrase(index, line.text.trim(), line.timeMs, starts.toLongArray(), AetherWordTiming.end(line, next), AetherWordTiming.isEstimated(line))
        }
    }
}

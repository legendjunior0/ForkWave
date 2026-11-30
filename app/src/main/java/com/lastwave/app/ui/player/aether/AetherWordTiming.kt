// AETHER word clock adapter for LastWave's native syllable-timed lyric model.
// AETHER renderer source: https://github.com/GHOSTxASR/AETHER (GPL-3.0).
package com.lastwave.app.ui.player.aether

import com.lastwave.app.data.lyrics.LyricLine
import kotlin.math.min

internal object AetherWordTiming {
    const val MAX_MS_PER_SYLLABLE = 380L
    private const val SHARE_OF_GAP = 0.85
    private const val LAST_LINE_MS_PER_SYLLABLE = 300L

    data class Unit(val text: String, val startMs: Long)
    private data class Span(val start: Int, val end: Int, val timeMs: Long)

    fun words(line: LyricLine): List<String> =
        line.text.trim().split(SPACE_RUN).filter(String::isNotEmpty)

    private fun syllableSpans(line: LyricLine): List<Span> {
        if (line.syllables.isEmpty()) return emptyList()
        val source = line.text
        var cursor = 0
        return line.syllables.mapNotNull { syllable ->
            val token = syllable.text.trim()
            if (token.isEmpty()) return@mapNotNull null
            val found = source.indexOf(token, cursor, ignoreCase = true)
                .takeIf { it >= 0 } ?: source.indexOf(token, ignoreCase = true).takeIf { it >= 0 }
                ?: return@mapNotNull null
            cursor = (found + token.length).coerceAtMost(source.length)
            Span(found, found + token.length, syllable.timeMs)
        }
    }

    private fun wordSpans(line: LyricLine): List<Pair<Int, Int>> {
        val source = line.text
        var cursor = 0
        return words(line).map { word ->
            val start = source.indexOf(word, cursor, ignoreCase = true).takeIf { it >= 0 }
                ?: source.indexOf(word, ignoreCase = true).takeIf { it >= 0 }
                ?: cursor.coerceAtMost(source.length)
            val end = (start + word.length).coerceAtMost(source.length)
            cursor = end
            start to end
        }
    }

    private fun estimateSpan(line: LyricLine, nextStartMs: Long?, weights: List<Double>): Long {
        val syllableEnd = line.syllables
            .filterNot { it.isBackground }
            .maxOfOrNull { it.timeMs + it.durationMs }
        val explicitEnd = if (line.durationMs > 0L) line.timeMs + line.durationMs else null
        val naturalEnd = listOfNotNull(syllableEnd, explicitEnd).maxOrNull()
        val raw = when {
            naturalEnd != null && naturalEnd > line.timeMs -> naturalEnd - line.timeMs
            nextStartMs != null && nextStartMs > line.timeMs ->
                ((nextStartMs - line.timeMs) * SHARE_OF_GAP).toLong()
            else -> (weights.sum() * LAST_LINE_MS_PER_SYLLABLE).toLong()
        }
        val max = (weights.sum() * MAX_MS_PER_SYLLABLE).toLong()
        return min(raw.coerceAtLeast(1L), max.coerceAtLeast(1L))
    }

    private fun syllableWeight(word: String): Double {
        val letters = word.lowercase().filter(Char::isLetter)
        if (letters.isEmpty()) return 1.0
        var groups = 0
        var previousVowel = false
        for (char in letters) {
            val vowel = char in VOWELS
            if (vowel && !previousVowel) groups++
            previousVowel = vowel
        }
        if (groups > 1 && letters.endsWith("e") && !letters.endsWith("le") && letters.length > 3) groups--
        return groups.coerceAtLeast(1).toDouble()
    }

    private fun estimatedStarts(line: LyricLine, nextStartMs: Long?, words: List<String>): List<Long> {
        val weights = words.map(::syllableWeight)
        val span = estimateSpan(line, nextStartMs, weights)
        val total = weights.sum().coerceAtLeast(1.0)
        var accumulated = 0.0
        return weights.map { weight ->
            (line.timeMs + span * (accumulated / total)).toLong().also { accumulated += weight }
        }
    }

    fun isEstimated(line: LyricLine): Boolean {
        val words = words(line)
        if (words.isEmpty() || line.syllables.isEmpty()) return true
        val spans = syllableSpans(line)
        if (spans.isEmpty()) return true
        val ranges = wordSpans(line)
        return ranges.any { (from, to) -> spans.none { it.start < to && it.end > from } }
    }

    fun starts(line: LyricLine, nextStartMs: Long?): List<Long> {
        val words = words(line)
        if (words.isEmpty()) return emptyList()
        val spans = syllableSpans(line)
        val ranges = wordSpans(line)
        if (spans.isEmpty()) return estimatedStarts(line, nextStartMs, words)
        val fallback = estimatedStarts(line, nextStartMs, words)
        var last = line.timeMs
        return ranges.mapIndexed { index, (from, to) ->
            val timed = spans.asSequence()
                .filter { it.start < to && it.end > from }
                .minOfOrNull { it.timeMs }
            maxOf(last, timed ?: fallback.getOrElse(index) { line.timeMs })
                .also { last = it }
        }
    }

    fun end(line: LyricLine, nextStartMs: Long?): Long {
        val words = words(line)
        if (words.isEmpty()) return line.timeMs
        val starts = starts(line, nextStartMs)
        val last = starts.lastOrNull() ?: return line.timeMs
        val weights = words.map(::syllableWeight)
        val estimatedEnd = line.timeMs + estimateSpan(line, nextStartMs, weights)
        val explicitEnd = if (line.durationMs > 0L) line.timeMs + line.durationMs else null
        val syllableEnd = line.syllables.filterNot { it.isBackground }
            .maxOfOrNull { it.timeMs + it.durationMs }
        val candidate = listOfNotNull(explicitEnd, syllableEnd).maxOrNull() ?: estimatedEnd
        val capped = if (nextStartMs != null && nextStartMs > last) min(candidate, nextStartMs) else candidate
        return capped.coerceAtLeast(last)
    }

    fun units(line: LyricLine, nextStartMs: Long?): List<Unit> {
        val words = words(line)
        if (words.isEmpty()) return emptyList()
        val starts = starts(line, nextStartMs)
        if (words.size == 1 && words[0].length > 1 && words[0].all(::unspaced)) {
            val word = words[0]
            val span = (end(line, nextStartMs) - (starts.firstOrNull() ?: line.timeMs)).coerceAtLeast(0L)
            return word.mapIndexed { index, char ->
                val proportional = (starts.firstOrNull() ?: line.timeMs) + span * index / word.length
                Unit(char.toString(), proportional)
            }
        }
        return words.mapIndexed { index, word -> Unit(word, starts[index]) }
    }

    private fun unspaced(c: Char): Boolean =
        c in '\u3400'..'\u9fff' || c in '\u3040'..'\u30ff' ||
            c in '\u0e00'..'\u0e7f' || c in '\u0e80'..'\u0eff' ||
            c in '\u1780'..'\u17ff' || c in '\u1000'..'\u109f'

    private val SPACE_RUN = Regex("""\\s+""")
    private const val VOWELS = "aeiouyàáâãäåæèéêëìíîïòóôõöøùúûüýÿœ"
}

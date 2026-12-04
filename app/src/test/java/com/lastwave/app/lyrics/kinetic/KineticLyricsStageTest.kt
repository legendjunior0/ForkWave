package com.lastwave.app.lyrics.kinetic

import com.google.common.truth.Truth.assertThat
import com.lastwave.app.data.lyrics.LyricLine
import org.junit.Test

class KineticLyricsStageTest {

    @Test
    fun buildKineticLrc_sortsAndFormatsCentisecondTimestamps() {
        val lrc = buildKineticLrc(
            listOf(
                LyricLine(timeMs = 65_439L, text = "  Hello there  "),
                LyricLine(timeMs = 2_345L, text = "Second line"),
                LyricLine(timeMs = -1L, text = "Ignore negative"),
                LyricLine(timeMs = 3_000L, text = "   "),
            ),
        )

        assertThat(lrc).isEqualTo(
            "[00:02.34] Second line\n[01:05.43] Hello there",
        )
    }

    @Test
    fun parser_expandsMultipleLineTimestampsAndIgnoresMetadata() {
        val lines = LrcParser.parse(
            """
            [ti:Example]
            [00:01.00][00:02.50]Hello <00:01.20>world
            """.trimIndent(),
        )

        assertThat(lines.map { it.timeMs }).containsExactly(1_000L, 2_500L).inOrder()
        assertThat(lines.map { it.text }).containsExactly("Hello world", "Hello world").inOrder()
    }

    @Test
    fun cueBuilder_groupsShortWordsAndLeavesLongWordsAlone() {
        val lines = LrcParser.parse(
            """
            [00:01.00]we are extraordinary now
            [00:04.00]next line
            """.trimIndent(),
        )

        val cues = CueBuilder.build(lines)

        assertThat(cues.take(3).map { it.text })
            .containsExactly("we are", "extraordinary", "now")
            .inOrder()
        assertThat(cues.zipWithNext().all { (first, second) -> first.endMs <= second.startMs }).isTrue()
    }

    @Test
    fun styleEngine_isStableForTheSameSeedAndCue() {
        val cue = Cue(text = "extraordinary", startMs = 1_000L, endMs = 2_000L, lineEnd = true)
        val first = StyleEngine.styleFor(cue, index = 3, seed = 42, previous = null)
        val second = StyleEngine.styleFor(cue, index = 3, seed = 42, previous = null)

        assertThat(second).isEqualTo(first)
    }
}

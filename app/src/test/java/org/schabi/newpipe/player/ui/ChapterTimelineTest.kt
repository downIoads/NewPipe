package org.schabi.newpipe.player.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamSegment
import org.schabi.newpipe.player.ui.ChapterTimeline.Chapter

class ChapterTimelineTest {
    @Test
    fun `chapter changes at the boundary in both directions and ends at playback duration`() {
        val timeline = ChapterTimeline(listOf(StreamSegment("A", 0), StreamSegment("B", 8)), 20_500)
        val first = Chapter("A", 0, 8000)
        val last = Chapter("B", 8000, 20_500)

        assertEquals(first, timeline.at(0))
        assertEquals(last, timeline.at(8000))
        assertEquals(last, timeline.at(20_500))
        assertEquals(first, timeline.at(7999))
        assertArrayEquals(floatArrayOf(8000f / 20_500), timeline.markers, 0f)
    }

    @Test
    fun `a late first chapter leaves the lead-in unlabeled`() {
        val timeline = ChapterTimeline(listOf(StreamSegment("A", 5)), 10_000)
        assertNull(timeline.at(4999))
        assertEquals(Chapter("A", 5000, 10_000), timeline.at(5000))
        assertArrayEquals(floatArrayOf(0.5f), timeline.markers, 0f)
    }

    @Test
    fun `invalid and repeated starts do not create extra dividers or shorten ranges`() {
        val timeline = ChapterTimeline(
            listOf(
                StreamSegment("B", 9),
                StreamSegment("A", 0),
                StreamSegment(" ", 4),
                StreamSegment("C", 9),
                StreamSegment("D", 10),
                StreamSegment("E", -1),
                StreamSegment("F", Int.MAX_VALUE)
            ),
            10_000
        )

        assertEquals(Chapter("A", 0, 9000), timeline.at(4000))
        assertEquals(Chapter("B", 9000, 10_000), timeline.at(9000))
        assertArrayEquals(floatArrayOf(0.9f), timeline.markers, 0f)
    }

    @Test
    fun `missing chapters or unknown duration produce no hint or markers`() {
        val noChapters = ChapterTimeline(emptyList(), 5000)
        val unknownDuration = ChapterTimeline(listOf(StreamSegment("A", 0)), -1)
        for (timeline in listOf(noChapters, unknownDuration)) {
            assertNull(timeline.at(0))
            assertEquals(0, timeline.markers.size)
        }
    }
}

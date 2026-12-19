package org.schabi.newpipe.player.ui

import org.schabi.newpipe.extractor.stream.StreamSegment

/** Chapter ranges and seek bar positions share the same playback duration. */
class ChapterTimeline(segments: List<StreamSegment>, durationMs: Int) {
    data class Chapter(val title: String, val startMs: Int, val endMs: Int)

    private val chapters: List<Chapter>
    val markers: FloatArray

    init {
        val valid = segments.filter {
            it.startTimeSeconds * 1000L in 0L until durationMs.toLong() && !it.title.isNullOrBlank()
        }.distinctBy { it.startTimeSeconds }.sortedBy { it.startTimeSeconds }

        chapters = valid.mapIndexed { index, segment ->
            val endMs = valid.getOrNull(index + 1)?.let { it.startTimeSeconds * 1000 } ?: durationMs
            Chapter(segment.title.trim(), segment.startTimeSeconds * 1000, endMs)
        }
        markers = chapters.filter { it.startMs > 0 }
            .map { it.startMs.toFloat() / durationMs }
            .toFloatArray()
    }

    fun at(positionMs: Int): Chapter? {
        val index = chapters.binarySearchBy(positionMs) { it.startMs }
        // Between boundaries, the current chapter is just before the insertion point.
        return chapters.getOrNull(if (index >= 0) index else -index - 2)
    }
}

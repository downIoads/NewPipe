/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.datasource

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.exoplayer2.upstream.ByteArrayDataSource
import com.google.android.exoplayer2.upstream.DataSource
import com.google.android.exoplayer2.upstream.DataSpec
import com.google.android.exoplayer2.upstream.HttpDataSource.InvalidResponseCodeException
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class YoutubeStreamRefreshTest {
    private fun url(itag: Int, signature: String) = Uri.parse(
        "https://test.googlevideo.com/videoplayback?itag=$itag&clen=25000000&lmt=1&sig=$signature"
    )

    private fun range(itag: Int) = DataSpec.Builder()
        .setUri(url(itag, "old"))
        .setPosition(972311)
        .setLength(161488)
        .setKey("original-$itag")
        .build()

    private class Source(private val status: (DataSpec) -> Int) : DataSource by ByteArrayDataSource(byteArrayOf(1)) {
        val opens = mutableListOf<DataSpec>()
        var closes = 0

        override fun open(dataSpec: DataSpec): Long {
            opens.add(dataSpec)
            val code = status(dataSpec)
            if (code != 200) {
                throw InvalidResponseCodeException(code, null, null, emptyMap(), dataSpec, byteArrayOf())
            }
            return dataSpec.length
        }

        override fun close() {
            closes++
        }
    }

    @Test
    fun concurrentForbiddenRangesShareRefreshAndLaterOpensUseFreshUrls() {
        val count = AtomicInteger()
        val refresh = YoutubeStreamRefresh {
            count.incrementAndGet()
            listOf(url(140, "new"), url(248, "new"))
        }
        val barrier = CyclicBarrier(3)
        val pool = Executors.newFixedThreadPool(3)
        try {
            // Audio and video DASH loaders plus the background video writer.
            val jobs = listOf(140, 248, 248).map { itag ->
                pool.submit {
                    val upstream = Source {
                        if (it.uri == url(itag, "old")) {
                            barrier.await(5, TimeUnit.SECONDS)
                            403
                        } else {
                            200
                        }
                    }
                    val source = refresh.wrap(upstream)
                    val request = range(itag)
                    assertEquals(request.length, source.open(request))
                    assertEquals(1, upstream.closes)
                    source.close()
                    source.open(request)
                    source.close()
                    assertEquals(3, upstream.opens.size)
                    upstream.opens.drop(1).forEach {
                        assertEquals(url(itag, "new"), it.uri)
                        assertEquals(request.position, it.position)
                        assertEquals(request.length, it.length)
                        assertEquals(request.key, it.key)
                    }
                }
            }
            jobs.forEach { it.get(10, TimeUnit.SECONDS) }
            assertEquals(1, count.get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun incompatibleFilesCannotReplaceCachedRanges() {
        val fresh = url(140, "new").toString()
        val refresh = YoutubeStreamRefresh {
            listOf(
                url(248, "new"),
                Uri.parse(fresh.replace("lmt=1", "lmt=2")),
                Uri.parse(fresh.replace("clen=25", "clen=26")),
                Uri.parse("$fresh&xtags=other")
            )
        }
        val upstream = Source { 403 }
        assertThrows(InvalidResponseCodeException::class.java) { refresh.wrap(upstream).open(range(140)) }
        assertEquals(1, upstream.opens.size)
    }

    @Test
    fun permanentFailureRetriesOnlyOnceAndThrottlesReextraction() {
        var count = 0
        val refresh = YoutubeStreamRefresh {
            count++
            listOf(url(140, "new"))
        }
        val upstream = Source { 403 }
        val source = refresh.wrap(upstream)
        repeat(2) {
            assertThrows(InvalidResponseCodeException::class.java) { source.open(range(140)) }
            source.close()
        }
        assertEquals(1, count)
        assertEquals(3, upstream.opens.size)
    }

    @Test
    fun otherStatusesAndSegmentedUrlsPassThrough() {
        val refresh = YoutubeStreamRefresh { throw AssertionError("Unexpected refresh") }
        val request = range(140)
        val segment = request.withUri(Uri.parse("${request.uri}&sq=8"))
        assertThrows(InvalidResponseCodeException::class.java) { refresh.wrap(Source { 403 }).open(segment) }
        assertThrows(InvalidResponseCodeException::class.java) { refresh.wrap(Source { 500 }).open(request) }
    }
}

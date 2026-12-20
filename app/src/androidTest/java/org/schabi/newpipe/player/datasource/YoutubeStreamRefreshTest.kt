/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.datasource

import android.content.Context
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.exoplayer2.upstream.ByteArrayDataSource
import com.google.android.exoplayer2.upstream.DataSource
import com.google.android.exoplayer2.upstream.DataSpec
import com.google.android.exoplayer2.upstream.HttpDataSource.HttpDataSourceException
import com.google.android.exoplayer2.upstream.HttpDataSource.InvalidResponseCodeException
import java.net.ConnectException
import java.net.SocketTimeoutException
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

    private fun routedRange(itag: Int, clusters: String = "sn-primary%2Csn-backup"): DataSpec {
        val request = range(itag)
        val primary = request.uri.buildUpon().authority("rr1---sn-primary.googlevideo.com").build()
        return request.withUri(Uri.parse("$primary&mn=$clusters&encoded=a%2Bb%3D"))
    }

    @Test
    fun timeoutSwitchesClusterAndSharesRouteAcrossTracks() {
        val refresh = YoutubeStreamRefresh { throw AssertionError("Unexpected refresh") }
        val request = routedRange(248)
        val upstream = Source {
            if (it.uri == request.uri) {
                throw HttpDataSourceException.createForIOException(
                    SocketTimeoutException(),
                    it,
                    HttpDataSourceException.TYPE_OPEN
                )
            }
            200
        }
        val source = refresh.wrap(upstream)
        assertEquals(request.length, source.open(request))
        assertEquals(1, upstream.closes)
        val retry = upstream.opens.last()
        assertEquals("rr1---sn-backup.googlevideo.com", retry.uri.host)
        assertEquals(request.uri.encodedQuery, retry.uri.encodedQuery)
        assertEquals(request.position, retry.position)
        assertEquals(request.length, retry.length)
        assertEquals(request.key, retry.key)
        source.close()

        val audio = Source { 200 }
        refresh.wrap(audio).open(routedRange(140))
        assertEquals(retry.uri.host, audio.opens.single().uri.host)
        assertEquals("140", audio.opens.single().uri.getQueryParameter("itag"))
    }

    @Test
    fun invalidOrMismatchedClustersUseFreshExtractionInstead() {
        for (clusters in listOf("sn-primary", "sn-other,sn-backup", "sn-primary,sn-evil%2Fexample.org")) {
            val request = routedRange(248, clusters)
            val fresh = url(248, "new")
            val upstream = Source {
                if (it.uri != fresh) throw ConnectException()
                200
            }
            val refresh = YoutubeStreamRefresh { listOf(fresh) }
            refresh.wrap(upstream).open(request)
            assertEquals(listOf(request.uri, fresh), upstream.opens.map { it.uri })
        }
    }

    @Test
    fun failedBackupRefreshesOnceAndDoesNotLoop() {
        val request = routedRange(248)
        val fresh = url(248, "new")
        val upstream = Source { throw SocketTimeoutException() }
        val refresh = YoutubeStreamRefresh { listOf(fresh) }
        assertThrows(SocketTimeoutException::class.java) { refresh.wrap(upstream).open(request) }
        assertEquals(3, upstream.opens.size)
        assertEquals(fresh, upstream.opens.last().uri)
    }

    @Test
    fun separateVideosRememberFailuresAcrossRestartsButUseTheirOwnAlternateAndExpire() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("test_youtube_cdn_health", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        var now = 100L
        try {
            val first = YoutubeStreamRefresh(YoutubeCdnHealth(prefs) { now }) { error("Unexpected refresh") }
            val request = routedRange(248)
            val upstream = Source {
                if (it.uri == request.uri) throw ConnectException()
                200
            }
            first.wrap(upstream).open(request)

            val next = routedRange(140, "sn-primary,sn-other")
            val health = YoutubeCdnHealth(prefs) { now }
            val second = YoutubeStreamRefresh(health) { error("Unexpected refresh") }
            val audio = Source { 200 }
            second.wrap(audio).open(next)
            assertEquals("rr1---sn-other.googlevideo.com", audio.opens.single().uri.host)
            assertEquals(next.uri.encodedQuery, audio.opens.single().uri.encodedQuery)

            now += TimeUnit.MINUTES.toMillis(15)
            val recovered = Source { 200 }
            second.wrap(recovered).open(next)
            assertEquals(next.uri, recovered.opens.single().uri)
        } finally {
            prefs.edit().clear().commit()
        }
    }

    @Test
    fun clusterNeedsTwoDistinctUnreachableHostsAndWorkingFallbacks() {
        val health = YoutubeCdnHealth()
        val primary = routedRange(248).uri
        val second = primary.buildUpon().authority("rr2---sn-primary.googlevideo.com").build()
        val third = primary.buildUpon().authority("rr3---sn-primary.googlevideo.com").build()
        val backup = primary.buildUpon().authority("rr1---sn-backup.googlevideo.com").build()
        repeat(2) { health.switched(primary, backup) }
        assertEquals(false, health.avoid(third))
        health.switched(second, backup)
        assertEquals(true, health.avoid(third))
        assertEquals(false, health.avoid(backup))
        health.switched(backup, primary)
        assertEquals(false, health.avoid(third))
        assertEquals(false, health.avoid(primary))
    }

    @Test
    fun rejectedPreferredAlternateFallsBackWithoutMarkingItUnreachable() {
        val health = YoutubeCdnHealth()
        val request = routedRange(248)
        val backup = request.uri.buildUpon().authority("rr1---sn-backup.googlevideo.com").build()
        health.switched(request.uri, backup)
        val refresh = YoutubeStreamRefresh(health) { error("Unexpected refresh") }
        val upstream = Source { if (it.uri == backup) 403 else 200 }
        refresh.wrap(upstream).open(request)
        assertEquals(listOf(backup, request.uri), upstream.opens.map { it.uri })
        assertEquals(false, health.avoid(backup))
    }
}

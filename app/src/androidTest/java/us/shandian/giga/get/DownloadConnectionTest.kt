/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.get

import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.player.datasource.YoutubeCdnHealth
import us.shandian.giga.service.DownloadManagerService

@RunWith(AndroidJUnit4::class)
class DownloadConnectionTest {
    private val url = "https://rr2---sn-primary.googlevideo.com/videoplayback?mn=sn-primary%2Csn-backup&sig=a%2Bb%3D"

    private class Request(url: String, val status: Int) : HttpURLConnection(URL(url)) {
        var attempts = 0

        override fun getResponseCode(): Int {
            attempts++
            if (status == 0) throw SocketTimeoutException()
            return status
        }

        override fun disconnect() = Unit
        override fun connect() = Unit
        override fun usingProxy() = false
    }

    @Test
    fun timeoutSwitchesHostAndPreservesMethodSignedQueryAndRange() {
        val health = YoutubeCdnHealth()
        val primary = Request(url, 0).apply {
            requestMethod = "HEAD"
            setRequestProperty("Range", "bytes=32-64")
            setRequestProperty("If-Range", "revision")
        }
        val result = DownloadConnection.connect(primary, health) { Request(it.toString(), 206) }
        assertEquals("rr2---sn-backup.googlevideo.com", result.url.host)
        assertEquals(primary.url.query, result.url.query)
        assertEquals("HEAD", result.requestMethod)
        assertEquals("bytes=32-64", result.getRequestProperty("Range"))
        assertEquals("revision", result.getRequestProperty("If-Range"))
        assertTrue(health.avoid(Uri.parse(url)))
        val next = Request(url, 206)
        val preferred = DownloadConnection.connect(next, health) { Request(it.toString(), 206) }
        assertEquals(0, next.attempts)
        assertEquals(result.url.host, preferred.url.host)
        assertEquals("GET", preferred.requestMethod)
        assertSame(next, DownloadConnection.connect(next, health) { Request(it.toString(), 403) })
    }

    @Test
    fun serverRejectionDoesNotMarkHostUnreachable() {
        val health = YoutubeCdnHealth()
        val primary = Request(url, 403)
        assertSame(primary, DownloadConnection.connect(primary, health) { Request(it.toString(), 206) })
        assertFalse(health.avoid(Uri.parse(url)))
    }

    @Test
    fun exhaustedTimeoutNotifiesQueueInsteadOfLeavingRunningMission() {
        val reported = CountDownLatch(1)
        var attempts = 0
        val mission = object : DownloadMission(arrayOf(url), null, 'a', null) {
            override fun openConnection(url: String, head: Boolean, start: Long, end: Long): HttpURLConnection {
                attempts++
                throw SocketTimeoutException()
            }
        }
        mission.running = true
        mission.mHandler = Handler(Looper.getMainLooper()) {
            if (it.what == DownloadManagerService.MESSAGE_ERROR) reported.countDown()
            true
        }
        DownloadInitializer(mission).run()
        assertTrue(reported.await(2, TimeUnit.SECONDS))
        assertEquals(4, attempts) // Initial request and three retries
        assertEquals(DownloadMission.ERROR_TIMEOUT, mission.errCode)
        assertFalse(mission.running)
    }
}

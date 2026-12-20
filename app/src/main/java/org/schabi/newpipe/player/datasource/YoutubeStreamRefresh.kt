/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.datasource

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import com.google.android.exoplayer2.upstream.DataSource
import com.google.android.exoplayer2.upstream.DataSpec
import com.google.android.exoplayer2.upstream.HttpDataSource.InvalidResponseCodeException
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection.HTTP_FORBIDDEN
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.schabi.newpipe.App
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.util.ExtractorHelper

/** Shared by one extraction's audio, video and whole-file cache loaders, upstream of the cache. */
class YoutubeStreamRefresh internal constructor(
    private val health: YoutubeCdnHealth = YoutubeCdnHealth(),
    private val reload: () -> List<Uri>
) {
    constructor(url: String, videoId: String) : this(YoutubeCdnHealth.shared, {
        val info = ExtractorHelper.getStreamInfo(ServiceList.YouTube.serviceId, url, true).blockingGet()
        check(info.id == videoId)
        (info.videoOnlyStreams + info.videoStreams + info.audioStreams)
            .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .map { Uri.parse(it.content) }
    })

    // DASH indexes and previously cached bytes are only valid for the same encoding and revision.
    // The CDN's opaque id and signature can change between extractions.
    private data class FileKey(val itag: String, val length: String, val modified: String, val tags: String?)

    private fun fileKey(uri: Uri): FileKey? {
        if (uri.host?.endsWith(".googlevideo.com") != true || uri.path != "/videoplayback" ||
            uri.getQueryParameter("sq") != null
        ) {
            return null
        }
        return FileKey(
            uri.getQueryParameter("itag") ?: return null,
            uri.getQueryParameter("clen") ?: return null,
            uri.getQueryParameter("lmt") ?: return null,
            uri.getQueryParameter("xtags")
        )
    }

    @Volatile
    private var replacements = emptyMap<FileKey, Uri>()
    private var retryAfterMs = 0L

    // Only failed opens wait for another loader's extraction. Normal opens never take this lock.
    @Synchronized
    private fun refresh(key: FileKey, failed: Uri): Uri? {
        replacements[key]?.takeIf { it != failed }?.let { return it }
        if (SystemClock.elapsedRealtime() < retryAfterMs || Thread.currentThread().isInterrupted) return null
        try {
            replacements = reload().mapNotNull { uri -> fileKey(uri)?.let { it to uri } }.toMap()
            return replacements[key]?.takeIf { it != failed }
        } catch (e: Exception) {
            Log.w(TAG, "Stream refresh failed: ${e.javaClass.simpleName}")
            return null
        } finally {
            retryAfterMs = SystemClock.elapsedRealtime() + 5_000
        }
    }

    private fun openRouted(upstream: DataSource, request: DataSpec): Long {
        val backup = health.alternate(request.uri)
        val avoidPrimary = health.avoid(request.uri)
        val preferred = backup?.takeIf { avoidPrimary && !health.avoid(it) }
        val first = preferred?.let { request.withUri(it) } ?: request
        if (preferred != null && request.position == 0L) {
            Log.i(TAG, "Skipping recently unreachable CDN ${request.uri.host} in favor of ${first.uri.host}")
        }

        try {
            return if ((backup != null || avoidPrimary) && upstream is YoutubeHttpDataSource) {
                upstream.openWithFastConnect(first)
            } else {
                upstream.open(first)
            }
        } catch (error: IOException) {
            if (backup == null || Thread.currentThread().isInterrupted) throw error
            // A remembered alternate may reject this video's URL. Give the original
            // a chance, but don't treat HTTP responses as evidence of a dead host.
            val unreachable = health.isConnectionFailure(error)
            if (!unreachable && !(preferred != null && error is InvalidResponseCodeException)) throw error
            upstream.close()
            val second = if (preferred != null) request else request.withUri(backup)
            Log.i(TAG, "Switching CDN ${first.uri.host} -> ${second.uri.host}")
            val length = if (preferred != null && upstream is YoutubeHttpDataSource) {
                upstream.openWithFastConnect(second)
            } else {
                upstream.open(second)
            }
            if (unreachable) health.switched(first.uri, second.uri)
            return length
        }
    }

    fun wrap(upstream: DataSource): DataSource = object : DataSource by upstream {
        override fun open(dataSpec: DataSpec): Long {
            val key = fileKey(dataSpec.uri) ?: return upstream.open(dataSpec)
            val request = replacements[key]?.let { dataSpec.withUri(it) } ?: dataSpec
            try {
                return openRouted(upstream, request)
            } catch (error: IOException) {
                val forbidden = error is InvalidResponseCodeException && error.responseCode == HTTP_FORBIDDEN
                if ((!forbidden && !health.isConnectionFailure(error)) || Thread.currentThread().isInterrupted) throw error
                upstream.close()
                val fresh = refresh(key, request.uri) ?: throw error
                // Retry once on the loader thread, preserving range, cache key and sample queues.
                val length = openRouted(upstream, dataSpec.withUri(fresh))
                val reason = if (forbidden) "403" else "connection failure"
                Log.i(TAG, "Recovered $reason itag=${key.itag} position=${dataSpec.position}")
                return length
            }
        }
    }

    private companion object {
        const val TAG = "YoutubeStreamRefresh"
    }
}

// Record a failed connection only after a different CDN endpoint actually worked.
// Keep hostname and time only. Never reuse another video's URL or extend a cooldown
// just because we skipped a server.
internal class YoutubeCdnHealth(
    private val preferences: SharedPreferences? = null,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val failures = preferences?.all.orEmpty().mapNotNull { (host, value) ->
        (value as? Long)?.let { host to it }
    }.toMap().toMutableMap()

    // YouTube lists the primary and alternate CDN clusters in mn. Keep the signed query
    // intact, and only substitute a cluster advertised for this exact HTTPS media URL.
    fun alternate(uri: Uri): Uri? {
        if (uri.scheme != "https" || uri.path != "/videoplayback" || uri.getQueryParameter("sq") != null) return null
        val host = CDN_HOST.matchEntire(uri.encodedAuthority ?: return null) ?: return null
        val clusters = uri.getQueryParameter("mn")?.split(',') ?: return null
        if (clusters.first() != host.groupValues[2]) return null
        val next = clusters.drop(1).firstOrNull { it != clusters.first() && CLUSTER.matches(it) } ?: return null
        return uri.buildUpon().authority("${host.groupValues[1]}---$next.googlevideo.com").build()
    }

    fun isConnectionFailure(error: IOException) = listOf(error, error.cause).any {
        it is SocketTimeoutException || it is ConnectException ||
            it is NoRouteToHostException || it is UnknownHostException
    }

    @Synchronized
    fun avoid(uri: Uri): Boolean {
        if (failures.isEmpty()) return false
        val host = uri.host ?: return false
        val cluster = host.substringAfter("---")
        val time = now()
        // One bad edge need not mean its siblings are down. Count distinct hosts,
        // not simultaneous audio and video timeouts on the same connection route.
        var siblings = 0
        for ((failed, at) in failures) {
            if (time - at !in 0 until COOLDOWN_MS) continue
            if (failed == host) return true
            if (failed.substringAfter("---") == cluster) {
                siblings++
                if (siblings >= 2) return true
            }
        }
        return false
    }

    @Synchronized
    fun switched(failed: Uri, working: Uri) {
        val from = failed.host ?: return
        val time = now()
        failures.remove(working.host)
        failures.entries.removeAll { time - it.value !in 0 until COOLDOWN_MS }
        failures[from] = time
        if (failures.size > MAX_HOSTS) failures.remove(failures.minBy { it.value }.key)
        val editor = preferences?.edit()?.clear() ?: return
        failures.forEach { (host, whenFailed) -> editor.putLong(host, whenFailed) }
        editor.apply()
    }

    companion object {
        val shared by lazy {
            YoutubeCdnHealth(App.getApp().getSharedPreferences("youtube_cdn_health", Context.MODE_PRIVATE))
        }
        private val CLUSTER = Regex("sn-[a-z0-9-]+")
        private val CDN_HOST = Regex("""(rr?[0-9]+)---($CLUSTER)\.googlevideo\.com""")
        private const val COOLDOWN_MS = 15 * 60 * 1000L
        private const val MAX_HOSTS = 32
    }
}

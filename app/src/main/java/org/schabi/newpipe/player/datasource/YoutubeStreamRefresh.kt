/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.datasource

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import com.google.android.exoplayer2.upstream.DataSource
import com.google.android.exoplayer2.upstream.DataSpec
import com.google.android.exoplayer2.upstream.HttpDataSource.InvalidResponseCodeException
import java.net.HttpURLConnection.HTTP_FORBIDDEN
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.util.ExtractorHelper

/** Shared by one extraction's audio, video and whole-file cache loaders, upstream of the cache. */
class YoutubeStreamRefresh internal constructor(private val reload: () -> List<Uri>) {
    constructor(url: String, videoId: String) : this({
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

    fun wrap(upstream: DataSource): DataSource = object : DataSource by upstream {
        override fun open(dataSpec: DataSpec): Long {
            val key = fileKey(dataSpec.uri) ?: return upstream.open(dataSpec)
            val request = replacements[key]?.let { dataSpec.withUri(it) } ?: dataSpec
            try {
                return upstream.open(request)
            } catch (error: InvalidResponseCodeException) {
                if (error.responseCode != HTTP_FORBIDDEN) throw error
                upstream.close()
                val fresh = refresh(key, request.uri) ?: throw error
                // Retry once on the loader thread, preserving range, cache key and sample queues.
                val length = upstream.open(dataSpec.withUri(fresh))
                Log.i(TAG, "Recovered 403 itag=${key.itag} position=${dataSpec.position}")
                return length
            }
        }
    }

    private companion object {
        const val TAG = "YoutubeStreamRefresh"
    }
}

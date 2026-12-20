/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.get

import android.net.Uri
import android.util.Log
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.schabi.newpipe.player.datasource.YoutubeCdnHealth

/** Open the same HEAD or byte-range request on the stream's advertised alternate if needed. */
internal object DownloadConnection {
    @JvmStatic
    @Throws(IOException::class)
    fun connect(original: HttpURLConnection): HttpURLConnection = connect(original, YoutubeCdnHealth.shared) { URL(it.toString()).openConnection() as HttpURLConnection }

    fun connect(
        original: HttpURLConnection,
        health: YoutubeCdnHealth,
        open: (Uri) -> HttpURLConnection
    ): HttpURLConnection {
        val primary = Uri.parse(original.url.toString())
        val alternate = health.alternate(primary) ?: return original
        val preferAlternate = health.avoid(primary) && !health.avoid(alternate)
        val backup = open(alternate).apply {
            requestMethod = original.requestMethod
            instanceFollowRedirects = original.instanceFollowRedirects
            original.requestProperties.forEach { (name, values) ->
                values.forEach { addRequestProperty(name, it) }
            }
        }
        val first = if (preferAlternate) backup else original
        val second = if (preferAlternate) original else backup
        first.connectTimeout = 500
        first.readTimeout = 10_000
        second.connectTimeout = 2_000
        second.readTimeout = 10_000
        val unreachable = try {
            val status = first.responseCode
            // A previously working alternate may reject a different video's signed URL.
            if (!preferAlternate || status < 400 || status == 416) return first
            false
        } catch (error: IOException) {
            if (!health.isConnectionFailure(error) || Thread.currentThread().isInterrupted) {
                first.disconnect()
                throw error
            }
            true
        }
        first.disconnect()
        Log.i("DownloadConnection", "Switching CDN ${first.url.host} -> ${second.url.host}")
        try {
            if (second.responseCode in 200..299 && unreachable) {
                if (preferAlternate) health.switched(alternate, primary) else health.switched(primary, alternate)
            }
            return second
        } catch (error: IOException) {
            second.disconnect()
            throw error
        }
    }
}

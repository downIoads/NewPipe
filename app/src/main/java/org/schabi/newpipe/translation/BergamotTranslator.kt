package org.schabi.newpipe.translation

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** Used only on the translation worker. Packs are downloaded once and published atomically. */
internal class BergamotTranslator(private val context: Context) {
    private val catalog by lazy {
        context.assets.open("translation-packs.json").bufferedReader().use { JSONObject(it.readText()) }
    }
    private val root = File(context.noBackupFilesDir, "translation-packs")
    private val client by lazy { OkHttpClient() }
    private val models = LinkedHashMap<String, Long>(4, 0.75f, true)

    fun translateComment(text: String, targetName: String): String? {
        val target = targets[targetName] ?: return null
        val input = text.toByteArray()
        val detected = detect(input)
        val source = when {
            detected == "zh" -> "zh-Hans"
            detected != "und" && detected != "un" -> detected
            text.any { it in '가'..'힣' } -> "ko"
            text.any { it in 'ぁ'..'ヿ' } -> "ja"
            else -> return null
        }
        if (source == target) return text
        val pairs = if (source == "en" || target == "en") {
            listOf("$source-$target")
        } else {
            listOf("$source-en", "en-$target")
        }
        if (pairs.any { !catalog.has(it) }) return null
        var output = input
        for (pair in pairs) {
            val handle = models[pair] ?: loadPair(pair)
            val start = SystemClock.elapsedRealtime()
            output = translate(handle, output)
            Log.i(TAG, "pair=$pair inferenceMs=${SystemClock.elapsedRealtime() - start}")
        }
        return output.toString(Charsets.UTF_8).takeIf { it.isNotBlank() }
    }

    private fun loadPair(pair: String): Long {
        val spec = catalog.getJSONObject(pair)
        val dir = File(root, "$pair-${spec.getString("version")}")
        if (!dir.isDirectory) downloadPack(dir, spec)
        if (models.size >= 2) {
            val oldest = models.entries.first()
            close(oldest.value)
            models.remove(oldest.key)
        }
        val start = SystemClock.elapsedRealtime()
        val model = load(dir.absolutePath.toByteArray(), spec.has("vocab"))
        Log.i(TAG, "pair=$pair openMs=${SystemClock.elapsedRealtime() - start}")
        models[pair] = model
        return model
    }

    private fun downloadPack(dir: File, spec: JSONObject) {
        val start = SystemClock.elapsedRealtime()
        val staging = File(root, "${dir.name}.partial")
        staging.mkdirs()
        try {
            for (kind in listOf("model", "lex", "vocab", "srcvocab", "trgvocab")) {
                val asset = spec.optJSONArray(kind) ?: continue
                val name = if (kind.endsWith("vocab")) "$kind.spm" else "$kind.bin"
                val url = "https://firefox-settings-attachments.cdn.mozilla.net/main-workspace/translations-models/" + asset.getString(0)
                val digest = MessageDigest.getInstance("SHA-256")
                val request = Request.Builder().url(url).build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("Language pack download failed (HTTP ${response.code})")
                    File(staging, name).outputStream().use { file ->
                        val size = java.security.DigestInputStream(response.body.byteStream(), digest).copyTo(file)
                        val hash = digest.digest().joinToString("") { "%02x".format(it) }
                        if (size != asset.getLong(2) || hash != asset.getString(1)) {
                            throw IOException("Incomplete or corrupt language pack")
                        }
                    }
                }
            }
            if (!staging.renameTo(dir)) throw IOException("Could not install language pack")
            Log.i(TAG, "pack=${dir.name} downloadMs=${SystemClock.elapsedRealtime() - start}")
        } finally {
            staging.deleteRecursively()
        }
    }

    fun release() {
        models.values.forEach { close(it) }
        models.clear()
    }

    companion object {
        private const val TAG = "BergamotTranslator"
        private val targets = mapOf(
            "English (US)" to "en", "English (UK)" to "en", "German" to "de", "French" to "fr",
            "Spanish" to "es", "Italian" to "it", "Portuguese" to "pt", "Dutch" to "nl", "Polish" to "pl",
            "Russian" to "ru", "Ukrainian" to "uk", "Turkish" to "tr", "Arabic" to "ar", "Hindi" to "hi",
            "Chinese (Simplified)" to "zh-Hans", "Japanese" to "ja", "Korean" to "ko"
        )

        init {
            System.loadLibrary("newpipe-bergamot")
        }

        @JvmStatic private external fun detect(input: ByteArray): String

        @JvmStatic private external fun load(directory: ByteArray, shared: Boolean): Long

        @JvmStatic private external fun translate(handle: Long, input: ByteArray): ByteArray

        @JvmStatic private external fun close(handle: Long)
    }
}

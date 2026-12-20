/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.content.Context
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.javascriptengine.JavaScriptSandbox
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.utils.JavaScript

/** Run large player scripts in a separate process without a WebView bridge. */
@RequiresApi(Build.VERSION_CODES.O)
class PlayerScriptEngine(private val context: Context) : JavaScript.CachedRunner {
    private var sandbox: JavaScriptSandbox? = null
    private var cleanup: Disposable? = null

    @Synchronized
    override fun run(code: String, functionName: String, vararg parameters: String): String? {
        check(Looper.myLooper() != Looper.getMainLooper())
        cleanup?.dispose()
        try {
            val engine = sandbox ?: connect()?.also { sandbox = it } ?: return null
            // Share the process during a burst of related requests, never the JS globals.
            engine.createIsolate().use { isolate ->
                val args = JSONArray(parameters.toList())
                val call = "this[${JSONObject.quote(functionName)}].apply(null, $args)"
                val result = isolate.evaluateJavaScriptAsync("$code\n;$call").get(5, TimeUnit.SECONDS)
                cleanup = Schedulers.io().scheduleDirect(::close, 30, TimeUnit.SECONDS)
                return result
            }
        } catch (e: InterruptedException) {
            close()
            Thread.currentThread().interrupt()
            throw e
        } catch (e: Exception) {
            close()
            Log.w("PlayerScriptEngine", "Sandbox unavailable, falling back to Rhino", e)
            return null
        }
    }

    private fun connect(): JavaScriptSandbox? {
        if (!JavaScriptSandbox.isSupported()) return null
        val connection = JavaScriptSandbox.createConnectedInstanceAsync(context)
        val engine = try {
            connection.get(3, TimeUnit.SECONDS)
        } finally {
            connection.cancel(false)
        }
        if (!engine.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT)) {
            engine.close()
            return null
        }
        return engine
    }

    @Synchronized
    private fun close() {
        sandbox?.close()
        sandbox = null
    }
}

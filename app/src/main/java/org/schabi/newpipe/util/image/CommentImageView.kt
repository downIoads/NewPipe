/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.image

import android.content.Context
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.AttributeSet
import android.util.Log
import androidx.appcompat.widget.AppCompatImageView
import com.github.penfeizhou.animation.loader.ByteBufferLoader
import com.github.penfeizhou.animation.webp.WebPDrawable
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.roundToInt
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.Image

/** An attachment below the comment text. Reserve its space before the first frame arrives. */
class CommentImageView(context: Context, attrs: AttributeSet) : AppCompatImageView(context, attrs) {
    private var url: String? = null
    private var call: Call? = null
    private var aspect = 1f

    fun bind(images: List<Image>) {
        val next = ImageStrategy.choosePreferredImage(images)
        if (url == next) return
        clearImage()
        url = next
        visibility = if (next == null) GONE else VISIBLE
        val image = images.firstOrNull { it.url == next } ?: return
        aspect = if (image.width > 0 && image.height > 0) image.width.toFloat() / image.height else 1f
        requestLayout()
        if (isAttachedToWindow) load()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val width = resolveSize((minOf(248f, 180f * aspect) * density).roundToInt(), widthMeasureSpec)
        setMeasuredDimension(width, resolveSize((width / aspect).roundToInt(), heightMeasureSpec))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        load()
    }

    override fun onDetachedFromWindow() {
        clearImage()
        super.onDetachedFromWindow()
    }

    private fun clearImage() {
        call?.cancel()
        call = null
        (drawable as? Animatable)?.stop()
        setImageDrawable(null)
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        val animation = drawable as? Animatable ?: return
        if (!isVisible) {
            animation.stop()
        } else if (!animation.isRunning) {
            animation.start()
        }
    }

    private fun load() {
        val source = url ?: return
        if (call != null || drawable != null) return
        val httpUrl = source.toHttpUrlOrNull()
        if (httpUrl == null) {
            showError()
            return
        }
        val request = PicassoHelper.newImageCall(httpUrl)
        call = request
        request.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = show(call, null)

            override fun onResponse(call: Call, response: Response) {
                val image = try {
                    response.use {
                        val input = it.body.source()
                        if (!it.isSuccessful || input.request(MAX_BYTES + 1)) null else decode(input.readByteArray())
                    }
                } catch (e: Exception) {
                    Log.w("CommentImage", "Cannot decode attachment", e)
                    null
                }
                show(call, image)
            }
        })
    }

    private fun show(request: Call, image: Drawable?) {
        post {
            if (request !== call) return@post
            call = null
            if (image == null) {
                showError()
            } else {
                contentDescription = context.getString(R.string.comment_image)
                setImageDrawable(image)
                if (isShown && windowVisibility == VISIBLE) (image as? Animatable)?.start()
            }
        }
    }

    private fun showError() {
        setImageResource(R.drawable.ic_info_outline)
        contentDescription = context.getString(R.string.comment_image_unavailable)
    }

    private fun decode(bytes: ByteArray): Drawable {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
            val image = ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                val size = maxOf(info.size.width, info.size.height)
                if (size > 1024) decoder.setTargetSampleSize((size + 1023) / 1024)
            }
            if (image is AnimatedImageDrawable) image.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
            return image
        }

        // YouTube serves GIF comments as animated WebP.
        return WebPDrawable(object : ByteBufferLoader() {
            override fun getByteBuffer(): ByteBuffer = ByteBuffer.wrap(bytes)
        }).apply { setLoopLimit(0) }
    }

    private companion object {
        const val MAX_BYTES = 8L * 1024 * 1024
    }
}

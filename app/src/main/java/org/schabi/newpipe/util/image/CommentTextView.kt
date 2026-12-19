/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LevelListDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ImageSpan
import android.util.AttributeSet
import com.squareup.picasso.Picasso
import com.squareup.picasso.Target
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.views.NewPipeTextView

/** Apply emoji after linkification, including when expanding or switching translations. */
class CommentTextView(context: Context, attrs: AttributeSet) : NewPipeTextView(context, attrs) {
    // Picasso holds Targets weakly. Keep one drawable per distinct shortcode for this binding.
    private val targets = mutableMapOf<String, Emoji>()
    private val requestTag = Any()

    fun bindEmojis(emojis: Map<String, List<Image>>) {
        if (targets.isNotEmpty()) {
            PicassoHelper.cancelTag(requestTag)
            targets.clear()
        }
        emojis.forEach { (code, images) ->
            if (code.isBlank()) return@forEach
            val url = ImageStrategy.choosePreferredImage(images) ?: return@forEach
            val emoji = Emoji(code)
            targets[code] = emoji
            PicassoHelper.loadEmoji(url).tag(requestTag).resize(lineHeight, lineHeight).centerInside().into(emoji)
        }
    }

    override fun setText(text: CharSequence?, type: BufferType?) {
        // TextView calls setText from its constructor, before targets is initialized.
        if (text.isNullOrEmpty() || targets.isNullOrEmpty()) {
            super.setText(text, type)
            return
        }
        val styled = SpannableStringBuilder(text)
        for ((code, emoji) in targets) {
            var start = styled.indexOf(code)
            while (start >= 0) {
                val end = start + code.length
                if (styled.getSpans(start, end, ImageSpan::class.java).isEmpty()) {
                    styled.setSpan(ImageSpan(emoji, code), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                start = styled.indexOf(code, end)
            }
        }
        super.setText(styled, type)
    }

    private inner class Emoji(val code: String) : LevelListDrawable(), Target {
        init {
            val size = (textSize * 1.15f).toInt()
            setBounds(0, 0, size, size)
        }

        override fun onBitmapLoaded(bitmap: Bitmap, from: Picasso.LoadedFrom) {
            addLevel(0, 0, BitmapDrawable(resources, bitmap))
            invalidate()
        }

        override fun onBitmapFailed(e: Exception?, errorDrawable: Drawable?) {
            // Fall back to the original, copyable shortcode.
            if (targets[code] !== this) return
            targets.remove(code)
            val fallback = SpannableStringBuilder(text)
            fallback.getSpans(0, fallback.length, ImageSpan::class.java)
                .filter { it.drawable === this }
                .forEach { fallback.removeSpan(it) }
            text = fallback
        }

        override fun onPrepareLoad(placeHolderDrawable: Drawable?) = Unit
    }
}

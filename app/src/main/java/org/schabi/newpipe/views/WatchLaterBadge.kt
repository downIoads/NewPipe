package org.schabi.newpipe.views

import android.content.Context
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.view.isVisible
import androidx.lifecycle.Observer
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.stream.StreamKey

class WatchLaterBadge(context: Context, attrs: AttributeSet) : AppCompatImageView(context, attrs) {
    private val members by lazy { NewPipeDatabase.getInstance(context).watchLaterStreams }
    private var stream: StreamKey? = null
    private val observer = Observer<Set<StreamKey>> { isVisible = stream in it }

    fun bind(serviceId: Int, url: String) {
        stream = StreamKey(serviceId, url)
        isVisible = members.value?.contains(stream) == true
        if (isAttachedToWindow) members.observeForever(observer)
    }

    fun clear() {
        if (stream != null) members.removeObserver(observer)
        stream = null
        isVisible = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (stream != null) members.observeForever(observer)
    }

    override fun onDetachedFromWindow() {
        if (stream != null) members.removeObserver(observer)
        super.onDetachedFromWindow()
    }
}

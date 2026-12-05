package org.schabi.newpipe.local.holder;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import org.schabi.newpipe.R;
import org.schabi.newpipe.database.LocalItem;
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry;
import org.schabi.newpipe.database.stream.model.StreamEntity;
import org.schabi.newpipe.extractor.stream.ContentAvailability;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.ktx.ViewUtils;
import org.schabi.newpipe.local.LocalItemBuilder;
import org.schabi.newpipe.local.history.HistoryRecordManager;
import org.schabi.newpipe.util.DependentPreferenceHelper;
import org.schabi.newpipe.util.Localization;
import org.schabi.newpipe.util.StreamTypeUtil;
import org.schabi.newpipe.util.image.PicassoHelper;
import org.schabi.newpipe.views.AnimatedProgressBar;
import org.schabi.newpipe.views.WatchLaterBadge;

import java.time.format.DateTimeFormatter;
import java.time.OffsetDateTime;
import java.util.concurrent.TimeUnit;

public class LocalPlaylistStreamItemHolder extends LocalItemHolder {
    private final WatchLaterBadge watchLaterBadge;
    public final ImageView itemThumbnailView;
    public final TextView itemVideoTitleView;
    private final TextView itemAdditionalDetailsView;
    public final TextView itemDurationView;
    private final View itemHandleView;
    private final AnimatedProgressBar itemProgressView;
    private final Handler scheduledTextHandler = new Handler(Looper.getMainLooper());
    private StreamEntity boundScheduledStream;
    private final Runnable scheduledTextUpdater = this::updateScheduledText;

    LocalPlaylistStreamItemHolder(final LocalItemBuilder infoItemBuilder, final int layoutId,
                                  final ViewGroup parent) {
        super(infoItemBuilder, layoutId, parent);

        watchLaterBadge = itemView.findViewById(R.id.itemWatchLaterView);
        itemThumbnailView = itemView.findViewById(R.id.itemThumbnailView);
        itemVideoTitleView = itemView.findViewById(R.id.itemVideoTitleView);
        itemAdditionalDetailsView = itemView.findViewById(R.id.itemAdditionalDetails);
        itemDurationView = itemView.findViewById(R.id.itemDurationView);
        itemHandleView = itemView.findViewById(R.id.itemHandle);
        itemProgressView = itemView.findViewById(R.id.itemProgressView);
    }

    public LocalPlaylistStreamItemHolder(final LocalItemBuilder infoItemBuilder,
                                         final ViewGroup parent) {
        this(infoItemBuilder, R.layout.list_stream_playlist_item, parent);
    }

    @Override
    public void updateFromItem(final LocalItem localItem,
                               final HistoryRecordManager historyRecordManager,
                               final DateTimeFormatter dateTimeFormatter) {
        if (!(localItem instanceof PlaylistStreamEntry)) {
            return;
        }
        final PlaylistStreamEntry item = (PlaylistStreamEntry) localItem;

        final StreamEntity stream = item.getStreamEntity();
        if (itemBuilder.shouldShowWatchLaterBadge()) {
            watchLaterBadge.bind(stream.getServiceId(), stream.getUrl());
        } else {
            watchLaterBadge.clear();
        }
        itemVideoTitleView.setText(stream.getTitle());
        final boolean isLive = StreamTypeUtil.isLiveStream(stream.getStreamType());
        final boolean isUpcoming = stream.getContentAvailability()
                == ContentAvailability.UPCOMING;
        scheduledTextHandler.removeCallbacks(scheduledTextUpdater);
        boundScheduledStream = stream;
        updateScheduledText();
        if (isLive && !isUpcoming) {
            final String uploaderName = Localization.truncateChannelName(stream.getUploader());
            final Long viewers = stream.getViewCount();
            final String watching = viewers == null || viewers < 0 ? ""
                    : stream.getStreamType() == StreamType.AUDIO_LIVE_STREAM
                    ? Localization.listeningCount(itemBuilder.getContext(), viewers)
                    : Localization.shortWatchingCount(itemBuilder.getContext(), viewers);
            itemAdditionalDetailsView.setText(TextUtils.isEmpty(watching)
                    ? uploaderName : uploaderName + "\n" + watching);
        }

        itemProgressView.setVisibility(View.GONE);
        if (isUpcoming) {
            itemDurationView.setText(R.string.feed_show_upcoming);
            itemDurationView.setBackgroundColor(ContextCompat.getColor(itemBuilder.getContext(),
                    R.color.duration_background_color));
            itemDurationView.setVisibility(View.VISIBLE);
        } else if (isLive) {
            itemDurationView.setText(R.string.duration_live);
            itemDurationView.setBackgroundColor(ContextCompat.getColor(itemBuilder.getContext(),
                    R.color.live_duration_background_color));
            itemDurationView.setVisibility(View.VISIBLE);
        } else if (stream.getDuration() > 0) {
            itemDurationView.setText(Localization
                    .getDurationString(item.getStreamEntity().getDuration()));
            itemDurationView.setBackgroundColor(ContextCompat.getColor(itemBuilder.getContext(),
                    R.color.duration_background_color));
            itemDurationView.setVisibility(View.VISIBLE);

            if (DependentPreferenceHelper.getPositionsInListsEnabled(itemProgressView.getContext())
                    && item.getProgressMillis() > 0) {
                itemProgressView.setVisibility(View.VISIBLE);
                itemProgressView.setMax((int) item.getStreamEntity().getDuration());
                itemProgressView.setProgress((int) TimeUnit.MILLISECONDS
                        .toSeconds(item.getProgressMillis()));
            } else {
                itemProgressView.setVisibility(View.GONE);
            }
        } else {
            itemDurationView.setVisibility(View.GONE);
        }

        // Default thumbnail is shown on error, while loading and if the url is empty
        PicassoHelper.loadThumbnail(item.getStreamEntity().getThumbnailUrl())
                .into(itemThumbnailView);

        itemView.setOnClickListener(view -> {
            if (itemBuilder.getOnItemSelectedListener() != null) {
                itemBuilder.getOnItemSelectedListener().selected(item);
            }
        });

        itemView.setLongClickable(true);
        itemView.setOnLongClickListener(view -> {
            if (itemBuilder.getOnItemSelectedListener() != null) {
                itemBuilder.getOnItemSelectedListener().held(item);
            }
            return true;
        });

        itemHandleView.setOnTouchListener(getOnTouchListener(item));
    }

    @Override
    public void updateState(final LocalItem localItem,
                            final HistoryRecordManager historyRecordManager) {
        if (!(localItem instanceof PlaylistStreamEntry)) {
            return;
        }
        final PlaylistStreamEntry item = (PlaylistStreamEntry) localItem;

        if (DependentPreferenceHelper.getPositionsInListsEnabled(itemProgressView.getContext())
                && item.getProgressMillis() > 0 && item.getStreamEntity().getDuration() > 0
                && !StreamTypeUtil.isLiveStream(item.getStreamEntity().getStreamType())
                && item.getStreamEntity().getContentAvailability()
                != ContentAvailability.UPCOMING) {
            itemProgressView.setMax((int) item.getStreamEntity().getDuration());
            if (itemProgressView.getVisibility() == View.VISIBLE) {
                itemProgressView.setProgressAnimated((int) TimeUnit.MILLISECONDS
                        .toSeconds(item.getProgressMillis()));
            } else {
                itemProgressView.setProgress((int) TimeUnit.MILLISECONDS
                        .toSeconds(item.getProgressMillis()));
                ViewUtils.animate(itemProgressView, true, 500);
            }
        } else if (itemProgressView.getVisibility() == View.VISIBLE) {
            ViewUtils.animate(itemProgressView, false, 500);
        }
    }

    @Override
    public void clear() {
        scheduledTextHandler.removeCallbacks(scheduledTextUpdater);
        boundScheduledStream = null;
    }

    private void updateScheduledText() {
        final StreamEntity stream = boundScheduledStream;
        if (stream == null) {
            return;
        }

        final String uploaderName = Localization.truncateChannelName(stream.getUploader());
        final boolean isUpcoming = stream.getContentAvailability()
                == ContentAvailability.UPCOMING;
        final String uploadDate = Localization.relativeTimeShortWithDate(
                itemBuilder.getContext(), stream.getUploadDate(), stream.getTextualUploadDate());
        if (isUpcoming) {
            if (stream.getUploadDate() != null
                    && stream.getUploadDate().isAfter(OffsetDateTime.now())
                    && !TextUtils.isEmpty(uploadDate)) {
                itemAdditionalDetailsView.setText(Localization.highlightScheduled(
                        itemBuilder.getContext(), uploaderName + "\n" + uploadDate));
            } else {
                itemAdditionalDetailsView.setText(uploaderName);
            }
        } else if (!StreamTypeUtil.isLiveStream(stream.getStreamType())
                && !TextUtils.isEmpty(uploadDate)) {
            itemAdditionalDetailsView.setText(Localization.highlightScheduled(
                    itemBuilder.getContext(), uploaderName + "\n" + uploadDate));
        } else if (!StreamTypeUtil.isLiveStream(stream.getStreamType())) {
            itemAdditionalDetailsView.setText(uploaderName);
        }

        scheduledTextHandler.removeCallbacks(scheduledTextUpdater);
        if (stream.getUploadDate() != null) {
            final long delay = Localization.scheduledCountdownUpdateDelayMillis(
                    stream.getUploadDate());
            if (delay >= 0L) {
                scheduledTextHandler.postDelayed(scheduledTextUpdater, delay);
            }
        }
    }

    private View.OnTouchListener getOnTouchListener(final PlaylistStreamEntry item) {
        return (view, motionEvent) -> {
            view.performClick();
            if (itemBuilder != null && itemBuilder.getOnItemSelectedListener() != null
                    && motionEvent.getActionMasked() == MotionEvent.ACTION_DOWN) {
                itemBuilder.getOnItemSelectedListener().drag(item,
                        LocalPlaylistStreamItemHolder.this);
            }
            return false;
        };
    }
}

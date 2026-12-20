package org.schabi.newpipe.download;

import static org.schabi.newpipe.extractor.stream.DeliveryMethod.PROGRESSIVE_HTTP;

import android.content.Context;

import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.Stream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.VideoStream;
import org.schabi.newpipe.util.ListHelper;

import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Choose downloadable sources independently of playback resolution and data-saving limits. */
final class DownloadStreams {
    private static final Pattern RESOLUTION = Pattern.compile("^(\\d{1,5})p(\\d{1,3})?");
    private static final Comparator<VideoStream> VIDEO_QUALITY = Comparator
            .comparingInt((VideoStream video) -> dimension(video, 1))
            .thenComparingInt(video -> dimension(video, 2))
            .thenComparingInt(VideoStream::getBitrate);

    final VideoStream video;
    final Stream audio;
    final AudioStream companion;

    static DownloadStreams select(final Context context, final StreamInfo info) {
        final List<List<AudioStream>> tracks = ListHelper.getGroupedAudioStreams(context,
                info.getAudioStreams().stream().filter(DownloadStreams::supported)
                        .collect(Collectors.toList()));
        final int track = ListHelper.getDefaultAudioTrackGroup(context, tracks);
        return new DownloadStreams(info.getVideoStreams(), info.getVideoOnlyStreams(),
                track < 0 ? List.of() : tracks.get(track));
    }

    DownloadStreams(final List<VideoStream> combined, final List<VideoStream> videoOnly,
                    final List<AudioStream> track) {
        final AudioStream bestAudio = track.stream().filter(DownloadStreams::supported)
                .max(Comparator.comparingInt(DownloadStreams::bitrate)).orElse(null);
        final VideoStream muxed = combined.stream().filter(DownloadStreams::supported)
                .max(VIDEO_QUALITY).orElse(null);
        final VideoStream separate = videoOnly.stream().filter(DownloadStreams::supported)
                .max(VIDEO_QUALITY).orElse(null);

        // Prefer a complete download over a silent one if no companion track is available.
        if (muxed == null || (separate != null && bestAudio != null
                && VIDEO_QUALITY.compare(separate, muxed) >= 0)) {
            video = separate;
            companion = bestAudio;
        } else {
            video = muxed;
            companion = null;
        }
        // Some services only supply combined files. FFmpeg can extract their audio.
        audio = bestAudio == null ? muxed : bestAudio;
    }

    private static boolean supported(final Stream stream) {
        return stream.isUrl() && stream.getDeliveryMethod() == PROGRESSIVE_HTTP;
    }

    private static int bitrate(final AudioStream stream) {
        return stream.getBitrate() > 0 ? stream.getBitrate() : stream.getAverageBitrate() * 1000;
    }

    private static int dimension(final VideoStream stream, final int group) {
        // Resolution labels also work for portrait videos and services without an itag.
        final Matcher label = RESOLUTION.matcher(stream.getResolution());
        if (label.find() && label.group(group) != null) {
            return Integer.parseInt(label.group(group));
        }
        return group == 1 ? stream.getHeight() : stream.getFps();
    }
}

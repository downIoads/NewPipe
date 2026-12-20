package us.shandian.giga.postprocessing;

import android.os.Build;

import androidx.annotation.RequiresApi;

import com.arthenica.ffmpegkit.FFmpegKitConfig;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;

import org.schabi.newpipe.App;
import org.schabi.newpipe.R;
import org.schabi.newpipe.streams.io.SharpStream;

import java.io.FileInputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import us.shandian.giga.get.DownloadMission;

/** Read the mission's concatenated tracks as separate, seekable inputs. */
final class MediaConverter extends Postprocessing {
    private static final long serialVersionUID = 1L;

    MediaConverter() {
        super(false, true, ALGORITHM_FFMPEG);
    }

    @Override
    public int getStatusText(final char kind) {
        return kind == 'a' ? R.string.download_converting_mp3 : R.string.download_muxing_mkv;
    }

    @Override
    @RequiresApi(Build.VERSION_CODES.N)
    public void run(final DownloadMission mission) throws IOException {
        final long size;
        try (SharpStream input = mission.storage.getStream()) {
            size = input.length();
        }
        mission.done = 0;
        mission.length = size;
        final double durationMs = streamInfo.getDuration() * 1000.0;
        mission.unknownLength = durationMs <= 0;

        try {
            final List<String> args = new ArrayList<>(List.of("-nostdin", "-y", "-loglevel",
                    "error", "-xerror", "-stats_period", "0.3"));
            for (int i = 0; i < mission.offsets.length; i++) {
                final long start = mission.offsets[i];
                final long end = i + 1 == mission.offsets.length ? size : mission.offsets[i + 1];
                final String path = mission.storage.isDirect()
                        ? mission.storage.getUri().getPath()
                        : FFmpegKitConfig.getSafParameterForRead(App.getApp(),
                                mission.storage.getUri());
                args.addAll(List.of("-protocol_whitelist", "subfile,file,saf",
                        "-format_whitelist", "mov,mp4,m4a,3gp,3g2,mj2,matroska,webm,ogg,mp3,"
                                + "aac,flac,wav,mpegts,mpeg,avi,flv",
                        "-i", "subfile,,start," + start + ",end," + end + ",,:" + path));
            }
            if (mission.kind == 'a') {
                args.addAll(List.of("-map", "0:a:0", "-c:a", "libmp3lame",
                        "-b:a", "320k", "-ac", "2", "-f", "mp3"));
            } else {
                args.addAll(List.of("-map", "0:v:0", "-map",
                        mission.urls.length == 2 ? "1:a:0" : "0:a:0?",
                        "-c", "copy", "-f", "matroska"));
            }
            args.addAll(List.of("-metadata", "title=" + streamInfo.getName(),
                    "-metadata", "artist=" + streamInfo.getUploaderName(), tempFile.getPath()));

            // FFmpegKit retains recent sessions. Avoid keeping their missions alive.
            final WeakReference<DownloadMission> active = new WeakReference<>(mission);
            final FFmpegSession session = FFmpegSession.create(args.toArray(new String[0]),
                    null, null, stats -> {
                        final DownloadMission target = active.get();
                        if (target != null && durationMs > 0) {
                            final double fraction = Math.min(1, stats.getTime() / durationMs);
                            target.done = Math.max(target.done, (long) (size * 0.9 * fraction));
                        }
                    });
            FFmpegKitConfig.ffmpegExecute(session);
            active.clear();
            if (!ReturnCode.isSuccess(session.getReturnCode()) || tempFile.length() == 0) {
                throw new IOException("Media conversion failed: " + session.getAllLogsAsString());
            }

            // Only overwrite the inputs once the container has been finalized successfully.
            final long outputSize = tempFile.length();
            mission.unknownLength = false;
            try (FileInputStream input = new FileInputStream(tempFile);
                 SharpStream output = mission.storage.getStream()) {
                final byte[] buffer = new byte[256 * 1024];
                long copied = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                    copied += count;
                    mission.done = (long) (size * (0.9 + 0.1 * copied / outputSize));
                }
                output.setLength(outputSize);
            }
            mission.length = outputSize;
            mission.done = outputSize;
        } catch (final Error error) {
            // FFmpegKit wraps UnsatisfiedLinkError in a plain Error on first load.
            if (error instanceof LinkageError || error.getCause() instanceof LinkageError) {
                throw new IOException("Cannot load FFmpeg", error);
            }
            throw error;
        } finally {
            cleanupTemporalDir();
        }
    }
}

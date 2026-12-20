package org.schabi.newpipe.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.core.content.FileProvider;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFprobeKit;
import com.arthenica.ffmpegkit.MediaInformation;
import com.arthenica.ffmpegkit.ReturnCode;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.extractor.stream.VideoStream;
import org.schabi.newpipe.streams.io.StoredDirectoryHelper;
import org.schabi.newpipe.streams.io.StoredFileHelper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import us.shandian.giga.get.DownloadMission;
import us.shandian.giga.postprocessing.Postprocessing;
import us.shandian.giga.service.DownloadManagerService;

@RunWith(AndroidJUnit4.class)
public class MediaDownloadTest {
    private final Context context = ApplicationProvider.getApplicationContext();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder(context.getCacheDir());

    private VideoStream video(final String label, final boolean separate) {
        return new VideoStream.Builder().setId(label).setContent(label, true)
                .setIsVideoOnly(separate).setResolution(label).build();
    }

    private AudioStream audio(final int rate, final DeliveryMethod method) {
        return new AudioStream.Builder().setId("audio").setContent("audio", true)
                .setDeliveryMethod(method).setAverageBitrate(rate).build();
    }

    @Test
    public void selectsBestProgressiveTracksAndFallsBackToCombined() {
        final VideoStream best = video("2160p60", true);
        final VideoStream combined = video("720p", false);
        final AudioStream sound = audio(192, DeliveryMethod.PROGRESSIVE_HTTP);
        final List<VideoStream> separate = List.of(video("1080p60", true), best,
                video("2160p", true));
        final DownloadStreams selected = new DownloadStreams(List.of(combined), separate,
                List.of(audio(96, DeliveryMethod.PROGRESSIVE_HTTP), sound,
                        audio(320, DeliveryMethod.HLS)));
        assertSame(best, selected.video);
        assertSame(sound, selected.companion);
        assertSame(sound, selected.audio);

        final DownloadStreams fallback = new DownloadStreams(List.of(combined), separate,
                List.of());
        assertSame(combined, fallback.video);
        assertSame(combined, fallback.audio);
        assertNull(fallback.companion);
    }

    @Test
    public void preservesExtensionAndWholeCharactersInLongNames() {
        final String prefix = "a".repeat(238);
        assertEquals(prefix + ".mp3", DownloadDialog.outputName(prefix + "音楽", true));
        assertEquals("a_b.mkv", DownloadDialog.outputName("a/b", false));
        assertEquals("音楽 _ 01_02.mp3", DownloadDialog.outputName("音楽 :?* 01|02", true));
    }

    @Test
    public void removesInterruptedConversionOutputAfterReload() throws Exception {
        final Postprocessing converter = Postprocessing.getAlgorithm(
                Postprocessing.ALGORITHM_FFMPEG, null, null);
        converter.setTemporalDir(folder.getRoot());
        final File metadata = folder.newFile("metadata");
        try (ObjectOutputStream out = new ObjectOutputStream(new FileOutputStream(metadata))) {
            out.writeObject(converter);
        }
        final var tempField = Postprocessing.class.getDeclaredField("tempFile");
        tempField.setAccessible(true);
        final File scratch = (File) tempField.get(converter);
        assertTrue(scratch.createNewFile());
        try (var in = new ObjectInputStream(Files.newInputStream(metadata.toPath()))) {
            final Postprocessing restored = (Postprocessing) in.readObject();
            restored.setTemporalDir(folder.getRoot());
            restored.cleanupTemporalDir();
        }
        assertFalse(scratch.exists());
    }

    @Test
    public void leavesExistingDownloadIntact() throws Exception {
        final File original = folder.newFile("example.mkv");
        Files.write(original.toPath(), new byte[]{42});
        final StoredDirectoryHelper dir = new StoredDirectoryHelper(context,
                Uri.fromFile(folder.getRoot()), "video");
        final StoredFileHelper next = dir.createUniqueFile(original.getName(), "video/x-matroska");
        assertNotNull(next);
        assertEquals("example(1).mkv", next.getName());
        assertEquals(1, original.length());
    }

    @Test
    public void staleDiscardCannotRemoveCompletedDownload() throws Exception {
        final File file = folder.newFile("finished.mp3");
        Files.write(file.toPath(), new byte[]{42});
        final StoredFileHelper storage = new StoredFileHelper(context, null,
                Uri.fromFile(file), "audio");
        final DownloadMission mission = new DownloadMission(new String[]{"test"},
                storage, 'a', null);
        assertTrue(mission.canDiscard());

        // A discard scheduled before completion may run after the undo timeout.
        mission.current = mission.urls.length;
        assertFalse(mission.canDiscard());
        mission.discardPartialDownload();
        assertFalse(StoredFileHelper.deletePartialFile(mission));
        assertEquals(1, file.length());
    }

    @Test
    public void onlyStoppedPartialDownloadsCanBeDiscarded() throws Exception {
        final File file = folder.newFile("partial.mkv");
        final StoredFileHelper storage = new StoredFileHelper(context, null,
                Uri.fromFile(file), "video");
        final DownloadMission mission = new DownloadMission(new String[]{"test"},
                storage, 'v', null);
        final File metadata = folder.newFile("metadata");
        mission.metadata = metadata;
        mission.mHandler = new Handler(Looper.getMainLooper());
        mission.running = true;
        mission.discardPartialDownload();
        assertTrue(file.exists());
        assertTrue(metadata.exists());

        mission.running = false;
        mission.discardPartialDownload();
        assertFalse(file.exists());
        assertFalse(metadata.exists());
    }

    private void generate(final String source, final String codec, final File target) {
        final var result = FFmpegKit.executeWithArguments(new String[]{"-y", "-loglevel", "error",
                "-f", "lavfi", "-i", source, "-c", codec, target.getPath()});
        assertTrue(result.getAllLogsAsString(), ReturnCode.isSuccess(result.getReturnCode()));
    }

    private MediaInformation convert(final File file, final long split) throws Exception {
        final Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".provider",
                file);
        final StoredFileHelper storage = new StoredFileHelper(context, null, uri, "test");
        final StreamInfo info = new StreamInfo(0, "test", "test", StreamType.VIDEO_STREAM,
                "test", "Title with spaces", 0);
        info.setDuration(2);
        final Postprocessing converter = Postprocessing.getAlgorithm(
                Postprocessing.ALGORITHM_FFMPEG, null, info);
        converter.setTemporalDir(folder.getRoot());
        final DownloadMission mission = new DownloadMission(new String[split > 0 ? 2 : 1],
                storage, split > 0 ? 'v' : 'a', converter);
        if (split > 0) {
            mission.offsets[1] = split;
        }
        converter.run(mission);
        assertEquals(file.length(), mission.length);
        assertEquals(mission.length, mission.done);
        final var media = FFprobeKit.getMediaInformation(file.getPath()).getMediaInformation();
        assertNotNull(media);
        assertEquals(2, Double.parseDouble(media.getDuration()), 0.1);
        return media;
    }

    @Test
    public void muxesSeparateVideoAndAudioIntoMatroska() throws Exception {
        final File video = folder.newFile("source.mp4");
        generate("color=size=64x64:duration=2", "mpeg4", video);
        final File sound = folder.newFile("source.ogg");
        generate("sine=duration=2", "libopus", sound);
        final long split = video.length();
        try (FileOutputStream output = new FileOutputStream(video, true)) {
            Files.copy(sound.toPath(), output);
        }
        final File destination = new File(folder.getRoot(), "result.mkv");
        assertTrue(video.renameTo(destination));
        final var media = convert(destination, split);
        assertTrue(media.getFormat().contains("matroska"));
        assertEquals(2, media.getStreams().size());
        assertEquals("mpeg4", media.getStreams().get(0).getCodec());
        assertEquals("opus", media.getStreams().get(1).getCodec());
    }

    @Test
    public void transcodesAacToMp3() throws Exception {
        final File sound = folder.newFile("source.m4a");
        generate("sine=duration=2", "aac", sound);
        final File destination = new File(folder.getRoot(), "result.mp3");
        assertTrue(sound.renameTo(destination));
        final var media = convert(destination, 0);
        assertEquals("mp3", media.getFormat());
        assertEquals(1, media.getStreams().size());
        assertEquals("mp3", media.getStreams().get(0).getCodec());
        assertEquals("320000", media.getStreams().get(0).getBitrate());
    }

    @Test
    public void reportsIntermediateProgressWhileEncoding() throws Exception {
        final File sound = folder.newFile("long.wav");
        generate("sine=duration=240", "pcm_s16le", sound);
        final StoredFileHelper storage = new StoredFileHelper(context, null,
                Uri.fromFile(sound), "audio");
        final StreamInfo info = new StreamInfo(0, "test", "test", StreamType.AUDIO_STREAM,
                "test", "Progress test", 0);
        info.setDuration(240);
        final Postprocessing converter = Postprocessing.getAlgorithm(
                Postprocessing.ALGORITHM_FFMPEG, null, info);
        converter.setTemporalDir(folder.getRoot());
        final DownloadMission mission = new DownloadMission(new String[]{"test"},
                storage, 'a', converter);
        final FutureTask<Void> encoding = new FutureTask<>(() -> {
            converter.run(mission);
            return null;
        });
        new Thread(encoding).start();
        boolean intermediate = false;
        while (!encoding.isDone()) {
            final long done = mission.done;
            if (done > 0 && done < mission.length * 0.9) {
                intermediate = true;
            }
            Thread.sleep(50);
        }
        encoding.get();
        assertTrue("No progress before final copy", intermediate);
        assertEquals(mission.length, mission.done);
    }

    /** Opt in with -e downloadTestUrl URL for a short public video with separate tracks. */
    @Test
    public void downloadFromNetwork() throws Exception {
        final String url = InstrumentationRegistry.getArguments().getString("downloadTestUrl");
        Assume.assumeNotNull(url);
        final StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, url);
        final DownloadStreams selection = DownloadStreams.select(context, info);
        assertNotNull(selection.video);
        assertNotNull(selection.companion);
        final File target = folder.newFile("network.mkv");
        final StoredFileHelper storage = new StoredFileHelper(context, null,
                Uri.fromFile(target), "video");
        final Postprocessing converter = Postprocessing.getAlgorithm(
                Postprocessing.ALGORITHM_FFMPEG, null, info);
        converter.setTemporalDir(folder.getRoot());
        final DownloadMission mission = new DownloadMission(new String[]{
                selection.video.getContent(), selection.companion.getContent()},
                storage, 'v', converter);
        final CountDownLatch finished = new CountDownLatch(1);
        mission.metadata = folder.newFile("mission");
        mission.threadCount = 3;
        mission.mHandler = new Handler(Looper.getMainLooper(), message -> {
            if (message.what == DownloadManagerService.MESSAGE_ERROR
                    || message.what == DownloadManagerService.MESSAGE_FINISHED) {
                finished.countDown();
            }
            return true;
        });
        mission.start();
        try {
            assertTrue(finished.await(90, TimeUnit.SECONDS));
            assertEquals(String.valueOf(mission.errObject), DownloadMission.ERROR_NOTHING,
                    mission.errCode);
            final var media = FFprobeKit.getMediaInformation(target.getPath())
                    .getMediaInformation();
            assertNotNull(media);
            assertEquals(2, media.getStreams().size());
            assertEquals(info.getDuration(), Double.parseDouble(media.getDuration()), 2.0);
            assertEquals(selection.video.getHeight(),
                    media.getStreams().get(0).getHeight().intValue());
        } finally {
            mission.pause();
        }
    }
}

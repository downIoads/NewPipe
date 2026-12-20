package org.schabi.newpipe.download;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.app.NotificationManagerCompat;
import androidx.fragment.app.DialogFragment;

import com.evernote.android.state.State;
import com.livefront.bridge.Bridge;
import com.nononsenseapps.filepicker.Utils;

import org.schabi.newpipe.R;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.stream.Stream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.streams.io.NoFileManagerSafeGuard;
import org.schabi.newpipe.streams.io.StoredDirectoryHelper;
import org.schabi.newpipe.streams.io.StoredFileHelper;
import org.schabi.newpipe.util.FilePickerActivityHelper;
import org.schabi.newpipe.util.FilenameUtils;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.PermissionHelper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import us.shandian.giga.get.MissionRecoveryInfo;
import us.shandian.giga.postprocessing.Postprocessing;
import us.shandian.giga.service.DownloadManager;
import us.shandian.giga.service.DownloadManagerService;

public class DownloadDialog extends DialogFragment {
    private static final String TAG = "DownloadDialog";
    private static final int DOWNLOAD_THREADS = 3;

    @State
    StreamInfo currentInfo;
    @State
    boolean audioOnly;
    @State
    boolean changingFolder;

    private DownloadStreams streams;
    private Uri destination;
    private AlertDialog folderChoices;
    private final ActivityResultLauncher<Intent> folderPicker = registerForActivityResult(
            new StartActivityForResult(), this::onFolderPicked);

    public DownloadDialog() {
        // Required for fragment recreation while the folder picker is open.
    }

    public DownloadDialog(@NonNull final Context context, @NonNull final StreamInfo info) {
        currentInfo = info;
        streams = DownloadStreams.select(context, info);
    }

    @Override
    public void onSaveInstanceState(@NonNull final Bundle outState) {
        super.onSaveInstanceState(outState);
        Bridge.saveInstanceState(this, outState);
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable final Bundle savedInstanceState) {
        Bridge.restoreInstanceState(this, savedInstanceState);
        final Context context = requireContext();
        final AlertDialog.Builder builder = new AlertDialog.Builder(context)
                .setTitle(R.string.download_dialog_title)
                .setNegativeButton(R.string.cancel, null);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return builder.setMessage(R.string.download_conversion_requires_android_n).create();
        }
        if (streams == null && currentInfo != null) {
            streams = DownloadStreams.select(context, currentInfo);
        }
        final List<String> choices = new ArrayList<>();
        if (streams != null && streams.video != null) {
            choices.add(getString(R.string.video));
        }
        if (streams != null && streams.audio != null) {
            choices.add(getString(R.string.audio));
        }
        if (choices.isEmpty()) {
            return builder.setMessage(R.string.no_streams_available_download).create();
        }

        final List<Uri> folders = DownloadFolders.available(context);
        if (!folders.isEmpty()) {
            destination = folders.get(0);
            builder.setTitle(folderTitle(destination))
                    .setNeutralButton(R.string.change_download_folder, null);
        }
        builder.setSingleChoiceItems(choices.toArray(new String[0]), -1, (dialog, index) -> {
            if (PermissionHelper.checkStoragePermissions(requireActivity(),
                    PermissionHelper.DOWNLOAD_DIALOG_REQUEST_CODE)) {
                audioOnly = streams.video == null || index == 1;
                changingFolder = false;
                if (destination == null) {
                    pickFolder();
                } else {
                    useFolder(destination, true);
                }
            } else {
                dismiss();
            }
        });
        final AlertDialog result = builder.create();
        if (destination != null) {
            result.setOnShowListener(ignored -> result.getButton(AlertDialog.BUTTON_NEUTRAL)
                    .setOnClickListener(view -> changeFolder()));
        }
        return result;
    }

    private String folderTitle(final Uri folder) {
        return getString(R.string.download_to_folder, DownloadFolders.label(folder));
    }

    private void pickFolder() {
        final Context context = requireContext();
        NoFileManagerSafeGuard.launchSafe(folderPicker, StoredDirectoryHelper.getPicker(context),
                TAG, context);
    }

    private void changeFolder() {
        changingFolder = true;
        final List<Uri> folders = new ArrayList<>(DownloadFolders.available(requireContext()));
        folders.remove(destination);
        if (folders.isEmpty()) {
            pickFolder();
            return;
        }

        final List<String> labels = new ArrayList<>();
        for (final Uri folder : folders) {
            labels.add(DownloadFolders.label(folder));
        }
        labels.add(getString(R.string.choose_another_download_folder));
        folderChoices = new AlertDialog.Builder(requireContext())
                .setTitle(R.string.change_download_folder)
                .setItems(labels.toArray(new String[0]), (dialog, index) -> {
                    if (index == folders.size()) {
                        pickFolder();
                    } else {
                        useFolder(folders.get(index), true);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    @Override
    public void onDestroyView() {
        if (folderChoices != null) {
            folderChoices.dismiss();
            folderChoices = null;
        }
        super.onDestroyView();
    }

    static String outputName(final String title, final boolean audio) {
        // Leave room for the extension and a duplicate suffix within a 255-byte filename.
        final byte[] bytes = title.replace('/', '_').getBytes(StandardCharsets.UTF_8);
        int end = Math.min(240, bytes.length);
        while (end < bytes.length && (bytes[end] & 0xc0) == 0x80) {
            end--;
        }
        return new String(bytes, 0, end, StandardCharsets.UTF_8) + (audio ? ".mp3" : ".mkv");
    }

    private void onFolderPicked(final ActivityResult result) {
        if (result.getResultCode() != Activity.RESULT_OK || streams == null) {
            return;
        }

        final Context context = requireContext();
        Uri folder = result.getData() == null ? null : result.getData().getData();
        if (folder == null) {
            Toast.makeText(context, R.string.invalid_directory, Toast.LENGTH_LONG).show();
            return;
        }
        if (FilePickerActivityHelper.isOwnFileUri(context, folder)) {
            folder = Uri.fromFile(Utils.getFileForUri(folder));
        }

        useFolder(folder, false);
    }

    private void useFolder(final Uri folder, final boolean remembered) {
        final Context context = requireContext();
        final String title = FilenameUtils.createFilename(context, currentInfo.getName()).trim();
        final String name = outputName(title.isEmpty()
                ? getString(R.string.download_dialog_title) : title, audioOnly);
        final StoredFileHelper storage;
        try {
            final StoredDirectoryHelper directory = new StoredDirectoryHelper(context, folder,
                    audioOnly ? DownloadManager.TAG_AUDIO : DownloadManager.TAG_VIDEO);
            if (!directory.canWrite()) {
                throw new IOException("Folder is no longer writable");
            }
            if (changingFolder) {
                destination = folder;
                DownloadFolders.remember(context, folder);
                requireDialog().setTitle(folderTitle(folder));
                return;
            }
            storage = directory.createUniqueFile(name,
                    audioOnly ? "audio/mpeg" : "video/x-matroska");
            if (storage == null || !storage.canWrite()) {
                throw new IOException("Cannot create writable download");
            }
        } catch (final IOException | SecurityException | IllegalArgumentException error) {
            Log.e(TAG, "Cannot create download in chosen folder", error);
            if (remembered) {
                pickFolder();
            } else {
                Toast.makeText(context, R.string.error_file_creation, Toast.LENGTH_LONG).show();
            }
            return;
        }
        DownloadFolders.remember(context, folder);
        final Stream primary = audioOnly ? streams.audio : streams.video;
        final ArrayList<MissionRecoveryInfo> recovery = new ArrayList<>();
        recovery.add(new MissionRecoveryInfo(primary));
        final String[] urls;
        if (!audioOnly && streams.companion != null) {
            urls = new String[]{primary.getContent(), streams.companion.getContent()};
            recovery.add(new MissionRecoveryInfo(streams.companion));
        } else {
            urls = new String[]{primary.getContent()};
        }
        final boolean alreadyMp3 = audioOnly && primary.getFormat() == MediaFormat.MP3;
        DownloadManagerService.startMission(context, urls, storage, audioOnly ? 'a' : 'v',
                DOWNLOAD_THREADS, currentInfo, alreadyMp3 ? null : Postprocessing.ALGORITHM_FFMPEG,
                null, 0, recovery);
        if (NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            Toast.makeText(context, R.string.download_has_started, Toast.LENGTH_SHORT).show();
        } else {
            NavigationHelper.openDownloads(requireActivity());
        }
        dismiss();
    }
}

package org.schabi.newpipe.settings;

import android.os.Build;
import android.os.Bundle;

import androidx.preference.SwitchPreferenceCompat;

import org.schabi.newpipe.R;

public class DownloadSettingsFragment extends BasePreferenceFragment {
    @Override
    public void onCreatePreferences(final Bundle savedInstanceState, final String rootKey) {
        addPreferencesFromResourceRegistry();

        final SwitchPreferenceCompat useSaf = findPreference(getString(R.string.storage_use_saf));
        useSaf.setChecked(NewPipeSettings.useStorageAccessFramework(requireContext()));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            useSaf.setEnabled(false);
            useSaf.setSummary(R.string.downloads_storage_use_saf_summary_api_29);
        }
    }
}

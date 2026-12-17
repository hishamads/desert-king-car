package app.organicmaps.settings;

import android.os.Bundle;
import android.view.View;
import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.ListPreference;
import androidx.preference.TwoStatePreference;
import app.organicmaps.R;
import app.organicmaps.sdk.Framework;
import app.organicmaps.sdk.bookmarks.data.BookmarkManager;

/** «القيادة»: all that concerns the screen of the car and its driver, on one page. */
@Keep
public class DriveSettingsFragment extends BaseXmlSettingsFragment
{
  @Override
  protected int getXmlResources()
  {
    return R.xml.prefs_drive;
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState)
  {
    super.onViewCreated(view, savedInstanceState);

    initScale("dk_icons_scale", sa.desertking.UiScale.ICONS);
    final ListPreference start = getPreference("dk_at_start");
    start.setValue(sa.desertking.AutoStart.mode(requireContext()));
    start.setOnPreferenceChangeListener((p, v) -> {
      sa.desertking.AutoStart.setMode(requireActivity(), (String) v);
      ((TwoStatePreference) getPreference("dk_float"))
          .setChecked(sa.desertking.DesertKing.isFloat(requireContext()));
      return true;
    });
    initScale("dk_text_scale", sa.desertking.UiScale.TEXT);
    final TwoStatePreference record = getPreference("dk_record_on_map");
    record.setChecked(sa.desertking.RecordPanel.isOnMap(requireContext()));
    record.setOnPreferenceChangeListener((p, on) -> {
      sa.desertking.RecordPanel.setOnMap(requireContext(), (Boolean) on);
      return true;
    });
    getPreference("dk_float")
        .setOnPreferenceChangeListener((p, on) -> sa.desertking.DesertKing.setFloat(requireActivity(), (Boolean) on));
    final TwoStatePreference speed = getPreference("dk_speed");
    speed.setChecked(sa.desertking.SpeedPanel.isShown(requireContext()));
    speed.setOnPreferenceChangeListener((p, on) -> {
      sa.desertking.SpeedPanel.setShown(requireContext(), (Boolean) on);
      return true;
    });
    final TwoStatePreference warning = getPreference("dk_speed_warning");
    warning.setChecked(sa.desertking.SpeedPanel.isWarning(requireContext()));
    warning.setOnPreferenceChangeListener((p, on) -> {
      sa.desertking.SpeedPanel.setWarning(requireContext(), (Boolean) on);
      return true;
    });
    final ListPreference margin = getPreference("dk_speed_margin");
    margin.setValue(String.valueOf(sa.desertking.SpeedPanel.margin(requireContext())));
    margin.setOnPreferenceChangeListener((p, v) -> {
      sa.desertking.SpeedPanel.setMargin(requireContext(), Integer.parseInt((String) v));
      return true;
    });
    final ListPreference direction = getPreference("dk_direction");
    direction.setValue(String.valueOf(Framework.nativeGetMapDirection()));
    direction.setOnPreferenceChangeListener((p, v) -> {
      Framework.nativeSetMapDirection(Integer.parseInt((String) v));
      return true;
    });
    getPreference("dk_new_tracks").setOnPreferenceClickListener(p -> {
      sa.desertking.TrackLook.editNew(requireContext());
      return true;
    });
    final ListPreference names = getPreference("dk_track_name_size");
    names.setValue(String.valueOf(BookmarkManager.nativeGetTrackNameSize()));
    names.setOnPreferenceChangeListener((p, v) -> {
      BookmarkManager.nativeSetTrackNameSize(Integer.parseInt((String) v));
      return true;
    });
    final TwoStatePreference quiet = getPreference("dk_quiet");
    quiet.setChecked(sa.desertking.QuietMap.isOn(requireContext()));
    quiet.setOnPreferenceChangeListener((p, on) -> {
      sa.desertking.QuietMap.setOn(requireContext(), (Boolean) on);
      return true;
    });
  }

  @Override
  public void onResume()
  {
    super.onResume();
    // Read again here: its permission is given on a page of Android.
    ((TwoStatePreference) getPreference("dk_float"))
        .setChecked(sa.desertking.DesertKing.isFloat(requireContext()));
  }

  private void initScale(@NonNull String key, @NonNull String what)
  {
    final ListPreference scale = getPreference(key);
    scale.setValue(String.valueOf(sa.desertking.UiScale.percent(requireContext(), what)));
    scale.setOnPreferenceChangeListener((p, v) -> {
      if (!v.equals(scale.getValue()))
        sa.desertking.UiScale.set(requireActivity(), what, Integer.parseInt((String) v));
      return false;
    });
  }
}

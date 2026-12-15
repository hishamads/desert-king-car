package app.organicmaps.settings;

import android.os.Bundle;
import android.view.View;
import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.Preference;
import androidx.preference.TwoStatePreference;
import app.organicmaps.R;
import sa.desertking.DesertKing;

/** «ملك الصحراء» in the settings, in the same form as CoMaps' own pages. */
@Keep
public class DesertKingSettingsFragment extends BaseXmlSettingsFragment
{
  @Override
  protected int getXmlResources()
  {
    return R.xml.prefs_desertking;
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState)
  {
    super.onViewCreated(view, savedInstanceState);
    getPreference("dk_float").setOnPreferenceChangeListener(
        (p, on) -> DesertKing.setFloat(requireActivity(), (Boolean) on));
    getPreference("dk_web_auto").setOnPreferenceChangeListener((p, on) -> {
      DesertKing.setWebAuto(requireContext(), (Boolean) on);
      return true;
    });
    getPreference("dk_hiking").setOnPreferenceChangeListener((p, on) -> {
      DesertKing.setHikingMap(requireContext(), (Boolean) on, false);
      return true;
    });
    final Preference update = getPreference("dk_update");
    update.setSummary("بناء " + getString(R.string.dk_build));
    update.setOnPreferenceClickListener(p -> {
      DesertKing.update(requireActivity());
      return true;
    });
  }

  @Override
  public void onResume()
  {
    super.onResume();
    // Read again here: the permission for the floating button is given on a page of Android.
    ((TwoStatePreference) getPreference("dk_float")).setChecked(DesertKing.isFloat(requireContext()));
    ((TwoStatePreference) getPreference("dk_web_auto")).setChecked(DesertKing.isWebAuto(requireContext()));
    ((TwoStatePreference) getPreference("dk_hiking")).setChecked(DesertKing.isHikingMap(requireContext()));
  }
}

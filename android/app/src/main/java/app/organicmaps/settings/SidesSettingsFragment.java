package app.organicmaps.settings;

import android.os.Bundle;
import android.view.View;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.ListPreference;
import app.organicmaps.R;
import sa.desertking.Sides;

/** «أماكن الأزرار على الخريطة»: the left or the right for each group. */
public class SidesSettingsFragment extends BaseXmlSettingsFragment
{
  @Override
  protected int getXmlResources()
  {
    return R.xml.prefs_sides;
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState)
  {
    super.onViewCreated(view, savedInstanceState);
    for (String group : Sides.ALL)
    {
      final ListPreference p = getPreference(group);
      p.setValue(Sides.isLeft(requireContext(), group) ? "left" : "right");
      p.setOnPreferenceChangeListener((x, v) -> {
        Sides.setLeft(requireContext(), group, "left".equals(v));
        return true;
      });
    }
  }
}

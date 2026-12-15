package sa.desertking;

import androidx.fragment.app.Fragment;
import app.organicmaps.R;
import app.organicmaps.settings.SettingsActivity;

/** The radio's page of the settings, opened from the radio itself. */
public final class RadioSettingsActivity extends SettingsActivity
{
  @Override
  protected int getToolbarTitle()
  {
    return R.string.dk_radio;
  }

  @Override
  protected Class<? extends Fragment> getFragmentClass()
  {
    return RadioSettingsFragment.class;
  }
}

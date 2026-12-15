package sa.desertking;

import android.os.Bundle;
import androidx.fragment.app.Fragment;
import app.organicmaps.R;
import app.organicmaps.base.BaseToolbarActivity;

/** «اللاسلكي» from the main menu. */
public final class RadioActivity extends BaseToolbarActivity
{
  @Override
  protected void onSafeCreate(@androidx.annotation.Nullable Bundle savedInstanceState)
  {
    super.onSafeCreate(savedInstanceState);
    BackButton.add(this, getToolbar());
  }

  @Override
  protected int getToolbarTitle()
  {
    return R.string.dk_radio;
  }

  @Override
  protected int getContentLayoutResId()
  {
    return R.layout.activity_settings;
  }

  @Override
  protected Class<? extends Fragment> getFragmentClass()
  {
    return RadioFragment.class;
  }
}

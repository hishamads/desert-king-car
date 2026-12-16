package sa.desertking;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import androidx.annotation.NonNull;

/** «عند تشغيل السيارة»: opens the app, or shows only its floating button, when the screen of the car starts. */
public final class AutoStart extends BroadcastReceiver
{
  public static final String NONE = "none";
  public static final String OPEN = "open";
  public static final String FLOAT = "float";

  @NonNull
  public static String mode(@NonNull Context c)
  {
    return FloatService.prefs(c).getString("at_start", NONE);
  }

  static boolean isOpen(@NonNull Context c)
  {
    return OPEN.equals(mode(c));
  }

  public static void setMode(@NonNull Activity a, @NonNull String mode)
  {
    FloatService.prefs(a).edit().putString("at_start", mode).apply();
    if (FLOAT.equals(mode))
      DesertKing.setFloat(a, true);
    else
      FloatService.refresh(a);
  }

  @Override
  public void onReceive(Context c, Intent intent)
  {
    final boolean updated = Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction());
    if (NONE.equals(mode(c)))
      return;
    FloatService.start(c, isOpen(c) && !updated);
  }
}

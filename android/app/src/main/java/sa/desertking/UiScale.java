package sa.desertking;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import androidx.annotation.NonNull;
import app.organicmaps.SplashActivity;
import app.organicmaps.sdk.location.TrackRecorder;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/** «حجم الخط والأيقونات»: every screen of the app is laid out as on a display of higher density. */
public final class UiScale
{
  private UiScale() {}

  public static int percent(@NonNull Context c)
  {
    return FloatService.prefs(c).getInt("ui_scale", 100);
  }

  /** For attachBaseContext() of each screen. */
  @NonNull
  public static Context wrap(@NonNull Context base)
  {
    final int percent = percent(base);
    if (percent == 100)
      return base;
    final Configuration now = base.getResources().getConfiguration();
    // Only what is set here is changed; all the rest goes on following the device.
    final Configuration c = new Configuration();
    c.fontScale = now.fontScale;
    c.densityDpi = now.densityDpi * percent / 100;
    return base.createConfigurationContext(c);
  }

  /** The map engine takes the density once, so the app starts again. */
  public static void set(@NonNull Activity a, int percent)
  {
    if (TrackRecorder.nativeIsTrackRecordingEnabled())
    {
      new MaterialAlertDialogBuilder(a)
          .setMessage("أوقف تسجيل المسار واحفظه أولًا، لأن تغيير الحجم يعيد تشغيل التطبيق.")
          .setPositiveButton("حسنًا", null)
          .show();
      return;
    }
    FloatService.prefs(a).edit().putInt("ui_scale", percent).commit();
    a.startActivity(new Intent(a, SplashActivity.class)
                        .setAction(Intent.ACTION_MAIN)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    Runtime.getRuntime().exit(0);
  }
}

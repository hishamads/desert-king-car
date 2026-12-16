package sa.desertking;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import androidx.annotation.NonNull;
import app.organicmaps.SplashActivity;
import app.organicmaps.sdk.location.TrackRecorder;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * «حجم الأيقونات والأزرار» and «حجم خط الإعدادات والقوائم»: the first lays every screen out as on a display of higher
 * density, the second is the size of the letters, whatever the first is.
 */
public final class UiScale
{
  public static final String ICONS = "ui_scale";
  public static final String TEXT = "text_scale";

  private UiScale() {}

  public static int percent(@NonNull Context c, @NonNull String what)
  {
    // Before the two were apart, «ui_scale» was for both.
    final int icons = FloatService.prefs(c).getInt(ICONS, initial());
    return ICONS.equals(what) ? icons : FloatService.prefs(c).getInt(TEXT, icons);
  }

  /** The screens of cars count themselves as very large and not dense, and all is tiny on them from a driver's seat. */
  private static int initial()
  {
    final android.util.DisplayMetrics m = android.content.res.Resources.getSystem().getDisplayMetrics();
    return m.widthPixels > m.heightPixels && m.widthPixels / m.density >= 1200 ? 150 : 100;
  }

  /** For attachBaseContext() of each screen. */
  @NonNull
  public static Context wrap(@NonNull Context base)
  {
    final int icons = percent(base, ICONS);
    final int text = percent(base, TEXT);
    if (icons == 100 && text == 100)
      return base;
    final Configuration now = base.getResources().getConfiguration();
    // Only what is set here is changed; all the rest goes on following the device.
    final Configuration c = new Configuration();
    c.densityDpi = now.densityDpi * icons / 100;
    if (icons != 100)
    {
      // The same screen has fewer of the larger units. Android 9 makes windows of messages too wide without this.
      c.screenWidthDp = now.screenWidthDp * 100 / icons;
      c.screenHeightDp = now.screenHeightDp * 100 / icons;
      c.smallestScreenWidthDp = now.smallestScreenWidthDp * 100 / icons;
    }
    c.fontScale = now.fontScale * text / icons; // The density makes the letters larger as well.
    return base.createConfigurationContext(c);
  }

  /** The map engine takes the density once, so the app starts again. */
  public static void set(@NonNull Activity a, @NonNull String what, int percent)
  {
    if (TrackRecorder.nativeIsTrackRecordingEnabled())
    {
      new MaterialAlertDialogBuilder(a)
          .setMessage("أوقف تسجيل المسار واحفظه أولًا، لأن تغيير الحجم يعيد تشغيل التطبيق.")
          .setPositiveButton("حسنًا", null)
          .show();
      return;
    }
    final int text = ICONS.equals(what) ? percent(a, TEXT) : percent;
    final int icons = ICONS.equals(what) ? percent : percent(a, ICONS);
    FloatService.prefs(a).edit().putInt(ICONS, icons).putInt(TEXT, text).commit();
    a.startActivity(new Intent(a, SplashActivity.class)
                        .setAction(Intent.ACTION_MAIN)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    Runtime.getRuntime().exit(0);
  }
}

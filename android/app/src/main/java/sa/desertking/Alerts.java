package sa.desertking;

import android.app.Activity;
import android.app.Application;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.app.NotificationChannelCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import app.organicmaps.MwmActivity;
import app.organicmaps.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.List;

/**
 * What arrives from others: a place, a message, a call for help. Over whatever screen of the app is
 * open, or as a notification when none is. Also knows when the app is on screen.
 */
public final class Alerts implements Application.ActivityLifecycleCallbacks
{
  private interface Show
  {
    void on(@NonNull Activity a);
  }

  private static final String CHANNEL = "DK_ALERTS";
  private static final int NOTIFICATION_ID = 54332;
  private static final Handler UI = new Handler(Looper.getMainLooper());
  private static final List<Show> sWaiting = new ArrayList<>();
  private static boolean sWatching;
  private static int sStarted;
  @Nullable
  private static Activity sTop;
  @Nullable
  private static Runnable sAlarm;

  static void watch(@NonNull Application app)
  {
    if (sWatching)
      return;
    sWatching = true;
    app.registerActivityLifecycleCallbacks(new Alerts());
    NotificationManagerCompat.from(app).createNotificationChannel(
        new NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH)
            .setName("رسائل اللاسلكي والاستغاثة")
            .build());
  }

  static boolean isAppVisible()
  {
    return sStarted > 0;
  }

  /** From any thread. */
  static void toast(@NonNull Context c, @NonNull String s)
  {
    UI.post(() -> Toast.makeText(c.getApplicationContext(), s, Toast.LENGTH_LONG).show());
  }

  private static void show(Context c, String title, String text, Show show)
  {
    UI.post(() -> {
      final Activity a = sTop;
      if (a != null && !a.isFinishing())
      {
        show.on(a);
        return;
      }
      sWaiting.add(show);
      notify(c, title, text, MwmActivity.class);
    });
  }

  private static void notify(Context c, String title, String text, Class<? extends Activity> screen)
  {
    final int immutable = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ? 0 : PendingIntent.FLAG_IMMUTABLE;
    final Intent open = new Intent(c, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    try
    {
      NotificationManagerCompat.from(c).notify(
          NOTIFICATION_ID,
          new NotificationCompat.Builder(c, CHANNEL)
              .setSmallIcon(R.drawable.ic_dk_radio_notification)
              .setContentTitle(title)
              .setContentText(text)
              .setPriority(NotificationCompat.PRIORITY_HIGH)
              .setAutoCancel(true)
              .setContentIntent(PendingIntent.getActivity(c, screen.hashCode(), open,
                                                          immutable | PendingIntent.FLAG_UPDATE_CURRENT))
              .build());
    }
    catch (SecurityException ignored)
    {
      // Notifications are not allowed; the sound was heard.
    }
  }

  static void message(@NonNull Context c, @NonNull String from, @NonNull String text)
  {
    if (sTop instanceof RadioActivity)
      return; // It is read there.
    if (sTop != null)
      toast(c, from + ": " + text);
    else
      UI.post(() -> notify(c, from, text, RadioActivity.class));
  }

  /** « · على بعد 12 كم», or nothing without a position. */
  static String away(@NonNull Context c, double lat, double lon)
  {
    final Location me = Radio.get(c).position();
    if (me == null)
      return "";
    final float[] d = new float[1];
    Location.distanceBetween(me.getLatitude(), me.getLongitude(), lat, lon, d);
    return "على بعد " + PathGuide.shown(d[0]);
  }

  static void place(@NonNull Context c, @NonNull String from, @NonNull String name, double lat, double lon)
  {
    final String what = name.isEmpty() ? "موقع" : name;
    show(c, from + " أرسل موقعًا", what,
         a -> new MaterialAlertDialogBuilder(a)
                  .setTitle("📍 " + from + " أرسل موقعًا")
                  .setMessage(what + "\n" + away(a, lat, lon))
                  .setPositiveButton("توجّه", (d, w) -> DesertKing.open(a, lat, lon, what, true))
                  .setNeutralButton("على الخريطة", (d, w) -> DesertKing.open(a, lat, lon, what, false))
                  .setNegativeButton("إغلاق", null)
                  .show());
  }

  static void sos(@NonNull Context c, @NonNull String from, double lat, double lon, int battery, boolean old)
  {
    stopAlarm();
    final int[] left = {6};
    sAlarm = new Runnable() {
      @Override
      public void run()
      {
        if (left[0]-- <= 0)
          return;
        Radio.get(c).sound(880, 220, 40, 660, 220, 40, 880, 220, 40, 660, 220, 0);
        UI.postDelayed(this, 1600);
      }
    };
    UI.post(sAlarm);
    final StringBuilder s = new StringBuilder(away(c, lat, lon));
    if (battery >= 0)
      s.append(s.length() > 0 ? "\n" : "").append("بطاريته ").append(battery).append("%");
    if (old)
      s.append(s.length() > 0 ? "\n" : "").append("هذا آخر موقع محفوظ له");
    final String name = "استغاثة: " + from;
    show(c, "🆘 استغاثة من " + from, s.toString(), a -> {
      final AlertDialog dialog = new MaterialAlertDialogBuilder(a)
                                     .setTitle("🆘 استغاثة من " + from)
                                     .setMessage(s)
                                     .setPositiveButton("توجّه إليه", (d, w) -> DesertKing.open(a, lat, lon, name, true))
                                     .setNeutralButton("على الخريطة", (d, w) -> DesertKing.open(a, lat, lon, name, false))
                                     .setNegativeButton("إغلاق", null)
                                     .create();
      dialog.setOnDismissListener(d -> stopAlarm());
      dialog.show();
    });
  }

  static void sosOver(@NonNull Context c, @NonNull String from)
  {
    stopAlarm();
    toast(c, "ألغى " + from + " الاستغاثة");
  }

  private static void stopAlarm()
  {
    if (sAlarm != null)
      UI.removeCallbacks(sAlarm);
    sAlarm = null;
  }

  // ---------------------------------------------------------------- the screens of the app

  @Override
  public void onActivityStarted(@NonNull Activity a)
  {
    if (++sStarted == 1)
    {
      FloatService.setAppVisible(true);
      DeviceShare.setVisible(a, true);
    }
  }

  @Override
  public void onActivityStopped(@NonNull Activity a)
  {
    if (--sStarted == 0)
    {
      FloatService.setAppVisible(false);
      DeviceShare.setVisible(a, false);
    }
  }

  @Override
  public void onActivityResumed(@NonNull Activity a)
  {
    // The first screen of the app closes itself at once.
    if (a instanceof app.organicmaps.SplashActivity)
      return;
    sTop = a;
    final List<Show> waiting = new ArrayList<>(sWaiting);
    sWaiting.clear();
    for (Show s : waiting)
      s.on(a);
  }

  @Override
  public void onActivityPaused(@NonNull Activity a)
  {
    if (sTop == a)
      sTop = null;
  }

  @Override
  public void onActivityCreated(@NonNull Activity a, @Nullable Bundle state)
  {}

  @Override
  public void onActivitySaveInstanceState(@NonNull Activity a, @NonNull Bundle state)
  {}

  @Override
  public void onActivityDestroyed(@NonNull Activity a)
  {}
}

package sa.desertking;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import androidx.annotation.NonNull;
import androidx.core.app.NotificationChannelCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import app.organicmaps.MwmActivity;
import app.organicmaps.R;

/** «الزر العائم»: a button over other apps that brings the map back. Drag to move it. */
public final class FloatService extends Service
{
  private static final String CHANNEL = "DK_FLOAT";
  private static final int NOTIFICATION_ID = 54330;
  private static FloatService sSelf;
  /** Until a screen of the app says otherwise: Android starts this service again by itself, and the car with it. */
  private static boolean sAppVisible = false;
  private static final String EXTRA_OPEN = "open";
  private static final long AFTER_START_MS = 7000;
  private static final long CAR_WAS_OFF_MS = 60_000;

  private final Handler mUi = new Handler(Looper.getMainLooper());
  private long mScreenOffAt;
  /** Many screens of cars only sleep between two drives, and then nothing «starts». */
  private final BroadcastReceiver mScreen = new BroadcastReceiver() {
    @Override
    public void onReceive(Context c, Intent i)
    {
      if (Intent.ACTION_SCREEN_OFF.equals(i.getAction()))
        mScreenOffAt = SystemClock.elapsedRealtime();
      else if (mScreenOffAt != 0 && SystemClock.elapsedRealtime() - mScreenOffAt > CAR_WAS_OFF_MS
               && AutoStart.isOpen(c))
        openSoon();
    }
  };

  private WindowManager mWindows;
  private WindowManager.LayoutParams mParams;
  private View mButton;

  static SharedPreferences prefs(@NonNull Context c)
  {
    return c.getSharedPreferences("desertking", Context.MODE_PRIVATE);
  }

  static boolean enabled(@NonNull Context c)
  {
    return prefs(c).getBoolean("float", false);
  }

  static boolean allowed(@NonNull Context c)
  {
    return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(c);
  }

  static void setEnabled(@NonNull Context c, boolean on)
  {
    prefs(c).edit().putBoolean("float", on).apply();
    refresh(c);
  }

  /** The service lives for the button, and to open the app when the car starts. */
  private static boolean needed(@NonNull Context c)
  {
    return enabled(c) && allowed(c) || AutoStart.isOpen(c);
  }

  static void refresh(@NonNull Context c)
  {
    if (!needed(c))
      c.stopService(new Intent(c, FloatService.class));
    else if (sSelf != null)
      sSelf.showButton();
    else
      ensure(c);
  }

  /** Started while the map is on screen, since Android refuses it from the background. */
  static void ensure(@NonNull Context c)
  {
    if (sSelf != null)
      sSelf.showButton();
    else if (needed(c))
      start(c, false);
  }

  static void start(@NonNull Context c, boolean open)
  {
    try
    {
      ContextCompat.startForegroundService(c, new Intent(c, FloatService.class).putExtra(EXTRA_OPEN, open));
    }
    catch (RuntimeException ignored)
    {
      // Tried again the next time the map opens.
    }
  }

  static void setAppVisible(boolean visible)
  {
    sAppVisible = visible;
    if (sSelf != null && sSelf.mButton != null)
      sSelf.mButton.setVisibility(visible ? View.GONE : View.VISIBLE);
  }

  @Override
  public IBinder onBind(Intent intent)
  {
    return null;
  }

  @Override
  public void onCreate()
  {
    super.onCreate();
    sSelf = this;
    NotificationManagerCompat.from(this).createNotificationChannel(
        new NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_MIN)
            .setName("الزر العائم")
            .build());
    final int immutable = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ? 0 : PendingIntent.FLAG_IMMUTABLE;
    final Notification n = new NotificationCompat.Builder(this, CHANNEL)
                               .setSmallIcon(R.drawable.ic_logo_small)
                               .setContentTitle("ملك الصحراء المطور")
                               .setContentText("اضغط لفتح الخريطة")
                               .setPriority(NotificationCompat.PRIORITY_MIN)
                               .setContentIntent(PendingIntent.getActivity(this, 7, openIntent(this), immutable))
                               .build();
    try
    {
      ServiceCompat.startForeground(
          this, NOTIFICATION_ID, n,
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                                                                       : 0);
      showButton();
      final IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
      f.addAction(Intent.ACTION_SCREEN_ON);
      registerReceiver(mScreen, f);
    }
    catch (RuntimeException e)
    {
      stopSelf();
    }
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId)
  {
    if (intent != null && intent.getBooleanExtra(EXTRA_OPEN, false))
      openSoon();
    return START_STICKY;
  }

  /** After the home screen of the car, or that would cover the map. */
  private void openSoon()
  {
    mUi.removeCallbacksAndMessages(null);
    mUi.postDelayed(() -> {
      if (sAppVisible)
        return;
      try
      {
        startActivity(openIntent(this));
      }
      catch (RuntimeException ignored)
      {
        // The button is there.
      }
    }, AFTER_START_MS);
  }

  private void showButton()
  {
    final boolean wanted = enabled(this) && allowed(this);
    if (wanted && mButton == null)
      show();
    else if (!wanted && mButton != null)
    {
      mWindows.removeView(mButton);
      mButton = null;
    }
  }

  private static Intent openIntent(Context c)
  {
    return new Intent(c, MwmActivity.class)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                  | Intent.FLAG_ACTIVITY_SINGLE_TOP);
  }

  @SuppressLint({"ClickableViewAccessibility", "RtlHardcoded"})
  private void show()
  {
    mWindows = (WindowManager) getSystemService(WINDOW_SERVICE);
    final float density = getResources().getDisplayMetrics().density;
    final int size = Math.round(60 * density);
    final ImageView v = new ImageView(this);
    v.setImageResource(R.mipmap.ic_launcher);
    v.setContentDescription("افتح ملك الصحراء المطور");
    v.setAlpha(0.9f);

    final int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                                                                  : WindowManager.LayoutParams.TYPE_PHONE;
    mParams = new WindowManager.LayoutParams(size, size, type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                                             PixelFormat.TRANSLUCENT);
    mParams.gravity = Gravity.TOP | Gravity.LEFT;
    mParams.x = prefs(this).getInt("float_x", Math.round(12 * density));
    mParams.y = prefs(this).getInt("float_y", Math.round(160 * density));

    final float[] down = new float[4];
    final boolean[] moved = {false};
    v.setOnTouchListener((view, e) -> {
      switch (e.getActionMasked())
      {
      case MotionEvent.ACTION_DOWN:
        down[0] = e.getRawX();
        down[1] = e.getRawY();
        down[2] = mParams.x;
        down[3] = mParams.y;
        moved[0] = false;
        return true;
      case MotionEvent.ACTION_MOVE:
        if (Math.hypot(e.getRawX() - down[0], e.getRawY() - down[1]) > 10 * density)
          moved[0] = true;
        if (moved[0])
        {
          mParams.x = Math.round(down[2] + e.getRawX() - down[0]);
          mParams.y = Math.round(down[3] + e.getRawY() - down[1]);
          mWindows.updateViewLayout(view, mParams);
        }
        return true;
      case MotionEvent.ACTION_UP:
        if (moved[0])
          prefs(this).edit().putInt("float_x", mParams.x).putInt("float_y", mParams.y).apply();
        else
          startActivity(openIntent(this));
        return true;
      default: return false;
      }
    });
    v.setVisibility(sAppVisible ? View.GONE : View.VISIBLE);
    mWindows.addView(v, mParams);
    mButton = v;
  }

  @Override
  public void onDestroy()
  {
    mUi.removeCallbacksAndMessages(null);
    try
    {
      unregisterReceiver(mScreen);
    }
    catch (IllegalArgumentException ignored)
    {
      // It did not come so far.
    }
    if (mButton != null)
      mWindows.removeView(mButton);
    mButton = null;
    sSelf = null;
    super.onDestroy();
  }
}

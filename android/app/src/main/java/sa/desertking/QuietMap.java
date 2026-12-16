package sa.desertking;

import android.content.Context;
import android.graphics.Rect;
import android.location.Location;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import androidx.annotation.NonNull;
import app.organicmaps.MwmActivity;
import app.organicmaps.MwmApplication;
import app.organicmaps.R;
import app.organicmaps.sdk.routing.RoutingController;

/**
 * «إخفاء الأزرار أثناء السير»: while the car goes and nobody touches the screen, only what a driver needs stays on the
 * map. The first touch brings the buttons back, and does nothing else.
 */
public final class QuietMap implements Runnable
{
  private static final float GOES_MPS = 2.8f; // 10 km/h
  private static final float STANDS_MPS = 0.8f;
  private static final long AFTER_TOUCH_MS = 8000;
  private static final int[] HIDDEN = {R.id.layers_button, R.id.dk_direction, R.id.dk_group_zoom,
                                       R.id.map_buttons_bottom};
  private static final int[] KEPT = {R.id.my_position, R.id.dk_button, R.id.track_recording_status};

  private final MwmActivity mActivity;
  private final Handler mUi = new Handler(Looper.getMainLooper());
  private long mTouchedAt = SystemClock.elapsedRealtime();
  private boolean mQuiet;
  private boolean mSwallow;

  QuietMap(@NonNull MwmActivity a)
  {
    mActivity = a;
  }

  public static boolean isOn(@NonNull Context c)
  {
    return FloatService.prefs(c).getBoolean("quiet_map", true);
  }

  public static void setOn(@NonNull Context c, boolean on)
  {
    FloatService.prefs(c).edit().putBoolean("quiet_map", on).apply();
  }

  void start()
  {
    mTouchedAt = SystemClock.elapsedRealtime();
    mUi.removeCallbacks(this);
    run();
  }

  void stop()
  {
    mUi.removeCallbacks(this);
  }

  @Override
  public void run()
  {
    mUi.postDelayed(this, 1000);
    final Location l = MwmApplication.from(mActivity).getLocationHelper().getSavedLocation();
    final boolean fresh =
        l != null && SystemClock.elapsedRealtime() - l.getElapsedRealtimeNanos() / 1_000_000 < 6000;
    final float speed = fresh ? l.getSpeed() : 0;
    final boolean goes = speed > (mQuiet ? STANDS_MPS : GOES_MPS);
    set(goes && isOn(mActivity) && isPlainMap() && SystemClock.elapsedRealtime() - mTouchedAt > AFTER_TOUCH_MS);
  }

  /** Nothing is open over the map, and no route is planned or followed: that has buttons of its own. */
  private boolean isPlainMap()
  {
    final RoutingController r = RoutingController.get();
    return mActivity.findViewById(R.id.dk_left_top) != null && mActivity.hasWindowFocus() && !r.isPlanning()
        && !r.isNavigating() && !isShown(R.id.pp_buttons_layout) && !isShown(R.id.toolbar)
        && !isShown(R.id.position_chooser);
  }

  private boolean isShown(int id)
  {
    final View v = mActivity.findViewById(id);
    return v != null && v.isShown();
  }

  private void set(boolean quiet)
  {
    mQuiet = quiet;
    final float alpha = quiet ? 0 : 1;
    for (int id : HIDDEN)
    {
      final View v = mActivity.findViewById(id);
      // Compared each time: day and night make the buttons anew.
      if (v != null && v.getAlpha() != alpha)
        v.animate().alpha(alpha).setDuration(quiet ? 600 : 120).start();
    }
  }

  /** @return true when the touch was only for bringing the buttons back. */
  boolean onTouch(@NonNull MotionEvent e)
  {
    mTouchedAt = SystemClock.elapsedRealtime();
    if (e.getActionMasked() == MotionEvent.ACTION_DOWN)
    {
      mSwallow = mQuiet && !isOnKept(e);
      if (mQuiet)
        set(false);
    }
    return mSwallow;
  }

  private boolean isOnKept(@NonNull MotionEvent e)
  {
    final int[] at = new int[2];
    for (int id : KEPT)
    {
      final View v = mActivity.findViewById(id);
      if (v == null || !v.isShown())
        continue;
      v.getLocationInWindow(at);
      if (new Rect(at[0], at[1], at[0] + v.getWidth(), at[1] + v.getHeight()).contains((int) e.getX(), (int) e.getY()))
        return true;
    }
    return false;
  }
}

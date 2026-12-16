package sa.desertking;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import app.organicmaps.MwmApplication;
import app.organicmaps.R;
import app.organicmaps.sdk.Framework;
import app.organicmaps.sdk.location.LocationHelper;
import app.organicmaps.sdk.location.LocationListener;
import app.organicmaps.sdk.routing.RoutingController;
import app.organicmaps.util.ThemeUtils;
import app.organicmaps.widget.SpeedLimitView;

/**
 * The speed of the car on the map, the limit of the road beside it, and a warning above the limit. The
 * limit comes from the downloaded map, without a route and without internet, where the map knows it.
 * In navigation CoMaps shows both itself, and only the warning is from here.
 */
public final class SpeedPanel implements LocationListener, Runnable
{
  private static final long REPEAT_MS = 45_000;
  private static final double UNKNOWN = -1;

  private final Activity mActivity;
  private final PathGuide mVoice;
  private final LocationHelper mLocation;
  private final FrameLayout mRoot;
  private final LinearLayout mPanel;
  private final TextView mSpeed;
  private final SpeedLimitView mSign;
  private final int mNormal;
  private final Handler mUi = new Handler(Looper.getMainLooper());

  private double mLimit = UNKNOWN; // km/h
  private long mLimitAt;
  private long mFixAt;
  private long mAskedAt;
  private int mOver;
  private long mWarnedAt;
  private double mWarnedLimit;

  public static boolean isShown(@NonNull Context c)
  {
    return FloatService.prefs(c).getBoolean("speed_on_map", true);
  }

  public static void setShown(@NonNull Context c, boolean on)
  {
    FloatService.prefs(c).edit().putBoolean("speed_on_map", on).apply();
  }

  public static boolean isWarning(@NonNull Context c)
  {
    return FloatService.prefs(c).getBoolean("speed_warning", true);
  }

  public static void setWarning(@NonNull Context c, boolean on)
  {
    FloatService.prefs(c).edit().putBoolean("speed_warning", on).apply();
  }

  public static int margin(@NonNull Context c)
  {
    return FloatService.prefs(c).getInt("speed_margin", 5);
  }

  public static void setMargin(@NonNull Context c, int v)
  {
    FloatService.prefs(c).edit().putInt("speed_margin", v).apply();
  }

  SpeedPanel(@NonNull Activity a, @NonNull FrameLayout root, @NonNull PathGuide voice)
  {
    mActivity = a;
    mRoot = root;
    mVoice = voice;
    mLocation = MwmApplication.from(a).getLocationHelper();
    mNormal = ThemeUtils.getColor(a, android.R.attr.textColorPrimary);

    mPanel = new LinearLayout(a);
    mPanel.setGravity(Gravity.CENTER_VERTICAL);
    mPanel.setPadding(dp(10), dp(4), dp(10), dp(4));
    final GradientDrawable bg = new GradientDrawable();
    bg.setColor(ThemeUtils.getColor(a, R.attr.cardBackground));
    bg.setCornerRadius(dp(16));
    bg.setStroke(dp(1.5f), Sides.lineColor());
    mPanel.setBackground(bg);
    mPanel.setElevation(dp(4));

    final LinearLayout speed = new LinearLayout(a);
    speed.setOrientation(LinearLayout.VERTICAL);
    speed.setGravity(Gravity.CENTER);
    mSpeed = new TextView(a);
    mSpeed.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 30);
    mSpeed.setTypeface(Typeface.DEFAULT_BOLD);
    mSpeed.setIncludeFontPadding(false);
    mSpeed.setGravity(Gravity.CENTER);
    mSpeed.setMinWidth(dp(62));
    speed.addView(mSpeed);
    final TextView unit = new TextView(a);
    unit.setText("كم/س");
    unit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
    unit.setGravity(Gravity.CENTER);
    speed.addView(unit);
    mPanel.addView(speed);
    mSign = new SpeedLimitView(a, null);
    final LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(54), dp(54));
    sp.setMarginStart(dp(6));
    mPanel.addView(mSign, sp);
    mPanel.setContentDescription("سرعة السيارة");
    mPanel.setVisibility(View.GONE);
    root.addView(mPanel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                                                     Gravity.TOP | Gravity.LEFT));
  }

  private int dp(float v)
  {
    return Math.round(v * mActivity.getResources().getDisplayMetrics().density);
  }

  void start()
  {
    mLocation.removeListener(this);
    mLocation.addListener(this);
    mUi.removeCallbacks(this);
    run();
  }

  void stop()
  {
    mLocation.removeListener(this);
    mUi.removeCallbacks(this);
    Framework.nativeResetRoadSpeedLimit();
  }

  @Override
  public void onLocationUpdated(@NonNull Location l)
  {
    final long now = SystemClock.elapsedRealtime();
    mFixAt = now;
    final double speed = l.hasSpeed() ? l.getSpeed() * 3.6 : 0;
    if (speed > 8 && l.hasBearing())
    {
      mAskedAt = now;
      final double limit = Framework.nativeGetRoadSpeedLimit(l.getLatitude(), l.getLongitude(), l.getBearing());
      if (limit > 0)
      {
        mLimit = Math.round(limit * 3.6);
        mLimitAt = now;
      }
      else if (now - mLimitAt > 4000) // Not for one fix beside the road.
        mLimit = UNKNOWN;
    }

    final boolean over = mLimit > 0 && speed > mLimit + margin(mActivity);
    mOver = over ? mOver + 1 : 0;
    if (mOver >= 2 && isWarning(mActivity) && (now - mWarnedAt > REPEAT_MS || mWarnedLimit != mLimit))
    {
      mWarnedAt = now;
      mWarnedLimit = mLimit;
      Radio.get(mActivity).sound(1400, 140, 70, 1400, 140, 70, 1400, 140, 0);
      mVoice.say("انتبه للسرعة. المسموح " + Math.round(mLimit));
    }

    mSpeed.setText(String.valueOf(Math.round(speed)));
    mSpeed.setTextColor(over ? ContextCompat.getColor(mActivity, R.color.base_red) : mNormal);
    mSign.setVisibility(mLimit > 0 ? View.VISIBLE : View.GONE);
    if (mLimit > 0)
      mSign.setSpeedLimit((int) mLimit, over);
  }

  /** Shows, hides and places the panel beside the button of the position. */
  @Override
  public void run()
  {
    mUi.postDelayed(this, 1000);
    if (mAskedAt != 0 && SystemClock.elapsedRealtime() - mAskedAt > 60_000)
    {
      // The engine keeps the map file open for these questions, which would hold up its update.
      mAskedAt = 0;
      Framework.nativeResetRoadSpeedLimit();
    }
    final View button = mActivity.findViewById(R.id.my_position);
    final RoutingController routing = RoutingController.get();
    final boolean show = isShown(mActivity) && mFixAt != 0 && SystemClock.elapsedRealtime() - mFixAt < 15_000
        && button != null && button.isShown() && !routing.isNavigating() && !routing.isPlanning();
    mPanel.setVisibility(show ? View.VISIBLE : View.GONE);
    if (!show)
      return;
    mPanel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
    final int[] b = new int[2];
    final int[] r = new int[2];
    button.getLocationInWindow(b);
    mRoot.getLocationInWindow(r);
    final int x = b[0] - r[0];
    final int y = b[1] - r[1];
    final boolean wide = mRoot.getWidth() > dp(700);
    final int w = mPanel.getMeasuredWidth();
    final int h = mPanel.getMeasuredHeight();
    // In portrait the row of buttons fills the bottom: one step higher.
    int bottom = b[1] - r[1] + button.getHeight() - (wide ? 0 : dp(72));
    // The card of a place has its own row of buttons at the bottom.
    final View card = mActivity.findViewById(R.id.pp_buttons_layout);
    if (card != null && card.isShown() && card.getHeight() > 0)
    {
      card.getLocationInWindow(b);
      if (b[1] - r[1] > mRoot.getHeight() / 2 && b[1] - r[1] < mRoot.getHeight() - dp(4))
        bottom = Math.min(bottom, b[1] - r[1] - dp(8));
    }
    mPanel.setTranslationX(x < mRoot.getWidth() / 2 ? x + button.getWidth() + dp(12) : x - w - dp(12));
    // In a corner at the top the panel begins where the button does.
    final boolean top = button.getRootView().findViewById(R.id.dk_left_top) != null;
    mPanel.setTranslationY(top ? y : bottom - h);
  }
}

package sa.desertking;

import android.app.Activity;
import android.content.Context;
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
import app.organicmaps.R;
import app.organicmaps.util.ThemeUtils;
import java.util.Locale;

/**
 * «تسجيل المسار على الخريطة», switched on in the settings: the recording button stays on the map, and
 * while a track is recorded its time, distance and the speed are shown beside it.
 */
public final class RecordPanel implements Runnable
{
  private final Activity mActivity;
  private final FrameLayout mRoot;
  private final TextView mText;
  private final Handler mUi = new Handler(Looper.getMainLooper());

  public static boolean isOnMap(@NonNull Context c)
  {
    return FloatService.prefs(c).getBoolean("record_on_map", false);
  }

  public static void setOnMap(@NonNull Context c, boolean on)
  {
    FloatService.prefs(c).edit().putBoolean("record_on_map", on).apply();
  }

  RecordPanel(@NonNull Activity a, @NonNull FrameLayout root)
  {
    mActivity = a;
    mRoot = root;
    mText = new TextView(a);
    mText.setTextAppearance(a, R.style.MwmTextAppearance_Body1);
    mText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16); // As large as the buttons, not as the menus.
    mText.setGravity(Gravity.CENTER);
    mText.setPadding(dp(14), dp(8), dp(14), dp(8));
    final GradientDrawable bg = new GradientDrawable();
    bg.setColor(ThemeUtils.getColor(a, R.attr.cardBackground));
    bg.setCornerRadius(dp(16));
    bg.setStroke(dp(1.5f), Sides.lineColor());
    mText.setBackground(bg);
    mText.setElevation(dp(4));
    mText.setVisibility(View.GONE);
    root.addView(mText, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT));
  }

  void start()
  {
    mUi.removeCallbacks(this);
    run();
  }

  void stop()
  {
    mUi.removeCallbacks(this);
  }

  private int dp(float v)
  {
    return Math.round(v * mActivity.getResources().getDisplayMetrics().density);
  }

  @Override
  public void run()
  {
    mUi.postDelayed(this, 1000);
    final View button = mActivity.findViewById(R.id.track_recording_status);
    final long began = Trail.began();
    if (began == 0 || button == null || !button.isShown() || !isOnMap(mActivity))
    {
      mText.setVisibility(View.GONE);
      return;
    }
    mText.setText(text((SystemClock.elapsedRealtime() - began) / 1000, Trail.metres(),
                       Radio.get(mActivity).position()));
    mText.setVisibility(View.VISIBLE);

    // Beside the button, wherever the toolbars of the map push it; below it on a narrow screen.
    mText.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
    final int w = mText.getMeasuredWidth();
    final int h = mText.getMeasuredHeight();
    final int[] b = new int[2];
    final int[] r = new int[2];
    button.getLocationInWindow(b);
    mRoot.getLocationInWindow(r);
    final int left = b[0] - r[0];
    final int top = b[1] - r[1];
    final boolean atLeft = left < mRoot.getWidth() / 2;
    // Not beside it where the buttons lie in a row.
    final View stack = button.getParent() == null ? null : (View) button.getParent().getParent();
    final boolean row = stack instanceof LinearLayout && ((LinearLayout) stack).getOrientation() == LinearLayout.HORIZONTAL;
    final boolean wide = mRoot.getWidth() > dp(800) && !row;
    if (atLeft)
      mText.setTranslationX(wide ? left + button.getWidth() + dp(8) : left);
    else
      mText.setTranslationX(wide ? left - w - dp(8) : left + button.getWidth() - w);
    mText.setTranslationY(wide ? top + (button.getHeight() - h) / 2f : top + button.getHeight() + dp(8));
  }

  private static String text(long seconds, double metres, Location l)
  {
    final String time = seconds < 3600
        ? String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60)
        : String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
    final boolean fresh = l != null && l.hasSpeed() && System.currentTimeMillis() - l.getTime() < 10_000;
    return time + "  ·  " + PathGuide.shown(metres) + "  ·  " + (fresh ? Math.round(l.getSpeed() * 3.6f) : 0) + " كم/س";
  }
}

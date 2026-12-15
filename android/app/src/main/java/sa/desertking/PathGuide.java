package sa.desertking;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import app.organicmaps.MwmApplication;
import app.organicmaps.R;
import app.organicmaps.sdk.location.LocationHelper;
import app.organicmaps.sdk.location.LocationListener;
import app.organicmaps.util.ThemeUtils;
import java.util.List;
import java.util.Locale;

/** The card at the top of the map that leads along a recorded line: arrow, distance left, off-track warning. */
final class PathGuide implements LocationListener
{
  private static final double OFF_TRACK_M = 60;
  private static final long REPEAT_MS = 45_000;

  private final Activity mActivity;
  private final LocationHelper mLocation;
  private final LinearLayout mCard;
  private final ImageView mArrow;
  private final int mNormal;
  private final TextView mText;
  // Kept while Android rebuilds the screen.
  private static PathFollower sPath;
  private static String sName = "";

  private PathFollower mPath;
  private String mName = "";
  private TextToSpeech mTts;
  private boolean mTtsReady;
  private String mPending;
  private int mOffCount;
  private long mWarnedAt;
  private boolean mArrived;
  private double mHeading = Double.NaN;

  PathGuide(@NonNull Activity activity, @NonNull FrameLayout root)
  {
    mActivity = activity;
    mLocation = MwmApplication.from(activity).getLocationHelper();

    mCard = new LinearLayout(activity);
    mCard.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    mCard.setGravity(Gravity.CENTER_VERTICAL);
    mCard.setPadding(dp(12), dp(8), dp(4), dp(8));
    final GradientDrawable bg = new GradientDrawable();
    bg.setColor(ThemeUtils.getColor(activity, R.attr.cardBackground));
    bg.setCornerRadius(dp(16));
    mCard.setBackground(bg);
    mCard.setElevation(dp(4));

    mNormal = ThemeUtils.getColor(activity, R.attr.iconTint);
    mArrow = new ImageView(activity);
    mArrow.setImageResource(R.drawable.ic_dk_arrow);
    mArrow.setColorFilter(mNormal);
    mCard.addView(mArrow, new LinearLayout.LayoutParams(dp(48), dp(48)));
    mText = new TextView(activity);
    mText.setTextAppearance(activity, R.style.MwmTextAppearance_Body1);
    mText.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
    final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    lp.setMarginStart(dp(12));
    mCard.addView(mText, lp);
    final ImageView stop = new ImageView(activity);
    stop.setImageResource(R.drawable.ic_close);
    stop.setColorFilter(mNormal);
    stop.setScaleType(ImageView.ScaleType.CENTER);
    stop.setContentDescription("إيقاف");
    stop.setOnClickListener(v -> stop());
    mCard.addView(stop, new LinearLayout.LayoutParams(dp(48), dp(48)));

    final int screen = activity.getResources().getDisplayMetrics().widthPixels;
    final FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(
        Math.min(dp(440), screen - dp(24)), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
    fp.topMargin = dp(36);
    mCard.setVisibility(View.GONE);
    root.addView(mCard, fp);

    // The screen was rebuilt (rotation, day and night) in the middle of a walk: go on.
    if (sPath != null)
      resume();
  }

  private int dp(float v)
  {
    return Math.round(v * mActivity.getResources().getDisplayMetrics().density);
  }

  boolean start(@NonNull String name, @NonNull List<double[]> pts, boolean reverse)
  {
    final PathFollower p = new PathFollower(pts, reverse);
    if (!p.valid())
      return false;
    stop();
    sPath = p;
    sName = name;
    resume();
    say("بدأ التوجيه على المسار. المسافة " + spoken(p.total()));
    return true;
  }

  private void resume()
  {
    mPath = sPath;
    mName = sName;
    mOffCount = 0;
    mWarnedAt = 0;
    mArrived = false;
    mArrow.setVisibility(View.VISIBLE);
    mText.setText(mName + "\nأنتظر إشارة GPS…");
    mCard.setVisibility(View.VISIBLE);
    mLocation.addListener(this);
    final Location last = mLocation.getSavedLocation();
    if (last != null)
      onLocationUpdated(last);
  }

  boolean active()
  {
    return mPath != null;
  }

  void stop()
  {
    if (mPath == null)
      return;
    mPath = null;
    sPath = null;
    mLocation.removeListener(this);
    mCard.setVisibility(View.GONE);
  }

  void destroy(boolean finishing)
  {
    if (finishing)
      stop();
    else if (mPath != null)
      mLocation.removeListener(this);
    if (mTts != null)
      mTts.shutdown();
    mTts = null;
  }

  @Override
  public void onLocationUpdated(@NonNull Location l)
  {
    if (mPath == null)
      return;
    mPath.update(l.getLatitude(), l.getLongitude());

    // On the move the GPS course is right; standing still, the compass (where the screen has one).
    if (l.hasBearing() && l.getSpeed() > 0.8f)
      mHeading = l.getBearing();
    else
    {
      final double north = MwmApplication.from(mActivity).getSensorHelper().getSavedNorth();
      if (!Double.isNaN(north) && north != 0)
        mHeading = Math.toDegrees(north);
    }

    if (mPath.arrived && !mArrived)
    {
      mArrived = true;
      mArrow.setVisibility(View.GONE);
      mText.setText(mName + "\n🏁 وصلت إلى نهاية المسار");
      say("وصلت إلى نهاية المسار");
    }
    if (mArrived)
      return;

    mArrow.setRotation((float) (mPath.bearing - (Double.isNaN(mHeading) ? 0 : mHeading)));
    final boolean off = mPath.offM > OFF_TRACK_M;
    mText.setText(mName + "\nالباقي " + shown(mPath.leftM)
                  + (off ? "  ·  ⚠️ بعيد عن المسار " + shown(mPath.offM) : "  ·  على المسار")
                  + (Double.isNaN(mHeading) ? "\nالسهم من الشمال حتى تتحرك" : ""));
    mArrow.setColorFilter(off ? ContextCompat.getColor(mActivity, R.color.base_red) : mNormal);

    mOffCount = off ? mOffCount + 1 : 0;
    final long now = System.currentTimeMillis();
    if (mOffCount >= 3 && now - mWarnedAt > REPEAT_MS)
    {
      mWarnedAt = now;
      say("انتبه، ابتعدت عن المسار " + spoken(mPath.offM));
    }
  }

  static String shown(double m)
  {
    return m < 1000 ? Math.round(m) + " م" : String.format(Locale.US, "%.1f كم", m / 1000);
  }

  private static String spoken(double m)
  {
    return m < 1000 ? Math.round(m / 10) * 10 + " متر" : String.format(Locale.US, "%.1f كيلومتر", m / 1000);
  }

  private void say(String s)
  {
    if (mTtsReady)
    {
      mTts.speak(s, TextToSpeech.QUEUE_ADD, null, "dk");
      return;
    }
    mPending = s;
    if (mTts == null)
      mTts = new TextToSpeech(mActivity.getApplicationContext(), status -> mActivity.runOnUiThread(() -> {
        if (status != TextToSpeech.SUCCESS || mTts == null)
          return;
        mTts.setLanguage(new Locale("ar"));
        mTtsReady = true;
        if (mPending != null)
          say(mPending);
        mPending = null;
      }));
  }
}

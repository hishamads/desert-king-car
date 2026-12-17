package sa.desertking;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.Shader;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import app.organicmaps.R;
import app.organicmaps.sdk.bookmarks.data.BookmarkManager;
import app.organicmaps.sdk.bookmarks.data.PredefinedColors;
import app.organicmaps.util.ThemeUtils;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * How a track looks: colour, kind and width of its line, chosen from samples of the line itself, with a picture of the
 * result above them. On the page of a track, and in the settings for the new ones.
 */
public final class TrackLook extends LinearLayout
{
  private static final int GREEN = 0xFF37653F;
  /** The colour of each new track is another one. */
  public static final int ANY = 0;
  /** The chip that opens the bars of any colour. No line has this one: it is not opaque. */
  private static final int OWN = 1;

  private static final int[] WIDTHS = {4, 6, 9, 13};
  private static final int WIDTH_MIN = 2, WIDTH_MAX = 20;
  private static final String[] WIDTH_NAMES = {"رفيع", "متوسط", "عريض", "عريض جدًا"};
  private static final String[] STYLE_NAMES = {"متصل", "متقطع", "منقط"};

  public interface Listener
  {
    void onColor(int color);
  }

  private int mColor;
  private int mStyle;
  private int mWidth;
  @NonNull
  private String mName = "";
  @Nullable
  private Listener mListener;
  private final Picture mPicture;
  private final List<Chip> mChips = new ArrayList<>();
  private final ColorBars mBars;
  private final SeekBar mWidthBar;
  private final TextView mWidthTitle;
  private boolean mOwn;
  @Nullable
  private MaterialSwitch mShown;
  @Nullable
  private MaterialSwitch mNamed;

  public TrackLook(@NonNull Context c, int style, int width, int color, boolean withAny)
  {
    super(c);
    mStyle = Math.max(0, Math.min(2, style));
    mWidth = Math.max(WIDTH_MIN, Math.min(WIDTH_MAX, width));
    mColor = color;
    setOrientation(VERTICAL);
    setLayoutDirection(LAYOUT_DIRECTION_RTL);

    mPicture = new Picture(c);
    addView(mPicture, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(96)));

    final LinearLayout colors = row();
    if (withAny)
      addChip(colors, new Chip(c, 0, ANY, "لون مختلف لكل مسار"), dp(52), dp(52));
    for (int i : PredefinedColors.getAllPredefinedColors())
      addChip(colors, new Chip(c, 0, PredefinedColors.getColor(i), "لون " + i), dp(52), dp(52));
    addChip(colors, new Chip(c, 0, OWN, "لون مخصص"), dp(52), dp(52), withAny ? 1 : 0);
    final HorizontalScrollView scroll = new HorizontalScrollView(c);
    scroll.setHorizontalScrollBarEnabled(false);
    scroll.addView(colors);
    addTitled("اللون", scroll);
    mBars = new ColorBars(c);
    addView(mBars, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(116)));
    mOwn = isOwn(color);
    if (mOwn)
      mBars.take(color);

    final LinearLayout styles = row();
    for (int i = 0; i < STYLE_NAMES.length; i++)
      addChip(styles, new Chip(c, 1, i, STYLE_NAMES[i]), dp(104), dp(64));
    final LinearLayout widths = row();
    for (int i = 0; i < WIDTHS.length; i++)
      addChip(widths, new Chip(c, 2, WIDTHS[i], WIDTH_NAMES[i]), dp(104), dp(64));

    mWidthTitle = title("");
    mWidthBar = new SeekBar(c);
    mWidthBar.setContentDescription("السماكة");
    mWidthBar.setMax(WIDTH_MAX - WIDTH_MIN);
    mWidthBar.setPadding(dp(20), dp(10), dp(20), dp(10));
    mWidthBar.setMinimumHeight(dp(48));
    mWidthBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      @Override
      public void onProgressChanged(SeekBar bar, int progress, boolean byUser)
      {
        if (!byUser)
          return;
        mWidth = WIDTH_MIN + progress;
        TrackLook.this.refresh();
      }

      @Override
      public void onStartTrackingTouch(SeekBar bar)
      {}

      @Override
      public void onStopTrackingTouch(SeekBar bar)
      {}
    });

    // Side by side in the car, one under the other where the screen is narrow.
    if (c.getResources().getConfiguration().screenWidthDp >= 880)
    {
      final LinearLayout both = new LinearLayout(c);
      final LinearLayout a = new LinearLayout(c), b = new LinearLayout(c);
      a.setOrientation(VERTICAL);
      b.setOrientation(VERTICAL);
      a.addView(title("نوع الخط"));
      a.addView(styles);
      b.addView(mWidthTitle);
      b.addView(widths);
      b.addView(mWidthBar, new LayoutParams(dp(440), ViewGroup.LayoutParams.WRAP_CONTENT));
      final LayoutParams gap = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
      gap.setMarginEnd(dp(28));
      both.addView(a, gap);
      both.addView(b);
      addView(both);
    }
    else
    {
      addTitled("نوع الخط", scrolled(styles));
      addView(mWidthTitle);
      addView(scrolled(widths));
      addView(mWidthBar, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }
    refresh();
  }

  private View scrolled(@NonNull View v)
  {
    final HorizontalScrollView s = new HorizontalScrollView(getContext());
    s.setHorizontalScrollBarEnabled(false);
    s.addView(v);
    return s;
  }

  private static boolean isOwn(int color)
  {
    if (color == ANY)
      return false;
    for (int i : PredefinedColors.getAllPredefinedColors())
      if (PredefinedColors.getColor(i) == color)
        return false;
    return true;
  }

  /** For a saved track: whether it is on the map, and its name on it. */
  public void addSwitches(boolean shown, boolean named)
  {
    addView(title("على الخريطة"));
    final LinearLayout pair = row();
    final boolean wide = getResources().getConfiguration().screenWidthDp >= 880;
    pair.setOrientation(wide ? HORIZONTAL : VERTICAL);
    addView(pair);
    mShown = addSwitch(pair, "إظهار هذا المسار", shown, wide);
    mNamed = addSwitch(pair, "إظهار اسمه على الخط", named, wide);
    mShown.setOnCheckedChangeListener((b, on) -> refresh());
    mNamed.setOnCheckedChangeListener((b, on) -> refresh());
    refresh();
  }

  private MaterialSwitch addSwitch(@NonNull LinearLayout pair, @NonNull String text, boolean on, boolean wide)
  {
    final MaterialSwitch s = new MaterialSwitch(getContext());
    s.setText(text);
    s.setTextSize(16);
    s.setChecked(on);
    s.setMinHeight(dp(52));
    // Not across the whole screen of the car: the switch has to stand near its words.
    final LayoutParams lp = new LayoutParams(wide ? dp(340) : ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    lp.setMarginEnd(wide ? dp(36) : 0);
    pair.addView(s, lp);
    return s;
  }

  public boolean isShownOnMap()
  {
    return mShown == null || mShown.isChecked();
  }

  public boolean isNamedOnMap()
  {
    return mNamed == null || mNamed.isChecked();
  }

  public void setName(@Nullable CharSequence name)
  {
    mName = name == null ? "" : name.toString();
    mPicture.invalidate();
  }

  public void setColor(int color)
  {
    mColor = color;
    mOwn = isOwn(color);
    refresh();
  }

  public void setListener(@Nullable Listener l)
  {
    mListener = l;
  }

  public int color()
  {
    return mColor;
  }

  public int style()
  {
    return mStyle;
  }

  public int width()
  {
    return mWidth;
  }

  private void refresh()
  {
    for (Chip chip : mChips)
      chip.refresh();
    mBars.setVisibility(mOwn ? VISIBLE : GONE);
    mWidthTitle.setText("السماكة: " + mWidth);
    mWidthBar.setProgress(mWidth - WIDTH_MIN);
    if (mNamed != null)
      mNamed.setEnabled(isShownOnMap());
    mPicture.setAlpha(isShownOnMap() ? 1f : 0.4f);
    mPicture.invalidate();
  }

  private int dp(float v)
  {
    return Math.round(v * getResources().getDisplayMetrics().density);
  }

  private LinearLayout row()
  {
    final LinearLayout r = new LinearLayout(getContext());
    r.setLayoutDirection(LAYOUT_DIRECTION_RTL);
    return r;
  }

  private TextView title(@NonNull String s)
  {
    final TextView t = new TextView(getContext());
    t.setText(s);
    t.setTextSize(14);
    t.setTextColor(textColor(getContext(), android.R.attr.textColorSecondary));
    t.setPadding(0, dp(10), 0, dp(4));
    return t;
  }

  private void addTitled(@NonNull String s, @NonNull View v)
  {
    addView(title(s));
    addView(v);
  }

  private void addChip(@NonNull LinearLayout row, @NonNull Chip chip, int w, int h)
  {
    addChip(row, chip, w, h, row.getChildCount());
  }

  private void addChip(@NonNull LinearLayout row, @NonNull Chip chip, int w, int h, int place)
  {
    mChips.add(chip);
    final LayoutParams lp = new LayoutParams(w, h);
    lp.setMarginEnd(dp(8));
    row.addView(chip, place, lp);
  }

  /** The line as the map draws it. */
  private void setLine(@NonNull Paint p, int color, int style, float width)
  {
    p.setStyle(Paint.Style.STROKE);
    p.setColor(color);
    p.setStrokeWidth(width);
    p.setStrokeJoin(Paint.Join.ROUND);
    p.setStrokeCap(style == 1 ? Paint.Cap.BUTT : Paint.Cap.ROUND);
    p.setPathEffect(style == 0   ? null
                    : style == 1 ? new DashPathEffect(new float[] {width * 3, width * 2}, 0)
                                 : new DashPathEffect(new float[] {0.01f, width * 1.75f}, 0));
  }

  private static int textColor(@NonNull Context c, int attr)
  {
    final android.content.res.TypedArray a = c.obtainStyledAttributes(new int[] {attr});
    final int color = a.getColor(0, Color.GRAY);
    a.recycle();
    return color;
  }

  private static boolean isDark(@NonNull Context c)
  {
    return ColorUtils.calculateLuminance(ThemeUtils.getColor(c, R.attr.cardBackground)) < 0.3;
  }

  private int shownColor()
  {
    return mColor == ANY ? 0xFF1E88E5 : mColor;
  }

  /** A piece of a map with the track on it. */
  private final class Picture extends View
  {
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mPath = new Path();
    private final Path mClip = new Path();

    Picture(@NonNull Context c)
    {
      super(c);
    }

    @Override
    protected void onDraw(@NonNull Canvas g)
    {
      final float w = getWidth(), h = getHeight();
      final boolean dark = isDark(getContext());
      mClip.reset();
      mClip.addRoundRect(0, 0, w, h, dp(12), dp(12), Path.Direction.CW);
      g.save();
      g.clipPath(mClip);
      g.drawColor(dark ? 0xFF1C1C1C : 0xFFF5E9D6);

      mPaint.setPathEffect(null);
      mPaint.setStyle(Paint.Style.STROKE);
      mPaint.setStrokeCap(Paint.Cap.BUTT);
      mPaint.setStrokeWidth(dp(6));
      mPaint.setColor(dark ? 0xFF3A3A3A : Color.WHITE);
      g.drawLine(w * 0.12f, -10, w * 0.28f, h + 10, mPaint);
      g.drawLine(w * 0.66f, -10, w * 0.6f, h + 10, mPaint);
      g.drawLine(-10, h * 0.82f, w + 10, h * 0.2f, mPaint);

      mPath.reset();
      mPath.moveTo(dp(24), h * 0.72f);
      mPath.cubicTo(w * 0.25f, h * 0.1f, w * 0.35f, h * 0.45f, w * 0.5f, h * 0.55f);
      mPath.cubicTo(w * 0.68f, h * 0.68f, w * 0.78f, h * 0.9f, w - dp(24), h * 0.38f);
      setLine(mPaint, shownColor(), mStyle, dp(mWidth));
      g.drawPath(mPath, mPaint);

      if (!mName.isEmpty() && isNamedOnMap())
      {
        mPaint.setPathEffect(null);
        mPaint.setTextSize(dp(14));
        mPaint.setTextAlign(Paint.Align.CENTER);
        final PathMeasure m = new PathMeasure(mPath, false);
        final float[] at = new float[2];
        m.getPosTan(m.getLength() / 2, at, null);
        final float y = at[1] + dp(5);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(dp(4));
        mPaint.setColor(dark ? Color.BLACK : Color.WHITE);
        g.drawText(mName, at[0], y, mPaint);
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setColor(readable(shownColor(), dark));
        g.drawText(mName, at[0], y, mPaint);
      }
      g.restore();
    }
  }

  /** The same as the engine does with the names on the map. */
  private static int readable(int c, boolean dark)
  {
    final double light = (0.3 * Color.red(c) + 0.59 * Color.green(c) + 0.11 * Color.blue(c)) / 255;
    final int[] v = {Color.red(c), Color.green(c), Color.blue(c)};
    for (int i = 0; i < 3; i++)
      v[i] = (int) (dark ? (light < 0.6 ? v[i] + (255 - v[i]) * (0.6 - light) : v[i])
                         : (light > 0.35 ? v[i] * 0.35 / light : v[i]));
    return Color.rgb(v[0], v[1], v[2]);
  }

  /** Any colour: one bar for its kind, one for how dark or light it is. Large, for a finger in the car. */
  private final class ColorBars extends View
  {
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float mHue = 25;
    private float mLight = 0.45f;
    private int mHeld = -1;

    ColorBars(@NonNull Context c)
    {
      super(c);
      setContentDescription("اسحب لاختيار أي لون");
    }

    void take(int color)
    {
      final float[] hsl = new float[3];
      ColorUtils.colorToHSL(color, hsl);
      mHue = hsl[0];
      mLight = Math.max(0.1f, Math.min(0.9f, hsl[2]));
    }

    int color()
    {
      return at(mHue, mLight);
    }

    private int at(float hue, float light)
    {
      return ColorUtils.HSLToColor(new float[] {Math.min(359.9f, hue), 0.9f, light});
    }

    private RectF bar(int i)
    {
      final float h = dp(40), top = dp(10) + i * (h + dp(14));
      return new RectF(dp(8), top, getWidth() - dp(8), top + h);
    }

    @Override
    protected void onDraw(@NonNull Canvas g)
    {
      for (int i = 0; i < 2; i++)
      {
        final RectF r = bar(i);
        final int[] colors = new int[13];
        for (int k = 0; k < colors.length; k++)
        {
          final float t = k / (colors.length - 1f);
          colors[k] = i == 0 ? at(t * 360, 0.5f) : at(mHue, 0.1f + t * 0.8f);
        }
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setColor(Color.WHITE);
        mPaint.setShader(new LinearGradient(r.left + dp(20), 0, r.right - dp(20), 0, colors, null, Shader.TileMode.CLAMP));
        g.drawRoundRect(r, dp(20), dp(20), mPaint);
        mPaint.setShader(null);

        final float t = i == 0 ? mHue / 360 : (mLight - 0.1f) / 0.8f;
        final float x = r.left + dp(20) + t * (r.width() - dp(40));
        mPaint.setColor(0x55000000);
        g.drawCircle(x, r.centerY(), dp(23), mPaint);
        mPaint.setColor(Color.WHITE);
        g.drawCircle(x, r.centerY(), dp(22), mPaint);
        mPaint.setColor(i == 0 ? at(mHue, 0.5f) : color());
        g.drawCircle(x, r.centerY(), dp(17), mPaint);
      }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(@NonNull MotionEvent e)
    {
      if (e.getActionMasked() == MotionEvent.ACTION_DOWN)
      {
        mHeld = e.getY() < bar(0).bottom + dp(7) ? 0 : 1;
        getParent().requestDisallowInterceptTouchEvent(true);
      }
      final RectF r = bar(mHeld);
      final float t = Math.max(0, Math.min(1, (e.getX() - r.left - dp(20)) / (r.width() - dp(40))));
      if (mHeld == 0)
        mHue = t * 360;
      else
        mLight = 0.1f + t * 0.8f;
      mColor = color();
      invalidate();
      mPicture.invalidate();
      if (e.getActionMasked() == MotionEvent.ACTION_UP)
      {
        if (mListener != null)
          mListener.onColor(mColor);
        TrackLook.this.refresh();
      }
      return true;
    }
  }

  private final class Chip extends View
  {
    private final int mKind; // 0 colour, 1 style, 2 width
    private final int mValue;
    private final String mLabel;
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    Chip(@NonNull Context c, int kind, int value, @NonNull String label)
    {
      super(c);
      mKind = kind;
      mValue = value;
      mLabel = label;
      setContentDescription(label);
      setFocusable(true);
      setOnClickListener(v -> {
        if (mKind == 0)
        {
          if (mValue == OWN && !mOwn)
          {
            // Begins at the colour the track has, so that a small change is a small move.
            if (mColor != ANY)
              mBars.take(mColor);
            mBars.invalidate();
          }
          mOwn = mValue == OWN;
          mColor = mOwn ? mBars.color() : mValue;
          if (mListener != null)
            mListener.onColor(mColor);
        }
        else if (mKind == 1)
          mStyle = mValue;
        else
          mWidth = mValue;
        TrackLook.this.refresh();
      });
    }

    private boolean chosen()
    {
      if (mKind == 0)
        return mValue == OWN ? mOwn : !mOwn && mValue == mColor;
      return mValue == (mKind == 1 ? mStyle : mWidth);
    }

    void refresh()
    {
      setSelected(chosen());
      if (mKind != 0)
      {
        final GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        final boolean dark = isDark(getContext());
        bg.setColor(chosen() ? (dark ? 0xFF24382A : 0xFFE3EFE5) : (dark ? 0xFF303030 : 0xFFF0F0F0));
        if (chosen())
          bg.setStroke(dp(2), dark ? 0xFF7CB588 : GREEN);
        setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), bg, null));
      }
      invalidate();
    }

    @Override
    protected void onDraw(@NonNull Canvas g)
    {
      final float w = getWidth(), h = getHeight();
      final int text = textColor(getContext(), android.R.attr.textColorPrimary);
      mPaint.setShader(null);
      mPaint.setPathEffect(null);
      if (mKind == 0)
      {
        final float r = Math.min(w, h) / 2 - dp(6);
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setColor(mValue == ANY ? Color.WHITE : mValue == OWN ? (mOwn ? mColor : 0xFF9E9E9E) : mValue);
        if (mValue == ANY)
          mPaint.setShader(new SweepGradient(w / 2, h / 2,
              new int[] {0xFFE53935, 0xFFFDD835, 0xFF43A047, 0xFF1E88E5, 0xFF8E24AA, 0xFFE53935}, null));
        g.drawCircle(w / 2, h / 2, r, mPaint);
        mPaint.setShader(null);
        if (mValue == OWN)
        {
          // A plus: «another one».
          mPaint.setStyle(Paint.Style.STROKE);
          mPaint.setStrokeCap(Paint.Cap.ROUND);
          mPaint.setStrokeWidth(dp(3));
          mPaint.setColor(Color.WHITE);
          g.drawLine(w / 2 - dp(8), h / 2, w / 2 + dp(8), h / 2, mPaint);
          g.drawLine(w / 2, h / 2 - dp(8), w / 2, h / 2 + dp(8), mPaint);
        }
        if (chosen())
        {
          mPaint.setStyle(Paint.Style.STROKE);
          mPaint.setStrokeWidth(dp(3));
          mPaint.setColor(text);
          g.drawCircle(w / 2, h / 2, r + dp(4), mPaint);
        }
        return;
      }
      setLine(mPaint, text, mKind == 1 ? mValue : 0, dp(mKind == 1 ? 6 : mValue));
      g.drawLine(dp(18), h * 0.34f, w - dp(18), h * 0.34f, mPaint);
      mPaint.setPathEffect(null);
      mPaint.setStyle(Paint.Style.FILL);
      mPaint.setTextAlign(Paint.Align.CENTER);
      mPaint.setTextSize(14 * getResources().getDisplayMetrics().scaledDensity);
      g.drawText(mLabel, w / 2, h - dp(12), mPaint);
    }
  }

  // ------------------------------------------------------------------ for the pages

  /** In the settings: for the tracks to come and the one being recorded. */
  public static void editNew(@NonNull Context c)
  {
    final int[] now = BookmarkManager.nativeGetNewTrackLine();
    final TrackLook look = new TrackLook(c, now[0], now[1], now[2], true);
    look.setName("مسار جديد");
    final int pad = look.dp(20);
    look.setPadding(pad, look.dp(8), pad, 0);
    final android.widget.ScrollView scroll = new android.widget.ScrollView(c);
    scroll.addView(look);
    new MaterialAlertDialogBuilder(c)
        .setTitle(R.string.dk_new_tracks)
        .setView(scroll)
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(R.string.save,
                           (d, i) -> BookmarkManager.nativeSetNewTrackLine(look.style(), look.width(), look.color()))
        .show();
  }

  /** «16 ديسمبر 2026، 4:30 م», or nothing when the file of the track does not know it. */
  @NonNull
  public static String recordedAt(long trackId)
  {
    final long s = BookmarkManager.nativeGetTrackLine(trackId)[2];
    return s <= 0 ? "" : format("d MMMM yyyy، h:mm a").format(new Date(s * 1000));
  }

  /** The name of a track that was just recorded: it stands on the map, and has to tell one from another. */
  @NonNull
  public static String newName()
  {
    return "مسار " + format("d MMMM h:mm a").format(new Date());
  }

  private static SimpleDateFormat format(@NonNull String pattern)
  {
    return new SimpleDateFormat(pattern, Locale.forLanguageTag("ar-EG-u-nu-latn"));
  }

  /** A track was chosen in the list or is being followed: it has to be seen, also when it was hidden. */
  public static void makeSeen(@NonNull Context c, long trackId)
  {
    final long[] line = BookmarkManager.nativeGetTrackLine(trackId);
    if (line[3] == 0)
    {
      BookmarkManager.nativeSetTrackShown(trackId, true, line[4] != 0);
      Alerts.toast(c, "أظهرت هذا المسار على الخريطة");
    }
    makeSeen(c);
  }

  private static void makeSeen(@NonNull Context c)
  {
    final int shown = BookmarkManager.nativeGetTracksShown();
    if ((shown & 1) != 0)
      return;
    BookmarkManager.nativeSetTracksShown(true, (shown & 2) != 0);
    Alerts.toast(c, "أظهرت «مساراتي» على الخريطة");
  }
}

package sa.desertking;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import app.organicmaps.R;
import app.organicmaps.util.ThemeUtils;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.shape.MaterialShapeDrawable;

/**
 * «أماكن الأزرار على الخريطة»: each group of buttons of the wide screen stands at the left, near the driver, or at
 * the right. The layout is map_buttons_layout_car.xml, with a stack in each corner; this puts the groups into them.
 */
@SuppressLint("RtlHardcoded")
public final class Sides
{
  public static final String SPEED = "side_speed";
  public static final String MENU = "side_menu";
  public static final String LAYERS = "side_layers";
  public static final String RECORD = "side_record";
  public static final String ZOOM = "side_zoom";
  public static final String[] ALL = {SPEED, MENU, LAYERS, RECORD, ZOOM};

  private Sides() {}

  public static boolean isLeft(@NonNull Context c, @NonNull String group)
  {
    return FloatService.prefs(c).getBoolean(group, !SPEED.equals(group));
  }

  public static void setLeft(@NonNull Context c, @NonNull String group, boolean left)
  {
    FloatService.prefs(c).edit().putBoolean(group, left).apply();
  }

  public static boolean isWide(@NonNull Context c)
  {
    return c.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
  }

  /** Puts the groups where the settings say. Also after the settings changed them. */
  public static void place(@Nullable View frame)
  {
    if (frame == null || frame.findViewById(R.id.dk_left_top) == null)
      return;
    final Context c = frame.getContext();
    final boolean speedLeft = isLeft(c, SPEED);
    final int[][] wanted = {
        // Beside the position and the recording stand their panels. So the position is the first at the right, where
        // the panel grows to the left, and the last at the left.
        speedLeft ? null : new int[] {R.id.dk_group_position, R.id.dk_right_top},
        {R.id.dk_group_layers, isLeft(c, LAYERS) ? R.id.dk_left_top : R.id.dk_right_top},
        {R.id.dk_group_record, isLeft(c, RECORD) ? R.id.dk_left_top : R.id.dk_right_top},
        speedLeft ? new int[] {R.id.dk_group_position, R.id.dk_left_top} : null,
        {R.id.dk_group_zoom, isLeft(c, ZOOM) ? R.id.dk_left_bottom : R.id.dk_right_bottom},
        {R.id.map_buttons_bottom, isLeft(c, MENU) ? R.id.dk_left_bottom : R.id.dk_right_bottom},
    };
    boolean changed = false;
    for (int[] w : wanted)
      changed |= w != null && frame.findViewById(w[0]).getParent() != frame.findViewById(w[1]);
    if (changed)
      for (int[] w : wanted)
        if (w != null)
          move(frame, w[0], w[1]);
    fit(frame);
  }

  /** A line around each button: on the satellite picture or in the sun a button without one is lost. */
  public static void outline(@NonNull View v)
  {
    if (v instanceof FloatingActionButton && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
    {
      final MaterialShapeDrawable line =
          new MaterialShapeDrawable(((FloatingActionButton) v).getShapeAppearanceModel());
      line.setFillColor(ColorStateList.valueOf(0));
      line.setStroke(1.5f * v.getResources().getDisplayMetrics().density, lineColor());
      v.setForeground(line);
    }
    else if (v instanceof ViewGroup)
      for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++)
        outline(((ViewGroup) v).getChildAt(i));
  }

  static int lineColor()
  {
    return ThemeUtils.isNightTheme() ? 0x66FFFFFF : 0x4D000000;
  }

  private static void move(@NonNull View frame, int group, int stack)
  {
    final View v = frame.findViewById(group);
    final LinearLayout to = frame.findViewById(stack);
    ((ViewGroup) v.getParent()).removeView(v);
    final LinearLayout.LayoutParams lp =
        new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    lp.gravity = stack == R.id.dk_left_top || stack == R.id.dk_left_bottom ? Gravity.LEFT : Gravity.RIGHT;
    to.addView(v, lp);
  }

  /** The column at the top lies down to a row when large buttons leave it no height. */
  public static void fit(@NonNull View frame)
  {
    if (frame.findViewById(R.id.dk_left_top) == null || frame.getHeight() == 0)
      return;
    fit(frame, frame.findViewById(R.id.dk_left_top), frame.findViewById(R.id.dk_left_bottom));
    fit(frame, frame.findViewById(R.id.dk_right_top), frame.findViewById(R.id.dk_right_bottom));
  }

  private static void fit(@NonNull View frame, @NonNull LinearLayout top, @NonNull View bottom)
  {
    final int gap = frame.getResources().getDimensionPixelSize(R.dimen.margin_half);
    int height = top.getPaddingTop() + gap;
    for (int id : new int[] {R.id.layers_button, R.id.dk_direction, R.id.dk_button, R.id.track_recording_status,
                             R.id.my_position})
    {
      final View b = top.findViewById(id);
      if (b != null && b.getVisibility() == View.VISIBLE)
        height += b.getMeasuredHeight() + gap;
    }
    final boolean row =
        height + bottom.getMeasuredHeight() > frame.getHeight() - frame.getPaddingTop() - frame.getPaddingBottom();
    final int want = row ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL;

    boolean changed = top.getOrientation() != want;
    top.setOrientation(want);
    final LinearLayout layers = frame.findViewById(R.id.dk_group_layers);
    if (layers.getParent() == top)
    {
      final LinearLayout own = layers.findViewById(R.id.dk_buttons);
      changed |= layers.getOrientation() != want;
      layers.setOrientation(want);
      own.setOrientation(want);
      changed |= setGap(own, row, gap);
      changed |= setGap(own.findViewById(R.id.dk_button), row, gap);
    }
    for (int i = 1; i < top.getChildCount(); i++)
      changed |= setGap(top.getChildAt(i), row, gap);
    if (top.getChildCount() > 0)
      changed |= setMargins(top.getChildAt(0), 0, 0);
    if (changed)
      top.post(top::requestLayout);
  }

  private static boolean setGap(@NonNull View v, boolean row, int gap)
  {
    return setMargins(v, row ? gap : 0, row ? 0 : gap);
  }

  private static boolean setMargins(@NonNull View v, int left, int top)
  {
    final ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
    if (lp.leftMargin == left && lp.topMargin == top)
      return false;
    lp.setMargins(left, top, 0, 0);
    v.setLayoutParams(lp);
    return true;
  }

  /** The recording button in navigation, which has a layout of its own. */
  public static void placeRecordInNavigation(@Nullable View button)
  {
    if (button == null || !(button.getLayoutParams() instanceof ConstraintLayout.LayoutParams)
        || !isLeft(button.getContext(), RECORD))
      return;
    final ConstraintLayout.LayoutParams lp = (ConstraintLayout.LayoutParams) button.getLayoutParams();
    lp.rightToRight = ConstraintLayout.LayoutParams.UNSET;
    lp.leftToLeft = ConstraintLayout.LayoutParams.PARENT_ID;
    button.setLayoutParams(lp);
  }

  /** What the buttons of the menu open stands on their side too. For a sheet or the card of a place. */
  public static void placeSheet(@Nullable View sheet)
  {
    if (sheet == null || !isWide(sheet.getContext()))
      return;
    final int side = isLeft(sheet.getContext(), MENU) ? Gravity.LEFT : Gravity.RIGHT;
    final ViewGroup.LayoutParams lp = sheet.getLayoutParams();
    if (lp instanceof CoordinatorLayout.LayoutParams)
      ((CoordinatorLayout.LayoutParams) lp).gravity = Gravity.TOP | side;
    else if (lp instanceof FrameLayout.LayoutParams)
      ((FrameLayout.LayoutParams) lp).gravity = Gravity.TOP | side;
    else
      return;
    sheet.setLayoutParams(lp);
  }

  /**
   * A page with a long list, as the settings. Before Android 11 the views beside and below the toolbar are often not told
   * of the bar at the bottom, and then the last rows cannot be brought up from under it.
   */
  public static void keepListAboveBar(@NonNull View list)
  {
    list.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
      final Rect visible = new Rect();
      v.getWindowVisibleDisplayFrame(visible);
      final int[] at = new int[2];
      v.getLocationOnScreen(at);
      final int hidden = at[1] + v.getHeight() - visible.bottom;
      if (hidden <= v.getPaddingBottom() || hidden > v.getHeight() / 2)
        return;
      if (v instanceof ViewGroup)
        ((ViewGroup) v).setClipToPadding(false);
      v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), hidden);
      v.post(v::requestLayout);
    });
  }

  /**
   * What stands at the top of the map begins under the bar of the car, however high it is, and under the buttons of
   * قمر قنبر. Asked at each layout: before Android 11 the views are often not told of the bars.
   */
  static void keepBelowBar(@NonNull View v, int gapDp, boolean underQamar)
  {
    final View root = (View) v.getParent();
    final int gap = Math.round(gapDp * v.getResources().getDisplayMetrics().density);
    final Runnable place = () -> {
      final WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
      if (insets == null)
        return;
      final int[] at = new int[2];
      root.getLocationInWindow(at);
      int top = Math.max(0, insets.getInsets(WindowInsetsCompat.Type.systemBars()).top - at[1]) + gap;
      final int bar = underQamar ? QamarCard.barHeight(v.getContext()) : 0;
      if (bar > 0)
        top += bar + Math.round(8 * v.getResources().getDisplayMetrics().density);
      final ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
      if (lp.topMargin == top)
        return;
      lp.topMargin = top;
      v.setLayoutParams(lp);
    };
    root.addOnLayoutChangeListener((x, l, t, r, b, ol, ot, or, ob) -> root.post(place));
    v.addOnLayoutChangeListener((x, l, t, r, b, ol, ot, or, ob) -> v.post(place));
    root.post(place);
  }

  /** The end of a long list must not stay under the bar of the car: the content ends where the visible screen does. */
  public static void keepAboveBar(@NonNull View content)
  {
    content.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
      final Rect visible = new Rect();
      v.getWindowVisibleDisplayFrame(visible);
      final View sheet = (View) v.getParent();
      final View parent = sheet == null ? null : (View) sheet.getParent();
      if (parent == null || parent.getHeight() == 0)
        return;
      final int[] at = new int[2];
      parent.getLocationOnScreen(at);
      // Of the place where the sheet comes to rest, not of where it is on its way there.
      final int hidden = Math.max(0, at[1] + parent.getHeight() - visible.bottom - sheet.getPaddingBottom());
      if (hidden != v.getPaddingBottom() && hidden < parent.getHeight() / 3)
      {
        v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), hidden);
        v.post(v::requestLayout);
      }
    });
  }
}

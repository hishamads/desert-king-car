package sa.desertking;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import app.organicmaps.R;
import app.organicmaps.sdk.location.TrackRecorder;
import app.organicmaps.util.ThemeUtils;
import app.organicmaps.util.bottomsheet.MenuBottomSheetItem;
import java.util.List;

/** The main menu as large tiles, all on one screen: found by their place and sign, without reading a list while driving. */
public final class MenuTiles extends RecyclerView.Adapter<MenuTiles.Holder>
{
  private static final int RED = 0xFFC62828;
  private static final int GREEN = 0xFF37653F;

  private final List<MenuBottomSheetItem> mItems;
  private final Runnable mClose;

  private MenuTiles(@NonNull List<MenuBottomSheetItem> items, @NonNull Runnable close)
  {
    mItems = items;
    mClose = close;
  }

  /** Help is asked for in a hurry: always in the last corner, and red. */
  public static void sosLast(@NonNull List<MenuBottomSheetItem> items)
  {
    for (int i = 0; i < items.size(); i++)
      if (items.get(i).iconRes == R.drawable.ic_dk_sos)
      {
        items.add(items.remove(i));
        return;
      }
  }

  public static void show(@NonNull RecyclerView list, @NonNull List<MenuBottomSheetItem> items, @NonNull Runnable close)
  {
    final Context c = list.getContext();
    final int columns = Sides.isWide(c) ? 4 : 3;
    final GridLayoutManager grid = new GridLayoutManager(c, columns);
    grid.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
      @Override
      public int getSpanSize(int i)
      {
        return i == items.size() - 1 ? columns - i % columns : 1; // The last fills its row.
      }
    });
    list.setLayoutManager(grid);
    list.setAdapter(new MenuTiles(items, close));
    final int pad = dp(c, 8);
    list.setPadding(pad, 0, pad, pad);
    list.setClipToPadding(false);
  }

  /** «المسار إلى» on the card of a place: what most places are opened for stands out from the other buttons. */
  public static void makeMain(@NonNull android.view.View button, @NonNull ImageView icon, @NonNull TextView text)
  {
    final Context c = button.getContext();
    final GradientDrawable bg = new GradientDrawable();
    bg.setColor(GREEN);
    bg.setCornerRadius(dp(c, 14));
    button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), bg, null));
    final ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) button.getLayoutParams();
    lp.topMargin = lp.bottomMargin = dp(c, 3);
    lp.height -= 2 * dp(c, 3);
    icon.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
    text.setTextColor(0xFFFFFFFF);
  }

  private static int dp(@NonNull Context c, float v)
  {
    return Math.round(v * c.getResources().getDisplayMetrics().density);
  }

  static final class Holder extends RecyclerView.ViewHolder
  {
    final ImageView icon;
    final TextView text;
    final TextView badge;

    Holder(@NonNull FrameLayout tile, ImageView icon, TextView text, TextView badge)
    {
      super(tile);
      this.icon = icon;
      this.text = text;
      this.badge = badge;
    }
  }

  @NonNull
  @Override
  public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type)
  {
    final Context c = parent.getContext();
    final FrameLayout tile = new FrameLayout(c);
    final DisplayMetrics m = c.getResources().getDisplayMetrics();
    final int height = Math.round(Math.max(88 * m.density, 48 * m.density + 42 * m.scaledDensity));
    final RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height);
    final int gap = dp(c, 4);
    lp.setMargins(gap, gap, gap, gap);
    tile.setLayoutParams(lp);

    final LinearLayout box = new LinearLayout(c);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setGravity(Gravity.CENTER);
    final ImageView icon = new ImageView(c);
    box.addView(icon, new LinearLayout.LayoutParams(dp(c, 32), dp(c, 32)));
    final TextView text = new TextView(c);
    text.setTextAppearance(c, R.style.MwmTextAppearance_Body1);
    text.setTextSize(15);
    text.setGravity(Gravity.CENTER);
    text.setMaxLines(2);
    text.setEllipsize(TextUtils.TruncateAt.END);
    text.setPadding(dp(c, 4), dp(c, 4), dp(c, 4), 0);
    box.addView(text);
    tile.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                  ViewGroup.LayoutParams.MATCH_PARENT));

    final TextView badge = new TextView(c);
    badge.setTextSize(13);
    badge.setTextColor(0xFFFFFFFF);
    badge.setGravity(Gravity.CENTER);
    badge.setMinWidth(dp(c, 22));
    badge.setPadding(dp(c, 5), 0, dp(c, 5), 0);
    final GradientDrawable red = new GradientDrawable();
    red.setColor(RED);
    red.setCornerRadius(dp(c, 11));
    badge.setBackground(red);
    final FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
    bp.setMargins(gap * 2, gap * 2, gap * 2, 0);
    tile.addView(badge, bp);
    return new Holder(tile, icon, text, badge);
  }

  @Override
  public void onBindViewHolder(@NonNull Holder h, int position)
  {
    final MenuBottomSheetItem item = mItems.get(position);
    final Context c = h.itemView.getContext();
    final boolean sos = item.iconRes == R.drawable.ic_dk_sos;
    final boolean recording =
        item.iconRes == R.drawable.ic_track_recording_off && TrackRecorder.nativeIsTrackRecordingEnabled();

    final GradientDrawable bg = new GradientDrawable();
    bg.setColor(sos ? RED : ThemeUtils.isNightTheme() ? 0x24FFFFFF : 0x12000000);
    bg.setCornerRadius(dp(c, 14));
    h.itemView.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), bg, null));

    final int normal = ThemeUtils.getColor(c, android.R.attr.textColorPrimary);
    h.text.setTextColor(sos ? 0xFFFFFFFF : normal);
    h.text.setText(recording ? R.string.stop_track_recording : item.titleRes);
    h.itemView.setContentDescription(h.text.getText());
    h.icon.setImageResource(recording ? R.drawable.ic_track_recording_on : item.iconRes);
    h.icon.setImageTintList(recording ? null : ColorStateList.valueOf(sos ? 0xFFFFFFFF : normal));

    h.badge.setVisibility(item.badgeCount > 0 ? android.view.View.VISIBLE : android.view.View.GONE);
    h.badge.setText(String.valueOf(item.badgeCount));
    h.itemView.setOnClickListener(v -> {
      mClose.run();
      item.onClickListener.onClick();
    });
  }

  @Override
  public int getItemCount()
  {
    return mItems.size();
  }
}

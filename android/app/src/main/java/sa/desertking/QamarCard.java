package sa.desertking;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * يفتح الخريطة داخل «البطاقة الكبيرة» في واجهة قمر قنبر (تطبيق شاشة السيارة).
 *
 * أندرويد ما يسمح لتطبيق يعرض تطبيق ثاني داخله، فالطريقة: قمر قنبر يرسل مكان البطاقة ومقاسها،
 * ونافذة الخريطة تصير بنفس المكان والمقاس فوقها. ثيم الخريطة شفاف، فخارج النافذة يبان قمر قنبر،
 * واللمس هناك يروح له (FLAG_NOT_TOUCH_MODAL).
 *
 * الأوامر من قمر قنبر:
 *  - فتح: نشاط {@link QamarEntry} مع qq_mode = card | full ومكان البطاقة qq_x/qq_y/qq_w/qq_h.
 *  - أثناء التشغيل: بث {@link #ACTION_CMD} مع qq_cmd = bounds | hide | close | card | full.
 * والحالة ترجع لقمر قنبر ببث {@link #ACTION_STATE} (qq_state = card | full | closed).
 */
public final class QamarCard
{
  public static final String QAMAR_PKG = "com.hishamads.gambar.probe";
  public static final String ACTION_CMD = "sa.desertking.car.QAMAR_CMD";
  public static final String ACTION_STATE = "com.hishamads.gambar.probe.DK_STATE";
  static final String EXTRA_MODE = "qq_mode";

  /** جلسة مفتوحة من قمر قنبر (تظهر أزرار التحكم). */
  private static boolean sSession;
  /** card أو full. */
  private static String sMode = "full";
  @Nullable private static Rect sRect;

  private QamarCard() {}

  // ---------- الحالة ----------

  /** يقرأ أمر الفتح من النية. يرجع true لو النية من قمر قنبر. */
  public static boolean readIntent(@NonNull Context c, @Nullable Intent i)
  {
    if (i == null)
      return false;
    final String mode = i.getStringExtra(EXTRA_MODE);
    if (mode != null)
    {
      sSession = true;
      sMode = "card".equals(mode) ? "card" : "full";
      readRect(i);
      prefs(c).edit().putString("qqLastMode", sMode).apply();
      return true;
    }
    // فتح عادي من الشاشة الرئيسية: الخريطة بكامل الشاشة كالمعتاد، بدون أزرار قمر قنبر.
    if (Intent.ACTION_MAIN.equals(i.getAction()))
    {
      sSession = false;
      sMode = "full";
    }
    return false;
  }

  private static void readRect(Intent i)
  {
    final int w = i.getIntExtra("qq_w", 0), h = i.getIntExtra("qq_h", 0);
    if (w > 50 && h > 50)
    {
      final int x = i.getIntExtra("qq_x", 0), y = i.getIntExtra("qq_y", 0);
      sRect = new Rect(x, y, x + w, y + h);
    }
  }

  static SharedPreferences prefs(Context c)
  {
    return FloatService.prefs(c);
  }

  // ---------- النافذة ----------

  private static int sOrigFlags = -1;

  /** يطبّق مكان ومقاس النافذة حسب الوضع. يُستدعى بعد onResume وعند كل تغيير. */
  public static void apply(@NonNull Activity a)
  {
    final Window w = a.getWindow();
    final WindowManager.LayoutParams lp = w.getAttributes();
    if (sOrigFlags == -1)
      sOrigFlags = lp.flags;
    final boolean card = sSession && "card".equals(sMode) && sRect != null;
    if (card)
    {
      lp.gravity = Gravity.TOP | Gravity.START;
      lp.x = sRect.left;
      lp.y = sRect.top;
      lp.width = sRect.width();
      lp.height = sRect.height();
      lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                  | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                  | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
      lp.flags &= ~WindowManager.LayoutParams.FLAG_DIM_BEHIND;
    }
    else
    {
      lp.gravity = Gravity.NO_GRAVITY;
      lp.x = 0;
      lp.y = 0;
      lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
      lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
      lp.flags &= ~(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
      if ((sOrigFlags & WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) == 0)
        lp.flags &= ~WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
    }
    w.setAttributes(lp);
    // خلفية سوداء بكامل الشاشة (الثيم شفاف عشان وضع البطاقة)
    w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(card ? Color.TRANSPARENT : Color.BLACK));
    showBar(a);
  }

  // ---------- أزرار التحكم ----------

  private static LinearLayout sBar;
  private static TextView sToggle;

  private static void showBar(Activity a)
  {
    if (!sSession)
    {
      if (sBar != null)
        sBar.setVisibility(View.GONE);
      return;
    }
    if (sBar == null || sBar.getContext() != a)
      sBar = buildBar(a);
    sBar.setVisibility(View.VISIBLE);
    final boolean card = "card".equals(sMode);
    sToggle.setText(card ? "⤢" : "⤡");
    sToggle.setContentDescription(card ? "كامل الشاشة" : "رجوع للبطاقة");
    // في كامل الشاشة بدون مكان بطاقة معروف ما فيه رجوع للبطاقة
    sToggle.setVisibility(card || sRect != null ? View.VISIBLE : View.GONE);
    sBar.bringToFront();
  }

  /** How much of the top of the map the buttons of قمر قنبر take, in pixels. */
  static int barHeight(@NonNull Context c)
  {
    return sBar != null && sBar.getContext() == c && sBar.getVisibility() == View.VISIBLE ? sBar.getHeight() : 0;
  }

  private static LinearLayout buildBar(Activity a)
  {
    final float d = a.getResources().getDisplayMetrics().density;
    final LinearLayout bar = new LinearLayout(a);
    bar.setOrientation(LinearLayout.HORIZONTAL);
    final GradientDrawable bg = new GradientDrawable();
    bg.setColor(0xCC141821);
    bg.setCornerRadius(22 * d);
    bg.setStroke((int) (1.5f * d), 0xFFF39A2E);
    bar.setBackground(bg);
    bar.setPadding((int) (6 * d), (int) (2 * d), (int) (6 * d), (int) (2 * d));
    sToggle = button(a, "⤢", v -> setMode(a, "card".equals(sMode) ? "full" : "card", true));
    bar.addView(sToggle);
    bar.addView(button(a, "✕", v -> close(a, true)));
    final FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                    Gravity.TOP | Gravity.CENTER_HORIZONTAL);
    p.topMargin = (int) (8 * d);
    a.addContentView(bar, p);
    Sides.keepBelowBar(bar, 8, false);
    return bar;
  }

  private static TextView button(Activity a, String label, View.OnClickListener l)
  {
    final float d = a.getResources().getDisplayMetrics().density;
    final TextView t = new TextView(a);
    t.setText(label);
    t.setTextColor(0xFFF39A2E);
    t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
    t.setGravity(Gravity.CENTER);
    t.setMinWidth((int) (52 * d));
    t.setMinHeight((int) (44 * d));
    t.setOnClickListener(l);
    return t;
  }

  // ---------- تغيير الوضع ----------

  static void setMode(Activity a, String mode, boolean tell)
  {
    sMode = mode;
    prefs(a).edit().putString("qqLastMode", mode).apply();
    apply(a);
    if (tell)
      tell(a, mode);
  }

  static void close(Activity a, boolean tell)
  {
    sSession = false;
    sMode = "full";
    if (tell)
      tell(a, "closed");
    apply(a);
    a.moveTaskToBack(true);
  }

  private static void tell(Context c, String state)
  {
    try
    {
      c.sendBroadcast(new Intent(ACTION_STATE).setPackage(QAMAR_PKG).putExtra("qq_state", state));
    }
    catch (Throwable ignored) {}
  }

  // ---------- أوامر قمر قنبر أثناء التشغيل ----------

  @Nullable private static BroadcastReceiver sReceiver;

  public static void register(@NonNull Activity a)
  {
    unregister(a);
    sReceiver = new BroadcastReceiver() {
      @Override
      public void onReceive(Context c, Intent i)
      {
        final String cmd = i.getStringExtra("qq_cmd");
        if (cmd == null)
          return;
        switch (cmd)
        {
          case "bounds":
            readRect(i);
            if (sSession)
              apply(a);
            break;
          case "card":
          case "full":
            readRect(i);
            sSession = true;
            setMode(a, cmd, false);
            break;
          case "hide":
            if (sSession)
              a.moveTaskToBack(true);
            break;
          case "close":
            if (sSession)
              close(a, false);
            break;
        }
      }
    };
    androidx.core.content.ContextCompat.registerReceiver(a, sReceiver, new IntentFilter(ACTION_CMD),
                                                         androidx.core.content.ContextCompat.RECEIVER_EXPORTED);
  }

  public static void unregister(@NonNull Activity a)
  {
    if (sReceiver == null)
      return;
    try
    {
      a.unregisterReceiver(sReceiver);
    }
    catch (Throwable ignored) {}
    sReceiver = null;
    sBar = null;
  }
}

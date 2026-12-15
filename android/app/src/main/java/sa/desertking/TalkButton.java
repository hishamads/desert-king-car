package sa.desertking;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.view.MotionEvent;
import android.view.View;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import app.organicmaps.R;
import app.organicmaps.util.ThemeUtils;
import com.google.android.material.floatingactionbutton.FloatingActionButton;

/**
 * The microphone of the radio, one of the buttons of the map while the radio is on. Grey: not
 * connected; green: connected; red: you are on air; orange: another one talks.
 */
public final class TalkButton implements Radio.Listener, View.OnAttachStateChangeListener
{
  static final int GREEN = 0xFF2E7D32;
  private static final int GREEN_NIGHT = 0xFF66BB6A;
  static final int RED = 0xFFD32F2F;
  static final int ORANGE = 0xFFEF6C00;

  private final FloatingActionButton mButton;
  private final Radio mRadio;
  private boolean mAllowed = true;

  public static void bind(@NonNull View v)
  {
    v.setTag(R.id.dk_button, new TalkButton((FloatingActionButton) v));
  }

  /** The map hides its buttons in full screen and shows them again. */
  public static void setAllowed(@NonNull View v, boolean allowed)
  {
    final TalkButton b = (TalkButton) v.getTag(R.id.dk_button);
    if (b == null)
      return;
    b.mAllowed = allowed;
    b.onRadioChanged();
  }

  private TalkButton(FloatingActionButton b)
  {
    mButton = b;
    mRadio = Radio.get(b.getContext());
    bindTouch(b, mRadio);
    b.addOnAttachStateChangeListener(this);
    onRadioChanged();
  }

  @Nullable
  static Activity activity(@NonNull Context c)
  {
    while (c instanceof ContextWrapper && !(c instanceof Activity))
      c = ((ContextWrapper) c).getBaseContext();
    return c instanceof Activity ? (Activity) c : null;
  }

  /** @return false after asking the user for the microphone. */
  static boolean askForMic(@NonNull View v)
  {
    if (Radio.get(v.getContext()).hasMicPermission())
      return true;
    final Activity a = activity(v.getContext());
    if (a != null)
      ActivityCompat.requestPermissions(a, new String[] {Manifest.permission.RECORD_AUDIO}, 5401);
    return false;
  }

  /** Hold to talk, or one tap to begin and one to end. */
  @SuppressLint("ClickableViewAccessibility")
  static void bindTouch(@NonNull View v, @NonNull Radio radio)
  {
    v.setOnTouchListener((view, e) -> {
      switch (e.getActionMasked())
      {
      case MotionEvent.ACTION_DOWN:
        view.getParent().requestDisallowInterceptTouchEvent(true);
        view.setPressed(true);
        if (radio.isTalking())
          radio.stopTalking();
        else if (askForMic(view))
        {
          final String why = radio.startTalking();
          if (why != null)
            Alerts.toast(view.getContext(), why);
        }
        return true;
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL:
        view.setPressed(false);
        if (!radio.isToggle())
          radio.stopTalking();
        return true;
      default: return true;
      }
    });
  }

  static int color(@NonNull Context c, @NonNull Radio r)
  {
    return r.isTalking() ? RED
        : !r.talker().isEmpty() ? ORANGE
        : r.isOnline() ? (ThemeUtils.isNightTheme() ? GREEN_NIGHT : GREEN)
                       : ThemeUtils.getColor(c, R.attr.iconTint);
  }

  @Override
  public void onRadioChanged()
  {
    mButton.setVisibility(mAllowed && mRadio.isOn() && mRadio.isButtonOnMap() ? View.VISIBLE : View.GONE);
    mButton.setImageTintList(ColorStateList.valueOf(color(mButton.getContext(), mRadio)));
  }

  @Override
  public void onViewAttachedToWindow(@NonNull View v)
  {
    mRadio.addListener(this);
    onRadioChanged();
  }

  @Override
  public void onViewDetachedFromWindow(@NonNull View v)
  {
    mRadio.removeListener(this);
    if (!mRadio.isToggle())
      mRadio.stopTalking();
  }
}

package sa.desertking;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.Gravity;
import android.view.ViewGroup;
import androidx.activity.ComponentActivity;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.Toolbar;
import app.organicmaps.R;
import com.google.android.material.button.MaterialButton;

/** «رجوع» in words at the end of the toolbar, large enough for a finger in a car. */
public final class BackButton
{
  private BackButton() {}

  public static void add(@NonNull ComponentActivity a, @Nullable Toolbar toolbar)
  {
    if (toolbar == null)
      return;
    final MaterialButton b = new MaterialButton(a);
    b.setText(R.string.back);
    b.setTextSize(17);
    b.setTextColor(Color.WHITE);
    b.setBackgroundTintList(ColorStateList.valueOf(0x33FFFFFF));
    b.setOnClickListener(v -> a.onBackPressed());
    final Toolbar.LayoutParams lp = new Toolbar.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                             ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END);
    final int m = Math.round(12 * a.getResources().getDisplayMetrics().density);
    lp.setMarginStart(m);
    lp.setMarginEnd(m);
    toolbar.addView(b, lp);
  }
}

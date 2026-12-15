package sa.desertking;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.location.Location;
import android.net.Uri;
import android.os.BatteryManager;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import app.organicmaps.R;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * «استغاثة»: one message with where you are. Nothing goes out before the user chooses how: on the
 * radio's frequency, as a text message (works without internet), or with another app.
 */
public final class Sos
{
  private Sos() {}

  private static int battery(Context c)
  {
    final BatteryManager b = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
    final int v = b == null ? -1 : b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
    return v > 0 && v <= 100 ? v : -1;
  }

  private static String text(Context c)
  {
    final SimpleDateFormat time = new SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US);
    final StringBuilder s = new StringBuilder("🆘 استغاثة من ملك الصحراء");
    s.append("\nوقت الرسالة: ").append(time.format(new Date()));
    final Location l = Radio.get(c).position();
    if (l == null)
      s.append("\nموقعي غير معروف الآن، لا توجد إشارة GPS");
    else
    {
      final boolean old = System.currentTimeMillis() - l.getTime() > 120_000;
      s.append(old ? "\nآخر موقع معروف (" + time.format(new Date(l.getTime())) + "): " : "\nموقعي الآن: ")
          .append(String.format(Locale.US, "%.6f, %.6f", l.getLatitude(), l.getLongitude()))
          .append(String.format(Locale.US, "\nhttps://maps.google.com/?q=%.6f,%.6f", l.getLatitude(), l.getLongitude()));
    }
    return s.toString();
  }

  public static void open(@NonNull Activity a)
  {
    final Radio radio = Radio.get(a);
    final SharedPreferences prefs = FloatService.prefs(a);
    final String message = text(a);
    final float dp = a.getResources().getDisplayMetrics().density;
    final LinearLayout box = new LinearLayout(a);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setPadding(Math.round(24 * dp), Math.round(8 * dp), Math.round(24 * dp), 0);
    final TextView t = new TextView(a);
    t.setTextAppearance(a, R.style.MwmTextAppearance_Body2);
    t.setText(message);
    t.setTextIsSelectable(true);
    box.addView(t);
    final ScrollView scroll = new ScrollView(a);
    scroll.addView(box);
    final AlertDialog dialog = new MaterialAlertDialogBuilder(a)
                                   .setTitle(R.string.dk_sos)
                                   .setView(scroll)
                                   .setNegativeButton(R.string.close, null)
                                   .create();

    if (prefs.getBoolean("sos_active", false))
      add(a, box, "إلغاء الاستغاثة على التردد", () -> radio.cancelSos(ok -> {
        if (ok)
          prefs.edit().remove("sos_active").apply();
        Alerts.toast(a, ok ? "أُلغيت الاستغاثة، ووصل الإلغاء لمن على التردد" : "تعذّر إرسال الإلغاء. تحقق من الإنترنت");
        dialog.dismiss();
      }));
    add(a, box, radio.isOn() ? "بث على التردد " + radio.frequency() : "بث على التردد (شغّل اللاسلكي أولًا)", () -> {
      if (!radio.isOn())
      {
        a.startActivity(new Intent(a, RadioActivity.class));
        dialog.dismiss();
        return;
      }
      radio.sendSos(battery(a), ok -> {
        if (ok)
          prefs.edit().putBoolean("sos_active", true).apply();
        Alerts.toast(a, ok ? "بُثّت الاستغاثة على التردد " + radio.frequency()
                           : "تعذّر البث. تحقق من الإنترنت، أو استخدم الرسالة النصية");
      });
      dialog.dismiss();
    });
    add(a, box, "رسالة نصية", () -> {
      open(a, new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).putExtra("sms_body", message));
      dialog.dismiss();
    });
    add(a, box, "مشاركة ببرنامج آخر", () -> {
      open(a, Intent.createChooser(
                  new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, message), null));
      dialog.dismiss();
    });
    add(a, box, "نسخ", () -> {
      final ClipboardManager cb = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
      if (cb != null)
        cb.setPrimaryClip(ClipData.newPlainText("SOS", message));
      Alerts.toast(a, "نُسخت الرسالة");
    });
    dialog.show();
  }

  private static void open(Activity a, Intent i)
  {
    try
    {
      a.startActivity(i);
    }
    catch (ActivityNotFoundException e)
    {
      Alerts.toast(a, "لا يوجد برنامج لهذا في هذه الشاشة");
    }
  }

  private static void add(Activity a, LinearLayout box, String title, Runnable act)
  {
    final MaterialButton b = new MaterialButton(a);
    b.setText(title);
    b.setTextColor(0xFFFFFFFF); // The theme of the night writes dark on green.
    b.setOnClickListener(v -> act.run());
    box.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                ViewGroup.LayoutParams.WRAP_CONTENT));
  }
}

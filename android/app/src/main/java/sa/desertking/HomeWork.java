package sa.desertking;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import androidx.annotation.NonNull;
import app.organicmaps.R;
import app.organicmaps.sdk.bookmarks.data.MapObject;
import app.organicmaps.util.bottomsheet.MenuBottomSheetItem;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.List;

/** «المنزل» and «العمل»: one tap in the main menu begins the way there. Set from the card of any place. */
public final class HomeWork
{
  private static final String[] KEYS = {"home", "work"};
  private static final String[] NAMES = {"المنزل", "العمل"};

  private HomeWork() {}

  private static boolean has(Context c, int i)
  {
    return FloatService.prefs(c).contains(KEYS[i] + "_lat");
  }

  private static void save(Context c, int i, double lat, double lon)
  {
    // Text keeps all the digits, which a float would not.
    FloatService.prefs(c)
        .edit()
        .putString(KEYS[i] + "_lat", String.valueOf(lat))
        .putString(KEYS[i] + "_lon", String.valueOf(lon))
        .apply();
    Alerts.toast(c, "حُفظ «" + NAMES[i] + "». تجده في أول القائمة الرئيسية");
  }

  static void addMenuItems(@NonNull Activity a, @NonNull List<MenuBottomSheetItem> l)
  {
    l.add(new MenuBottomSheetItem(R.string.dk_home, R.drawable.ic_dk_home, () -> go(a, 0)));
    l.add(new MenuBottomSheetItem(R.string.dk_work, R.drawable.ic_dk_work, () -> go(a, 1)));
  }

  private static void go(Activity a, int i)
  {
    if (has(a, i))
    {
      final SharedPreferences p = FloatService.prefs(a);
      DesertKing.open(a, Double.parseDouble(p.getString(KEYS[i] + "_lat", "0")),
                      Double.parseDouble(p.getString(KEYS[i] + "_lon", "0")), NAMES[i], true);
      return;
    }
    new MaterialAlertDialogBuilder(a)
        .setTitle("لم يُحدَّد «" + NAMES[i] + "» بعد")
        .setMessage("اضغط مكانه على الخريطة أو ابحث عنه، ثم اضغط «المنزل / العمل» في بطاقته.\n\n"
                    + "وإذا كنت فيه الآن، احفظ موقعك الحالي.")
        .setPositiveButton("احفظ موقعي الحالي",
                           (d, w) -> {
                             final Location me = Radio.get(a).position();
                             if (me == null)
                               Alerts.toast(a, "أنتظر إشارة GPS لتحديد موقعك");
                             else
                               save(a, i, me.getLatitude(), me.getLongitude());
                           })
        .setNegativeButton(R.string.cancel, null)
        .show();
  }

  /** From the card of a place. */
  public static void choose(@NonNull Activity a, @NonNull MapObject o)
  {
    final double lat = o.getLat();
    final double lon = o.getLon();
    new MaterialAlertDialogBuilder(a)
        .setTitle("احفظ هذا المكان باسم")
        .setItems(new String[] {"المنزل" + (has(a, 0) ? "  (بدل المحفوظ)" : ""),
                                "العمل" + (has(a, 1) ? "  (بدل المحفوظ)" : "")},
                  (d, i) -> save(a, i, lat, lon))
        .setNegativeButton(R.string.cancel, null)
        .show();
  }
}

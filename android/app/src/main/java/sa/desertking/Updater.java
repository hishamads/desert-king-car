package sa.desertking;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;
import app.organicmaps.BuildConfig;
import app.organicmaps.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONArray;
import org.json.JSONObject;

/** «تحديث»: looks at the latest release on GitHub, downloads its APK and hands it to Android to install. */
final class Updater
{
  private static final String LATEST = "https://api.github.com/repos/hishamads/desert-king-car/releases/latest";
  private static boolean sBusy;

  private Updater() {}

  static void check(@NonNull Activity a)
  {
    if (sBusy)
      return;
    sBusy = true;
    Toast.makeText(a, "أبحث عن تحديث…", Toast.LENGTH_SHORT).show();
    new Thread(() -> {
      try
      {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = open(LATEST).getInputStream())
        {
          copy(in, out, null);
        }
        final JSONObject j = new JSONObject(out.toString("UTF-8"));
        final int latest = Integer.parseInt(j.getString("tag_name").replaceAll("\\D", ""));
        final int mine = Integer.parseInt(a.getString(R.string.dk_build));
        final JSONArray assets = j.getJSONArray("assets");
        String url = null;
        long size = 0;
        for (int i = 0; i < assets.length(); i++)
          if (assets.getJSONObject(i).getString("name").endsWith(".apk"))
          {
            url = assets.getJSONObject(i).getString("browser_download_url");
            size = assets.getJSONObject(i).getLong("size");
          }
        final String apk = url;
        final long bytes = size;
        ui(a, () -> {
          sBusy = false;
          if (latest <= mine || apk == null)
            message(a, "لديك آخر نسخة (بناء " + mine + ").");
          else
            new MaterialAlertDialogBuilder(a)
                .setTitle("تحديث جديد: بناء " + latest)
                .setMessage("نسختك الحالية: بناء " + mine + "\nالحجم: " + bytes / 1_000_000
                            + " ميجا\n\nنقاطك ومساراتك وخرائطك تبقى كما هي.")
                .setPositiveButton("تنزيل", (d, w) -> download(a, apk, bytes))
                .setNegativeButton("لاحقًا", null)
                .show();
        });
      }
      catch (Exception e)
      {
        ui(a, () -> {
          sBusy = false;
          message(a, "تعذّر البحث عن تحديث. تأكد من الإنترنت وحاول مرة ثانية.");
        });
      }
    }).start();
  }

  private static void download(@NonNull Activity a, @NonNull String url, long size)
  {
    final boolean[] cancelled = {false};
    final AlertDialog d = new MaterialAlertDialogBuilder(a)
                              .setTitle("تنزيل التحديث")
                              .setMessage("0%")
                              .setCancelable(false)
                              .setNegativeButton("إلغاء", (x, w) -> cancelled[0] = true)
                              .show();
    new Thread(() -> {
      final File f = new File(a.getCacheDir(), "dk-update.apk");
      try
      {
        try (InputStream in = open(url).getInputStream(); OutputStream out = new FileOutputStream(f))
        {
          final int[] shown = {-1};
          copy(in, out, done -> {
            final int p = size > 0 ? (int) (done * 100 / size) : 0;
            if (p != shown[0])
            {
              shown[0] = p;
              ui(a, () -> d.setMessage(p + "%"));
            }
            return !cancelled[0];
          });
        }
        if (cancelled[0])
          return;
        if (size > 0 && f.length() != size)
          throw new IOException("incomplete");
        ui(a, () -> {
          d.dismiss();
          install(a, f);
        });
      }
      catch (Exception e)
      {
        ui(a, () -> {
          d.dismiss();
          message(a, "انقطع التنزيل. حاول مرة ثانية.");
        });
      }
    }).start();
  }

  private static void install(@NonNull Activity a, @NonNull File f)
  {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !a.getPackageManager().canRequestPackageInstalls())
    {
      new MaterialAlertDialogBuilder(a)
          .setTitle("اسمح بالتثبيت")
          .setMessage("فعّل «السماح من هذا المصدر» لتطبيق ملك الصحراء، ثم ارجع واضغط «تثبيت».")
          .setPositiveButton("تثبيت", (d, w) -> launch(a, f))
          .setNegativeButton("إلغاء", null)
          .show();
      try
      {
        a.startActivity(
            new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
      }
      catch (Exception ignored)
      {
        // Some car screens hide this page; Android then asks at the install step itself.
      }
      return;
    }
    launch(a, f);
  }

  private static void launch(@NonNull Activity a, @NonNull File f)
  {
    final Uri uri = FileProvider.getUriForFile(a, BuildConfig.FILE_PROVIDER_AUTHORITY, f);
    final Intent i = new Intent(Intent.ACTION_VIEW);
    i.setDataAndType(uri, "application/vnd.android.package-archive");
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
    try
    {
      a.startActivity(i);
    }
    catch (Exception e)
    {
      message(a, "شاشة السيارة لم تفتح برنامج التثبيت.");
    }
  }

  static HttpURLConnection open(@NonNull String url) throws IOException
  {
    final HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
    c.setConnectTimeout(15_000);
    c.setReadTimeout(30_000);
    c.setRequestProperty("User-Agent", "DesertKingCar");
    if (c.getResponseCode() != 200)
      throw new IOException("HTTP " + c.getResponseCode());
    return c;
  }

  interface Progress
  {
    boolean on(long done);
  }

  private static void copy(InputStream in, OutputStream out, Progress p) throws IOException
  {
    final byte[] b = new byte[65536];
    long done = 0;
    for (int n; (n = in.read(b)) > 0;)
    {
      out.write(b, 0, n);
      done += n;
      if (p != null && !p.on(done))
        return;
    }
  }

  private static void ui(Activity a, Runnable r)
  {
    a.runOnUiThread(() -> {
      if (!a.isFinishing() && !a.isDestroyed())
        r.run();
      else
        sBusy = false;
    });
  }

  private static void message(Activity a, String s)
  {
    new MaterialAlertDialogBuilder(a).setMessage(s).setPositiveButton("حسنًا", null).show();
  }
}

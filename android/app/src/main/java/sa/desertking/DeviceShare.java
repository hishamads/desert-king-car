package sa.desertking;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.NonNull;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Random;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * «مشاركة المواقع بين أجهزتك»: a place chosen on the phone appears in the car and the other way
 * round, through a channel whose name only the user's devices know. As in the iPhone app.
 */
public final class DeviceShare
{
  private static final String HOST = "https://ntfy.sh/";
  private static final Handler UI = new Handler(Looper.getMainLooper());
  private static Runnable sTick;
  private static volatile boolean sBusy;

  private DeviceShare() {}

  @NonNull
  public static String channel(@NonNull Context c)
  {
    return FloatService.prefs(c).getString("share_channel", "");
  }

  public static void setChannel(@NonNull Context c, @NonNull String name)
  {
    FloatService.prefs(c).edit().putString("share_channel", name.trim()).remove("share_since").apply();
    setVisible(c, true);
  }

  @NonNull
  public static String newName()
  {
    final Random r = new java.security.SecureRandom();
    final StringBuilder b = new StringBuilder("dk-");
    for (int i = 0; i < 12; i++)
      b.append("abcdefghijkmnpqrstuvwxyz23456789".charAt(r.nextInt(32)));
    return b.toString();
  }

  /** Asks for new places each minute while the app is on screen. */
  static void setVisible(@NonNull Context context, boolean visible)
  {
    final Context c = context.getApplicationContext();
    if (sTick != null)
      UI.removeCallbacks(sTick);
    sTick = null;
    if (!visible || channel(c).isEmpty())
      return;
    sTick = new Runnable() {
      @Override
      public void run()
      {
        poll(c);
        UI.postDelayed(this, 60_000);
      }
    };
    UI.postDelayed(sTick, 3000);
  }

  public static void send(@NonNull Context context, double lat, double lon, @NonNull String name)
  {
    final Context c = context.getApplicationContext();
    final JSONObject o = new JSONObject();
    try
    {
      o.put("k", "dk1")
          .put("name", name)
          .put("lat", Math.round(lat * 1e6) / 1e6)
          .put("lon", Math.round(lon * 1e6) / 1e6)
          .put("url", String.format(Locale.US, "https://www.google.com/maps/search/?api=1&query=%.6f,%.6f", lat, lon))
          .put("from", "السيارة")
          .put("dev", Radio.get(c).deviceId());
    }
    catch (JSONException e)
    {
      throw new IllegalArgumentException(e);
    }
    new Thread(() -> {
      try
      {
        request(HOST + encode(channel(c)), o.toString());
        Alerts.toast(c, "أُرسل «" + name + "» إلى أجهزتك");
      }
      catch (IOException e)
      {
        Alerts.toast(c, "تعذّر الإرسال. تحقق من الإنترنت");
      }
    }).start();
  }

  private static void poll(Context c)
  {
    if (sBusy)
      return;
    sBusy = true;
    new Thread(() -> {
      try
      {
        final String since = FloatService.prefs(c).getString("share_since", "12h");
        final String mine = Radio.get(c).deviceId();
        for (String line : request(HOST + encode(channel(c)) + "/json?poll=1&since=" + encode(since), null).split("\n"))
        {
          if (line.isEmpty())
            continue;
          final JSONObject e = new JSONObject(line);
          if (!"message".equals(e.optString("event")))
            continue;
          FloatService.prefs(c).edit().putString("share_since", e.getString("id")).apply();
          read(c, e.optString("message"), mine);
        }
      }
      catch (IOException | JSONException ignored)
      {
        // Again in a minute.
      }
      sBusy = false;
    }).start();
  }

  private static void read(Context c, String message, String mine)
  {
    final JSONObject m;
    try
    {
      m = new JSONObject(message);
    }
    catch (JSONException e)
    {
      return;
    }
    if (!"dk1".equals(m.optString("k")) || mine.equals(m.optString("dev")))
      return;
    double lat = m.optDouble("lat");
    double lon = m.optDouble("lon");
    String name = m.optString("name", "موقع");
    if (Double.isNaN(lat) || Double.isNaN(lon))
    {
      final GoogleLinks.Result r = DesertKing.read(m.optString("url"));
      if (r == null)
        return;
      lat = r.dest.lat;
      lon = r.dest.lon;
      if (!r.dest.name.isEmpty())
        name = r.dest.name;
    }
    Alerts.place(c, m.optString("from", "جهازك"), name, lat, lon);
  }

  private static String encode(String s) throws IOException
  {
    return URLEncoder.encode(s, "UTF-8");
  }

  private static String request(String url, String body) throws IOException
  {
    final HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
    try
    {
      h.setConnectTimeout(12_000);
      h.setReadTimeout(15_000);
      if (body != null)
      {
        h.setRequestMethod("POST");
        h.setDoOutput(true);
        try (OutputStream o = h.getOutputStream())
        {
          o.write(body.getBytes(StandardCharsets.UTF_8));
        }
      }
      if (h.getResponseCode() != 200)
        throw new IOException("HTTP " + h.getResponseCode());
      final ByteArrayOutputStream out = new ByteArrayOutputStream();
      try (InputStream in = h.getInputStream())
      {
        final byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) > 0;)
          out.write(b, 0, n);
      }
      return out.toString("UTF-8");
    }
    finally
    {
      h.disconnect();
    }
  }
}

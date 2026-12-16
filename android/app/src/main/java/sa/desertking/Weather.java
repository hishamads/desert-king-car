package sa.desertking;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import app.organicmaps.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** «الطقس» of a place: now, the next twelve hours and seven days. From Open-Meteo. */
public final class Weather
{
  public interface Result
  {
    /** @param line null without internet. */
    void on(@Nullable String line);
  }

  private interface Loaded
  {
    void on(@Nullable JSONObject d);
  }

  private static final String URL =
      "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f"
      + "&current=temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,wind_direction_10m,"
      + "wind_gusts_10m,weather_code,precipitation"
      + "&hourly=temperature_2m,precipitation_probability,weather_code"
      + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,precipitation_probability_max,"
      + "wind_speed_10m_max&forecast_days=7&timezone=auto&wind_speed_unit=kmh";
  private static final long FRESH = 15 * 60_000;
  private static final String[] WINDS = {"شمالية", "شمالية شرقية", "شرقية", "جنوبية شرقية",
                                         "جنوبية", "جنوبية غربية", "غربية", "شمالية غربية"};
  private static final String[] DAYS = {"الأحد", "الاثنين", "الثلاثاء", "الأربعاء", "الخميس", "الجمعة", "السبت"};

  private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
  private static final Handler UI = new Handler(Looper.getMainLooper());
  // Used by the worker only.
  private static final Map<String, JSONObject> CACHE = new HashMap<>();
  private static final Map<String, Long> LOADED = new HashMap<>();

  private Weather() {}

  private static void load(double lat, double lon, Loaded done)
  {
    final String key = String.format(Locale.US, "%.2f,%.2f", lat, lon);
    WORKER.execute(() -> {
      JSONObject d = CACHE.get(key);
      final Long at = LOADED.get(key);
      if (d == null || at == null || System.currentTimeMillis() - at > FRESH)
      {
        d = fetch(lat, lon);
        if (d != null)
        {
          if (CACHE.size() > 60)
          {
            CACHE.clear();
            LOADED.clear();
          }
          CACHE.put(key, d);
          LOADED.put(key, System.currentTimeMillis());
        }
      }
      final JSONObject found = d;
      UI.post(() -> done.on(found));
    });
  }

  /** The internet in the car comes from a phone, and a request may be lost on the way: asked three times. */
  private static JSONObject fetch(double lat, double lon)
  {
    for (int i = 0; i < 3; i++)
    {
      if (i > 0)
        android.os.SystemClock.sleep(2000);
      final ByteArrayOutputStream out = new ByteArrayOutputStream();
      try (InputStream in = Updater.open(String.format(Locale.US, URL, lat, lon)).getInputStream())
      {
        final byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0;)
          out.write(b, 0, n);
        return new JSONObject(out.toString("UTF-8"));
      }
      catch (IOException | JSONException | RuntimeException e)
      {
        android.util.Log.w("dk-weather", "attempt " + i, e);
      }
    }
    return null;
  }

  /** The sign and the words for a code of the World Meteorological Organization. */
  static String[] code(int c)
  {
    if (c == 0)
      return new String[] {"☀️", "صحو"};
    if (c == 1)
      return new String[] {"🌤️", "صحو غالبًا"};
    if (c == 2)
      return new String[] {"⛅", "غائم جزئيًا"};
    if (c == 3)
      return new String[] {"☁️", "غائم"};
    if (c < 50)
      return new String[] {"🌫️", "ضباب"};
    if (c < 60)
      return new String[] {"🌦️", "رذاذ"};
    if (c == 61 || c == 80)
      return new String[] {"🌦️", "مطر خفيف"};
    if (c == 65 || c == 82)
      return new String[] {"🌧️", "مطر غزير"};
    if (c < 70 || c == 81)
      return new String[] {"🌧️", "مطر"};
    if (c < 80 || c < 90)
      return new String[] {"🌨️", "ثلج"};
    return new String[] {"⛈️", "عاصفة رعدية"};
  }

  private static String wind(JSONObject now)
  {
    final double v = now.optDouble("wind_speed_10m", 0);
    if (v < 2)
      return "الرياح هادئة";
    final int dir = (int) Math.round(now.optDouble("wind_direction_10m", 0) / 45) % 8;
    final double gusts = now.optDouble("wind_gusts_10m", 0);
    return "رياح " + WINDS[dir] + " " + Math.round(v) + " كم/س"
        + (gusts > v + 15 ? "، هبّات " + Math.round(gusts) : "");
  }

  /** One line for the card of a place. */
  public static void line(double lat, double lon, @NonNull Result result)
  {
    load(lat, lon, d -> {
      final JSONObject now = d == null ? null : d.optJSONObject("current");
      if (now == null)
      {
        result.on(null);
        return;
      }
      final String[] w = code(now.optInt("weather_code"));
      result.on(w[0] + " " + Math.round(now.optDouble("temperature_2m", 0)) + "° " + w[1] + "  ·  " + wind(now) + "  ‹");
    });
  }

  public static void show(@NonNull Activity a, double lat, double lon, @NonNull String place)
  {
    Alerts.toast(a, "أحمّل الطقس…");
    load(lat, lon, d -> {
      if (a.isFinishing() || a.isDestroyed())
        return;
      if (d == null)
      {
        Alerts.toast(a, "تعذّر تحميل الطقس. تحقق من الإنترنت");
        return;
      }
      try
      {
        new MaterialAlertDialogBuilder(a)
            .setTitle("الطقس: " + place)
            .setView(view(a, d))
            .setPositiveButton(R.string.close, null)
            .show();
      }
      catch (JSONException e)
      {
        Alerts.toast(a, "تعذّر فهم بيانات الطقس");
      }
    });
  }

  private static TextView text(Context c, String s, int style)
  {
    final TextView t = new TextView(c);
    t.setTextAppearance(c, style);
    t.setText(s);
    return t;
  }

  private static View view(Context c, JSONObject d) throws JSONException
  {
    final float dp = c.getResources().getDisplayMetrics().density;
    final int pad = Math.round(8 * dp);
    final LinearLayout all = new LinearLayout(c);
    all.setOrientation(LinearLayout.VERTICAL);
    all.setPadding(3 * pad, pad, 3 * pad, 0);

    final JSONObject now = d.getJSONObject("current");
    final String[] w = code(now.optInt("weather_code"));
    final TextView big = text(c, w[0] + "  " + Math.round(now.getDouble("temperature_2m")) + "°  " + w[1],
                              R.style.MwmTextAppearance_Headline6);
    big.setTextSize(26);
    all.addView(big);
    final double rain = now.optDouble("precipitation", 0);
    all.addView(text(c,
                     "الإحساس " + Math.round(now.optDouble("apparent_temperature", 0)) + "°  ·  " + wind(now)
                         + "  ·  الرطوبة " + now.optInt("relative_humidity_2m") + "%"
                         + (rain > 0 ? "  ·  مطر الآن " + rain + " مم" : ""),
                     R.style.MwmTextAppearance_Body2));

    final JSONObject hourly = d.getJSONObject("hourly");
    final JSONArray times = hourly.getJSONArray("time");
    final String hour = now.getString("time").substring(0, 13);
    int from = 0;
    while (from < times.length() - 1 && times.getString(from).compareTo(hour) < 0)
      from++;
    final LinearLayout hours = new LinearLayout(c);
    for (int i = from; i < Math.min(times.length(), from + 12); i++)
    {
      final int chance = hourly.getJSONArray("precipitation_probability").optInt(i);
      final TextView t = text(c,
                              times.getString(i).substring(11, 16) + "\n"
                                  + code(hourly.getJSONArray("weather_code").optInt(i))[0] + "\n"
                                  + Math.round(hourly.getJSONArray("temperature_2m").optDouble(i, 0)) + "°\n"
                                  + (chance >= 10 ? "💧" + chance + "%" : " "),
                              R.style.MwmTextAppearance_Body3);
      t.setGravity(Gravity.CENTER);
      t.setPadding(pad, pad, pad, pad);
      hours.addView(t);
    }
    final HorizontalScrollView scroll = new HorizontalScrollView(c);
    scroll.addView(hours);
    all.addView(scroll);

    final JSONObject daily = d.getJSONObject("daily");
    final JSONArray days = daily.getJSONArray("time");
    for (int i = 0; i < days.length(); i++)
    {
      final int chance = daily.getJSONArray("precipitation_probability_max").optInt(i);
      final double mm = daily.getJSONArray("precipitation_sum").optDouble(i, 0);
      final LinearLayout row = new LinearLayout(c);
      row.setPadding(0, pad / 2, 0, pad / 2);
      final String[] cells = {
          i == 0 ? "اليوم" : day(days.getString(i)),
          code(daily.getJSONArray("weather_code").optInt(i))[0] + " "
              + Math.round(daily.getJSONArray("temperature_2m_max").optDouble(i, 0)) + "° / "
              + Math.round(daily.getJSONArray("temperature_2m_min").optDouble(i, 0)) + "°",
          "رياح " + Math.round(daily.getJSONArray("wind_speed_10m_max").optDouble(i, 0)) + " كم/س",
          chance >= 10 || mm >= 0.1 ? "💧" + chance + "%" + (mm >= 0.1 ? String.format(Locale.US, " %.1f مم", mm) : "")
                                    : "",
      };
      for (String s : cells)
        row.addView(text(c, s, R.style.MwmTextAppearance_Body2),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
      all.addView(row);
    }
    all.addView(text(c, "Open-Meteo", R.style.MwmTextAppearance_Body4));
    final ScrollView v = new ScrollView(c);
    v.addView(all);
    return v;
  }

  private static String day(String date)
  {
    try
    {
      final Calendar c = Calendar.getInstance();
      final java.util.Date parsed = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date);
      if (parsed == null)
        return date;
      c.setTime(parsed);
      return DAYS[c.get(Calendar.DAY_OF_WEEK) - 1];
    }
    catch (ParseException e)
    {
      return date;
    }
  }
}

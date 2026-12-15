package sa.desertking;

import android.app.Activity;
import android.app.Application;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.location.Location;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;
import app.organicmaps.MwmActivity;
import app.organicmaps.MwmApplication;
import app.organicmaps.R;
import app.organicmaps.sdk.Framework;
import app.organicmaps.sdk.Map;
import app.organicmaps.sdk.OrganicMaps;
import app.organicmaps.sdk.Router;
import app.organicmaps.sdk.api.RequestType;
import app.organicmaps.sdk.bookmarks.data.Bookmark;
import app.organicmaps.sdk.bookmarks.data.BookmarkManager;
import app.organicmaps.sdk.bookmarks.data.FeatureId;
import app.organicmaps.sdk.bookmarks.data.MapObject;
import app.organicmaps.sdk.location.LocationHelper;
import app.organicmaps.sdk.location.LocationListener;
import app.organicmaps.sdk.location.LocationState;
import app.organicmaps.sdk.location.TrackRecorder;
import app.organicmaps.sdk.maplayer.Mode;
import app.organicmaps.sdk.routing.RoutingController;
import app.organicmaps.sdk.settings.MapLanguageCode;
import app.organicmaps.sdk.sound.TtsPlayer;
import app.organicmaps.sdk.util.Config;
import app.organicmaps.sdk.util.LocationUtils;
import app.organicmaps.search.SearchActivity;
import app.organicmaps.util.ThemeSwitcher;
import app.organicmaps.util.bottomsheet.MenuBottomSheetItem;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Everything «ملك الصحراء» adds to the CoMaps map screen: the 👑 button and its menu, Google links,
 * the way back along a recorded walk, points with a category, the web app's pane, the floating
 * button and updates. MwmActivity only creates it and passes a few events on.
 */
public final class DesertKing implements WebPanel.Host
{
  public static final String MENU_ID = "DESERT_KING_MENU";

  private static final String[][] CATEGORIES = {
      {"🚙", "السيارة"}, {"⛺", "مخيم"},      {"💧", "بئر / ماء"}, {"🌳", "شجرة"},   {"🪨", "صخرة"},    {"⛰️", "جبل"},
      {"🏞️", "وادي"},     {"🕳️", "كهف / دحل"}, {"🏜️", "غراز / رمل"}, {"🌄", "مطل"},    {"🚧", "بوابة / مدخل"}, {"🚩", "نقطة التقاء"},
      {"⚠️", "خطر"},      {"📍", "أخرى"},
  };

  private final MwmActivity mActivity;
  @Nullable
  private static DesertKing sCurrent;

  private final TextView mCredit;
  private final PathGuide mGuide;
  private final WebPanel mWeb;
  @Nullable
  private LocationListener mWaiting;

  /** Arabic from the first start, whatever the language of the car screen. Changeable in the settings. */
  public static void firstStart(@NonNull AppCompatActivity activity)
  {
    final SharedPreferences p = FloatService.prefs(activity);
    final boolean first = !p.getBoolean("arabic", false);
    final LocaleListCompat chosen =
        first ? LocaleListCompat.forLanguageTags("ar") : AppCompatDelegate.getApplicationLocales();
    // The map engine takes its own few words («my position», «map point») once, at the start.
    if (!chosen.isEmpty())
      OrganicMaps.sAppLocale = chosen.get(0);
    if (!sWatching)
    {
      sWatching = true;
      activity.getApplication().registerActivityLifecycleCallbacks(new AppVisibility());
    }
    if (!first)
      return;
    p.edit().putBoolean("arabic", true).apply();
    AppCompatDelegate.setApplicationLocales(chosen);
  }

  private static boolean sWatching;

  /** The floating button shows only while no screen of this app does: neither the map nor the settings. */
  private static final class AppVisibility implements Application.ActivityLifecycleCallbacks
  {
    private int mStarted;

    @Override
    public void onActivityStarted(@NonNull Activity a)
    {
      if (++mStarted == 1)
        FloatService.setAppVisible(true);
    }

    @Override
    public void onActivityStopped(@NonNull Activity a)
    {
      if (--mStarted == 0)
        FloatService.setAppVisible(false);
    }

    @Override
    public void onActivityCreated(@NonNull Activity a, @Nullable Bundle state)
    {}

    @Override
    public void onActivityResumed(@NonNull Activity a)
    {}

    @Override
    public void onActivityPaused(@NonNull Activity a)
    {}

    @Override
    public void onActivitySaveInstanceState(@NonNull Activity a, @NonNull Bundle state)
    {}

    @Override
    public void onActivityDestroyed(@NonNull Activity a)
    {}
  }

  public DesertKing(@NonNull MwmActivity activity)
  {
    mActivity = activity;
    final FrameLayout root = activity.findViewById(android.R.id.content);
    // The owners of the satellite pictures ask to be named wherever they are shown.
    mCredit = new TextView(activity);
    mCredit.setText(R.string.dk_satellite_credit);
    mCredit.setTextSize(10);
    mCredit.setTextColor(0xFFFFFFFF);
    mCredit.setShadowLayer(3, 0, 0, 0xFF000000);
    mCredit.setVisibility(View.GONE);
    final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
    lp.bottomMargin = dp(4);
    root.addView(mCredit, lp);
    sCurrent = this;

    mGuide = new PathGuide(activity, root);
    mWeb = new WebPanel(activity, root, this);

    final SharedPreferences p = FloatService.prefs(activity);
    if (!p.getBoolean("streets", false))
    {
      p.edit().putBoolean("streets", true).apply();
      Config.TTS.setAnnounceStreets(true);
      MapLanguageCode.setMapLanguageCode("ar");
      // The voice engine starts on its own time and first picks the language of the car's system.
      root.postDelayed(() -> {
        Config.TTS.setLanguage("ar");
        TtsPlayer.INSTANCE.refreshLanguages();
      }, 6000);
    }
  }

  // ---------------------------------------------------------------- events from MwmActivity

  public void onStart()
  {
    if (isWebAuto(mActivity))
      mWeb.warm();
    FloatService.ensure(mActivity);
  }

  /** The map is drawn: in a car the position is wanted at once, not after a tap on its button. */
  public void onMapReady()
  {
    onLayersChanged();
    startLocation();
  }

  private void startLocation()
  {
    if (LocationState.getMode() == LocationState.NOT_FOLLOW_NO_POSITION
        && LocationUtils.checkLocationPermission(mActivity))
      LocationState.nativeStartPendingPositionMode();
  }

  /** Called after a layer was switched in the layers sheet. */
  public static void onLayersChanged()
  {
    if (sCurrent != null)
      sCurrent.mCredit.setVisibility(Mode.SATELLITE.isEnabled(sCurrent.mActivity) ? View.VISIBLE : View.GONE);
  }

  private interface WithPosition
  {
    void run(@NonNull MapObject me);
  }

  /** Runs at once when the position is known, otherwise as soon as GPS gives it. */
  private void withPosition(@NonNull WithPosition act)
  {
    startLocation();
    final LocationHelper helper = MwmApplication.from(mActivity).getLocationHelper();
    if (mWaiting != null)
      helper.removeListener(mWaiting);
    mWaiting = null;
    final MapObject me = helper.getMyPosition();
    if (me != null)
    {
      act.run(me);
      return;
    }
    toast("أنتظر إشارة GPS لتحديد موقعك…");
    mWaiting = new LocationListener() {
      @Override
      public void onLocationUpdated(@NonNull Location location)
      {
        if (mWaiting != this)
          return;
        final MapObject now = helper.getMyPosition();
        if (now == null)
          return;
        mWaiting = null;
        // Not from inside the list of listeners that is being walked now.
        new Handler(Looper.getMainLooper()).post(() -> {
          helper.removeListener(this);
          if (!mActivity.isFinishing() && !mActivity.isDestroyed())
            act.run(now);
        });
      }
    };
    helper.addListener(mWaiting);
  }

  /** @param finishing false when Android only rebuilds the screen: for a rotation, or day and night. */
  public void onDestroy(boolean finishing)
  {
    if (sCurrent == this)
      sCurrent = null;
    if (mWaiting != null)
      MwmApplication.from(mActivity).getLocationHelper().removeListener(mWaiting);
    mWaiting = null;
    mGuide.destroy(finishing);
    mWeb.destroy(finishing);
  }

  public boolean onBackPressed()
  {
    return mWeb.back();
  }

  /** A Google link opened with the app, or a text shared to it. */
  public boolean onIntent(@NonNull Intent intent)
  {
    if (Intent.ACTION_SEND.equals(intent.getAction()) && intent.getType() != null
        && intent.getType().startsWith("text/plain"))
    {
      final String text = intent.getStringExtra(Intent.EXTRA_TEXT);
      if (text != null)
        go(text);
      return text != null;
    }
    final Uri uri = intent.getData();
    if (!Intent.ACTION_VIEW.equals(intent.getAction()) || uri == null || uri.getHost() == null)
      return false;
    final String host = uri.getHost();
    if (!host.contains("google.") && !host.endsWith("goo.gl"))
      return false;
    go(uri.toString());
    return true;
  }

  // ---------------------------------------------------------------- menu

  /** The rows of the 👑 menu, shown in CoMaps' own bottom sheet. */
  @NonNull
  public ArrayList<MenuBottomSheetItem> menuItems()
  {
    final boolean recording = TrackRecorder.nativeIsTrackRecordingEnabled();
    final boolean hiking = isHikingMap(mActivity);
    final ArrayList<MenuBottomSheetItem> l = new ArrayList<>();
    l.add(new MenuBottomSheetItem(R.string.dk_where, R.drawable.ic_navigation, this::askWhere));
    l.add(new MenuBottomSheetItem(R.string.dk_web, R.drawable.ic_dk_radio, this::openWeb));
    l.add(new MenuBottomSheetItem(recording ? R.string.dk_record_stop : R.string.dk_record,
                                  recording ? R.drawable.ic_track_recording_on : R.drawable.ic_track_recording_off,
                                  mActivity::toggleTrackRecording));
    if (mGuide.active())
      l.add(new MenuBottomSheetItem(R.string.dk_back_stop, R.drawable.ic_close, mGuide::stop));
    else
      l.add(new MenuBottomSheetItem(R.string.dk_back, R.drawable.ic_dk_back, this::goBack));
    l.add(new MenuBottomSheetItem(R.string.dk_point, R.drawable.ic_bookmark_add, this::savePoint));
    l.add(new MenuBottomSheetItem(hiking ? R.string.dk_hiking_stop : R.string.dk_hiking,
                                  R.drawable.ic_dk_hiking, () -> setHiking(!hiking)));
    l.add(new MenuBottomSheetItem(R.string.dk_update, R.drawable.ic_dk_update, () -> update(mActivity)));
    return l;
  }

  private void openWeb()
  {
    try
    {
      mWeb.show();
    }
    catch (RuntimeException e)
    {
      toast("هذه الشاشة ليس فيها محرك ويب");
    }
  }

  private void setHiking(boolean on)
  {
    setHikingMap(mActivity, on, true);
    toast(on ? "خريطة الهايكنج وخطوط الارتفاع مفعّلة" : "رجعت الخريطة العادية");
    if (on && !TrackRecorder.nativeIsTrackRecordingEnabled())
      new MaterialAlertDialogBuilder(mActivity)
          .setMessage("أبدأ تسجيل المسار؟ بعدها تقدر ترجع على نفس الطريق.")
          .setPositiveButton("ابدأ التسجيل", (d, w) -> mActivity.toggleTrackRecording())
          .setNegativeButton("لا", null)
          .show();
  }

  // ---------------------------------------------------------------- settings (also used by the settings page)

  public static boolean isHikingMap(@NonNull Context c)
  {
    return Mode.OUTDOORS.isEnabled(c);
  }

  /** @param mapOnScreen false from the settings page, where the map is not drawn at that moment. */
  public static void setHikingMap(@NonNull Context c, boolean on, boolean mapOnScreen)
  {
    Mode.OUTDOORS.setEnabled(c, on);
    Mode.ISOLINES.setEnabled(c, on);
    ThemeSwitcher.INSTANCE.restart(mapOnScreen);
  }

  public static boolean isFloat(@NonNull Context c)
  {
    return FloatService.enabled(c) && FloatService.allowed(c);
  }

  /** Returns whether the switch may move now; without the permission Android's page opens instead. */
  public static boolean setFloat(@NonNull Activity a, boolean on)
  {
    FloatService.setEnabled(a, on);
    if (!on || FloatService.allowed(a))
      return true;
    Toast.makeText(a, "فعّل «الظهور فوق التطبيقات» لملك الصحراء، ثم ارجع", Toast.LENGTH_LONG).show();
    try
    {
      a.startActivity(
          new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + a.getPackageName())));
    }
    catch (RuntimeException e)
    {
      Toast.makeText(a, "هذه الشاشة تخفي صفحة الإذن", Toast.LENGTH_LONG).show();
    }
    return false;
  }

  public static boolean isWebAuto(@NonNull Context c)
  {
    return FloatService.prefs(c).getBoolean("web_auto", false);
  }

  public static void setWebAuto(@NonNull Context c, boolean on)
  {
    FloatService.prefs(c).edit().putBoolean("web_auto", on).apply();
  }

  public static void update(@NonNull Activity a)
  {
    Updater.check(a);
  }

  // ---------------------------------------------------------------- where to

  private void askWhere()
  {
    final EditText in = new EditText(mActivity);
    in.setHint("الصق رابط قوقل، أو اكتب اسم المكان أو الإحداثيات");
    in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
    in.setMaxLines(4);
    final ClipboardManager cb = (ClipboardManager) mActivity.getSystemService(Context.CLIPBOARD_SERVICE);
    final ClipData clip = cb == null ? null : cb.getPrimaryClip();
    if (clip != null && clip.getItemCount() > 0)
    {
      final CharSequence t = clip.getItemAt(0).getText();
      if (t != null && (GoogleLinks.isShort(t.toString()) || GoogleLinks.parse(t.toString()) != null))
        in.setText(t);
    }
    final FrameLayout box = new FrameLayout(mActivity);
    box.setPadding(dp(20), dp(8), dp(20), 0);
    box.addView(in);
    new MaterialAlertDialogBuilder(mActivity)
        .setTitle("إلى أين؟")
        .setView(box)
        .setPositiveButton("ابحث", (d, w) -> go(in.getText().toString().trim()))
        .setNegativeButton("إلغاء", null)
        .show();
  }

  private void go(@NonNull String text)
  {
    if (text.isEmpty())
      return;
    final GoogleLinks.Result r = GoogleLinks.parse(text);
    if (r != null)
    {
      found(r);
      return;
    }
    final String url = GoogleLinks.findUrl(text);
    if (url == null)
    {
      SearchActivity.start(mActivity, text, "ar", false);
      return;
    }
    toast("أفتح الرابط…");
    new Thread(() -> {
      final GoogleLinks.Result opened = open(url);
      mActivity.runOnUiThread(() -> {
        if (mActivity.isFinishing() || mActivity.isDestroyed())
          return;
        if (opened != null)
          found(opened);
        else
          new MaterialAlertDialogBuilder(mActivity)
              .setMessage("لم أجد إحداثيات في هذا الرابط. الروابط المختصرة تحتاج إنترنت. "
                          + "جرّب مرة ثانية، أو اكتب اسم المكان.")
              .setPositiveButton("حسنًا", null)
              .show();
      });
    }).start();
  }

  /** Follows a short link by hand, and reads coordinates from each address or else from the page. */
  @Nullable
  private static GoogleLinks.Result open(@NonNull String address)
  {
    String url = address;
    try
    {
      for (int hop = 0; hop < 8; hop++)
      {
        final HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(12_000);
        c.setReadTimeout(12_000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 9) AppleWebKit/537.36 Chrome/120 Mobile");
        c.setRequestProperty("Accept-Language", "ar,en;q=0.8");
        final int code = c.getResponseCode();
        final String next = c.getHeaderField("Location");
        if (code >= 300 && code < 400 && next != null)
        {
          c.disconnect();
          url = new URL(new URL(url), next).toString();
          final String kept = Uri.parse(url).isHierarchical() ? Uri.parse(url).getQueryParameter("continue") : null;
          final GoogleLinks.Result r = GoogleLinks.parse(kept != null ? kept : url);
          if (r != null)
            return r;
          if (kept != null)
            url = kept;
          continue;
        }
        if (code != 200)
          return null;
        final StringBuilder page = new StringBuilder();
        try (InputStream in = c.getInputStream())
        {
          final byte[] b = new byte[16384];
          for (int n; page.length() < 400_000 && (n = in.read(b)) > 0;)
            page.append(new String(b, 0, n, StandardCharsets.ISO_8859_1));
        }
        // Only forms that mean a place: the page is full of other numbers.
        final java.util.regex.Matcher m =
            java.util.regex.Pattern
                .compile("(?:!3d(-?\\d+\\.\\d+)!4d(-?\\d+\\.\\d+))|(?:[?&;]center=(-?\\d+\\.\\d+)(?:%2C|,)(-?\\d+\\.\\d+))")
                .matcher(page);
        return m.find() ? GoogleLinks.parse(m.group(1) != null ? m.group(1) + "," + m.group(2)
                                                               : m.group(3) + "," + m.group(4))
                        : null;
      }
    }
    catch (IOException | RuntimeException ignored)
    {
      // Offline, or an address Java cannot read: reported by the caller.
    }
    return null;
  }

  /** A place opens CoMaps' own card on its point; a route opens its own planning screen. */
  private void found(@NonNull GoogleLinks.Result r)
  {
    if (!r.route)
    {
      showPlace(r.dest);
      return;
    }
    if (r.lost > 0)
      toast("محطات بدون إحداثيات في الرابط: " + r.lost);
    route(r.dest, r.stops);
  }

  private static String label(GoogleLinks.Point p)
  {
    // The isolate keeps «lat, lon» in this order inside Arabic text.
    return p.name.isEmpty() ? String.format(Locale.US, "\u2066%.5f, %.5f\u2069", p.lat, p.lon) : p.name;
  }

  private static MapObject object(GoogleLinks.Point p)
  {
    return MapObject.createMapObject(FeatureId.EMPTY, MapObject.API_POINT, label(p), "", p.lat, p.lon);
  }

  private void showPlace(GoogleLinks.Point p)
  {
    mWeb.hide();
    final String url =
        String.format(Locale.US, "cm://map?v=1&ll=%.7f,%.7f&n=%s", p.lat, p.lon, Uri.encode(label(p)));
    if (Framework.nativeParseAndSetApiUrl(url) == RequestType.MAP)
      Map.executeMapApiRequest();
  }

  private void route(GoogleLinks.Point dest, List<GoogleLinks.Point> stops)
  {
    mWeb.hide();
    mGuide.stop();
    withPosition(me -> {
      final RoutingController rc = RoutingController.get();
      // This is the car's screen. The planning screen itself offers walking and the straight line.
      rc.prepare(me, object(dest), Router.Vehicle);
      for (GoogleLinks.Point s : stops)
        if (rc.isStopPointAllowed())
          rc.addStop(object(s));
    });
  }

  // ---------------------------------------------------------------- hiking

  private void goBack()
  {
    final File now = Trail.current();
    if (now != null)
    {
      final List<double[]> pts = Trail.read(now);
      if (pts.size() >= 2)
      {
        guide("🔙 الرجوع على نفس المسار", pts, true);
        return;
      }
    }
    final List<File> files = new ArrayList<>();
    final List<String> names = new ArrayList<>();
    for (File f : Trail.list(mActivity))
    {
      final List<double[]> pts = Trail.read(f);
      if (pts.size() < 2)
        continue;
      files.add(f);
      names.add(f.getName().substring(0, 16).replaceFirst("(\\d\\d)-(\\d\\d)$", "$1:$2") + "  ·  "
                + PathGuide.shown(new PathFollower(pts, false).total()));
      if (files.size() == 15)
        break;
    }
    if (files.isEmpty())
    {
      new MaterialAlertDialogBuilder(mActivity)
          .setMessage("لا يوجد مسار مسجّل بعد.\n\nابدأ «تسجيل المسار» عند السيارة قبل أن تمشي، "
                      + "وعندما تريد العودة اضغط «الرجوع على نفس المسار».")
          .setPositiveButton("حسنًا", null)
          .show();
      return;
    }
    new MaterialAlertDialogBuilder(mActivity)
        .setTitle("اختر المسار")
        .setItems(names.toArray(new String[0]),
                  (d, i) -> new MaterialAlertDialogBuilder(mActivity)
                                .setTitle(names.get(i))
                                .setPositiveButton("🔙 رجوع إلى البداية",
                                                   (x, w) -> guide("🔙 الرجوع", Trail.read(files.get(i)), true))
                                .setNegativeButton("⬆ من البداية للنهاية",
                                                   (x, w) -> guide("〰 اتباع المسار", Trail.read(files.get(i)), false))
                                .show())
        .show();
  }

  private void guide(String name, List<double[]> pts, boolean reverse)
  {
    mWeb.hide();
    if (RoutingController.get().isNavigating() || RoutingController.get().isPlanning())
      RoutingController.get().cancel();
    startLocation();
    if (!mGuide.start(name, pts, reverse))
      toast("المسار قصير جدًا");
  }

  private void savePoint()
  {
    withPosition(this::savePoint);
  }

  private void savePoint(@NonNull MapObject me)
  {
    // Held from the moment of the tap: the car may keep moving while the name is typed.
    final double lat = me.getLat();
    final double lon = me.getLon();
    final String[] names = new String[CATEGORIES.length];
    for (int i = 0; i < names.length; i++)
      names[i] = CATEGORIES[i][0] + "  " + CATEGORIES[i][1];
    new MaterialAlertDialogBuilder(mActivity)
        .setTitle("📍 نوع النقطة")
        .setItems(names,
                  (d, i) -> {
                    final EditText in = new EditText(mActivity);
                    in.setText(CATEGORIES[i][1]);
                    in.selectAll();
                    final FrameLayout box = new FrameLayout(mActivity);
                    box.setPadding(dp(20), dp(8), dp(20), 0);
                    box.addView(in);
                    new MaterialAlertDialogBuilder(mActivity)
                        .setTitle("الاسم")
                        .setView(box)
                        .setPositiveButton("حفظ",
                                           (x, w) -> {
                                             final String t = in.getText().toString().trim();
                                             final Bookmark b = BookmarkManager.INSTANCE.addNewBookmark(lat, lon);
                                             if (b == null)
                                             {
                                               toast("لم تُحفظ النقطة");
                                               return;
                                             }
                                             BookmarkManager.INSTANCE.setBookmarkParams(
                                                 b.getBookmarkId(),
                                                 CATEGORIES[i][0] + " " + (t.isEmpty() ? CATEGORIES[i][1] : t),
                                                 BookmarkManager.INSTANCE.getLastEditedColor(), "");
                                             toast("حُفظت النقطة في «الأماكن»");
                                           })
                        .setNegativeButton("إلغاء", null)
                        .show();
                  })
        .show();
  }

  // ---------------------------------------------------------------- asked by the web pane

  @Override
  public void route(String json)
  {
    try
    {
      final JSONObject j = new JSONObject(json);
      final List<GoogleLinks.Point> stops = new ArrayList<>();
      final JSONArray a = j.getJSONArray("stops");
      for (int i = 0; i < a.length(); i++)
        stops.add(point(a.getJSONObject(i)));
      route(point(j.getJSONObject("dest")), stops);
    }
    catch (JSONException e)
    {
      toast("تعذّر نقل الوجهة إلى الخريطة");
    }
  }

  private static GoogleLinks.Point point(JSONObject j) throws JSONException
  {
    return new GoogleLinks.Point(j.getDouble("lat"), j.getDouble("lon"), j.optString("name", ""));
  }

  @Override
  public void follow(String json)
  {
    try
    {
      final JSONObject j = new JSONObject(json);
      final JSONArray a = j.getJSONArray("pts");
      final List<double[]> pts = new ArrayList<>();
      for (int i = 0; i < a.length(); i++)
        pts.add(new double[] {a.getJSONArray(i).getDouble(0), a.getJSONArray(i).getDouble(1)});
      final String name = j.optString("name", "مسار");
      draw(name, pts);
      guide(name, pts, false);
    }
    catch (JSONException e)
    {
      toast("تعذّر نقل المسار إلى الخريطة");
    }
  }

  /** Puts the line on the CoMaps map as one of its tracks, once for each line. */
  private void draw(String name, List<double[]> pts)
  {
    if (pts.size() < 2)
      return;
    // The same line, whichever way it is followed.
    final double[] a = pts.get(0);
    final double[] b = pts.get(pts.size() - 1);
    final String key = String.format(Locale.US, "line_%d_%.5f_%.5f", pts.size(), a[0] + b[0], a[1] + b[1]);
    final SharedPreferences p = FloatService.prefs(mActivity);
    if (p.getBoolean(key, false))
      return;
    final StringBuilder s =
        new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"DesertKing\" ")
            .append("xmlns=\"http://www.topografix.com/GPX/1/1\"><trk><name>")
            .append(name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
            .append("</name><trkseg>");
    for (double[] q : pts)
      s.append(String.format(Locale.US, "<trkpt lat=\"%.7f\" lon=\"%.7f\"/>", q[0], q[1]));
    s.append("</trkseg></trk></gpx>");
    if (load(name + ".gpx", s.toString()))
      p.edit().putBoolean(key, true).apply();
  }

  @Override
  public void importGpx(String name, String text)
  {
    new MaterialAlertDialogBuilder(mActivity)
        .setMessage("أضيف هذه النقاط والمسارات إلى «الأماكن» في الخريطة؟")
        .setPositiveButton("أضف", (d, w) -> toast(load(name, text) ? "أُضيفت إلى «الأماكن»" : "تعذّرت الإضافة"))
        .setNegativeButton("لا", null)
        .show();
  }

  private boolean load(String name, String gpx)
  {
    final String safe = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").trim();
    final File dir = new File(mActivity.getCacheDir(), "dk");
    //noinspection ResultOfMethodCallIgnored
    dir.mkdirs();
    final File f = new File(dir, (safe.endsWith(".gpx") ? safe.substring(0, safe.length() - 4) : safe) + ".gpx");
    try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8))
    {
      w.write(gpx);
    }
    catch (IOException e)
    {
      return false;
    }
    BookmarkManager.INSTANCE.loadBookmarksFile(f.getAbsolutePath(), true);
    return true;
  }

  // ---------------------------------------------------------------- helpers

  private int dp(float v)
  {
    return Math.round(v * mActivity.getResources().getDisplayMetrics().density);
  }

  private void toast(String s)
  {
    Toast.makeText(mActivity, s, Toast.LENGTH_LONG).show();
  }
}

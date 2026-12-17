package sa.desertking;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.location.Location;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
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
import app.organicmaps.sdk.bookmarks.data.BookmarkManager;
import app.organicmaps.sdk.bookmarks.data.FeatureId;
import app.organicmaps.sdk.bookmarks.data.MapObject;
import app.organicmaps.sdk.location.LocationHelper;
import app.organicmaps.sdk.location.LocationListener;
import app.organicmaps.sdk.location.LocationState;
import app.organicmaps.sdk.maplayer.Mode;
import app.organicmaps.sdk.routing.RoutingController;
import app.organicmaps.sdk.settings.MapLanguageCode;
import app.organicmaps.sdk.sound.TtsPlayer;
import app.organicmaps.sdk.util.Config;
import app.organicmaps.sdk.util.LocationUtils;
import app.organicmaps.search.SearchActivity;
import app.organicmaps.util.bottomsheet.MenuBottomSheetItem;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What «ملك الصحراء» adds to the map: Google links, the way back along a recorded walk, following a
 * saved track, points with a category, the weather. Each is reached from CoMaps' own menus; MwmActivity
 * creates this and passes the choices on.
 */
public final class DesertKing
{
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
  private final RecordPanel mRecord;
  private final SpeedPanel mSpeed;
  private final QuietMap mQuiet;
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
    Alerts.watch(activity.getApplication());
    if (!first)
      return;
    p.edit().putBoolean("arabic", true).apply();
    AppCompatDelegate.setApplicationLocales(chosen);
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
        FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
    lp.topMargin = dp(22); // Between the system's status bar and the card of the way back.
    root.addView(mCredit, lp);
    Sides.keepBelowBar(mCredit, 0, true);
    sCurrent = this;

    mGuide = new PathGuide(activity, root);
    mRecord = new RecordPanel(activity, root);
    mSpeed = new SpeedPanel(activity, root, mGuide);
    mQuiet = new QuietMap(activity);

    final SharedPreferences p = FloatService.prefs(activity);
    if (!p.getBoolean("auto_theme", false))
    {
      // Light by day and dark by night, by the sunrise and sunset of the place. Once: the settings may change it.
      p.edit().putBoolean("auto_theme", true).apply();
      if (Config.UiTheme.isDefault(Config.UiTheme.getUiThemeSettings()))
        Config.UiTheme.setUiThemeSettings(Config.UiTheme.AUTO);
    }
    if (!p.getBoolean("voice_media", false))
    {
      // Where the car had no Arabic voice, the voice was switched off for good, or turned to English. Once.
      p.edit().putBoolean("voice_media", true).apply();
      Config.TTS.setLanguage("ar");
      Config.TTS.setEnabled(true);
      root.postDelayed(() -> TtsPlayer.INSTANCE.refreshLanguages(), 3000);
    }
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
    Radio.get(mActivity).start();
    mRecord.start();
    mSpeed.start();
    mQuiet.start();
    if (sText != null || sPlace != null)
      new Handler(Looper.getMainLooper()).postDelayed(() -> {
        if (sCurrent == this)
          doAsked();
      }, 400);
    FloatService.ensure(mActivity);
  }

  public boolean onTouch(@NonNull android.view.MotionEvent e)
  {
    return mQuiet.onTouch(e);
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

  /** What a layer needs or shows, when that is not plain from its name. */
  public static void explainLayer(@NonNull Context c, @NonNull Mode mode)
  {
    if (!mode.isEnabled(c))
      return;
    if (mode == Mode.PLANTS || mode == Mode.WATER)
      Alerts.toast(c, "تظهر من مستوى المنطقة وأقرب، وتحتاج إنترنت");
    else if (mode == Mode.RAIN)
      Alerts.toast(c, "أزرق: مطر متوقع خلال 6 ساعات، وكل ما غمق زاد. تحتاج إنترنت");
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
    mRecord.stop();
    mSpeed.stop();
    mQuiet.stop();
    mGuide.destroy(finishing);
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

  /** The first rows of the main menu. */
  public static void addPlaces(@NonNull Activity a, @NonNull List<MenuBottomSheetItem> l)
  {
    HomeWork.addMenuItems(a, l);
  }

  /** Added to the main menu of the map. */
  public void addMenuItems(@NonNull List<MenuBottomSheetItem> l)
  {
    if (mGuide.active())
      l.add(new MenuBottomSheetItem(R.string.dk_back_stop, R.drawable.ic_close, mGuide::stop));
    else
      l.add(new MenuBottomSheetItem(R.string.dk_back, R.drawable.ic_dk_back, this::goBack));
    l.add(new MenuBottomSheetItem(R.string.dk_point, R.drawable.ic_bookmark_add, this::savePoint));
    l.add(new MenuBottomSheetItem(R.string.dk_radio, R.drawable.ic_dk_radio, Radio.get(mActivity).unread(),
                                  () -> mActivity.startActivity(new Intent(mActivity, RadioActivity.class))));
    l.add(new MenuBottomSheetItem(R.string.dk_weather, R.drawable.ic_dk_weather,
                                  () -> withPosition(me -> Weather.show(mActivity, me.getLat(), me.getLon(), "موقعك"))));
    l.add(new MenuBottomSheetItem(R.string.dk_sos, R.drawable.ic_dk_sos, () -> Sos.open(mActivity)));
  }

  // ---------------------------------------------------------------- settings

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

  public static void update(@NonNull Activity a)
  {
    Updater.check(a);
  }

  // ---------------------------------------------------------------- where to

  /** True for a link of Google Maps and the like, pasted into the search. */
  public static boolean isLink(@NonNull String text)
  {
    return GoogleLinks.findUrl(text) != null && (GoogleLinks.isShort(text) || GoogleLinks.parse(text) != null);
  }

  // Asked for on another screen: done when the map is there.
  @Nullable
  private static String sText;
  @Nullable
  private static GoogleLinks.Point sPlace;
  private static boolean sGo;

  /** Reads a link on the map screen. */
  public static void openText(@NonNull Activity from, @NonNull String text)
  {
    sText = text;
    sPlace = null;
    toMap(from);
  }

  /** Shows a place on the map, or begins the way to it. */
  public static void open(@NonNull Activity from, double lat, double lon, @NonNull String name, boolean go)
  {
    sText = null;
    sPlace = new GoogleLinks.Point(lat, lon, name);
    sGo = go;
    toMap(from);
  }

  private static void toMap(Activity from)
  {
    if (from instanceof MwmActivity && sCurrent != null)
      sCurrent.doAsked();
    else
      from.startActivity(new Intent(from, MwmActivity.class)
                             .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
  }

  private void doAsked()
  {
    final String text = sText;
    final GoogleLinks.Point place = sPlace;
    sText = null;
    sPlace = null;
    if (text != null)
      go(text);
    else if (place != null && sGo)
      route(place, new ArrayList<>());
    else if (place != null)
      showPlace(place);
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
      final GoogleLinks.Result opened = read(url);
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
  static GoogleLinks.Result read(@Nullable String address)
  {
    if (address == null || address.isEmpty())
      return null;
    final GoogleLinks.Result plain = GoogleLinks.parse(address);
    if (plain != null)
      return plain;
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
    final String url =
        String.format(Locale.US, "cm://map?v=1&ll=%.7f,%.7f&n=%s", p.lat, p.lon, Uri.encode(label(p)));
    if (Framework.nativeParseAndSetApiUrl(url) == RequestType.MAP)
      Map.executeMapApiRequest();
  }

  private void route(GoogleLinks.Point dest, List<GoogleLinks.Point> stops)
  {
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
                                             BookmarkManager.nativeAddNamedBookmark(
                                                 lat, lon, CATEGORIES[i][0] + " " + (t.isEmpty() ? CATEGORIES[i][1] : t));
                                             toast("حُفظت النقطة في «الأماكن»");
                                           })
                        .setNegativeButton("إلغاء", null)
                        .show();
                  })
        .show();
  }

  // ---------------------------------------------------------------- saved tracks and places

  /** «اتبع المسار» on the card of a saved track. */
  public static void followTrack(@NonNull Activity a, long trackId, @NonNull String name, @NonNull Runnable started)
  {
    final double[] p = BookmarkManager.nativeGetTrackPoints(trackId);
    final List<double[]> pts = new ArrayList<>();
    for (int i = 0; i + 1 < p.length; i += 2)
      pts.add(new double[] {p[i], p[i + 1]});
    new MaterialAlertDialogBuilder(a)
        .setTitle(name)
        .setPositiveButton("من البداية للنهاية",
                           (d, w) -> {
                             if (sCurrent == null)
                               return;
                             started.run(); // The card of the track would cover the way.
                             TrackLook.makeSeen(a, trackId);
                             sCurrent.guide("〰 " + name, pts, false);
                           })
        .setNegativeButton("من النهاية للبداية",
                           (d, w) -> {
                             if (sCurrent == null)
                               return;
                             started.run(); // The card of the track would cover the way.
                             TrackLook.makeSeen(a, trackId);
                             sCurrent.guide("🔙 " + name, pts, true);
                           })
        .show();
  }

  /** «مواقع الكشتات» in the places: they come with the app. */
  public static void addCamps(@NonNull Activity a)
  {
    final SharedPreferences p = FloatService.prefs(a);
    if (p.getBoolean("camps", false))
      new MaterialAlertDialogBuilder(a)
          .setMessage("أُضيفت مواقع الكشتات من قبل. أضيفها مرة ثانية؟")
          .setPositiveButton("أضف", (d, w) -> loadCamps(a))
          .setNegativeButton(R.string.cancel, null)
          .show();
    else
      loadCamps(a);
  }

  private static void loadCamps(Activity a)
  {
    final File f = new File(a.getCacheDir(), "مواقع الكشتات.gpx");
    try (InputStream in = a.getAssets().open("dk/camps.gpx"); FileOutputStream out = new FileOutputStream(f))
    {
      final byte[] b = new byte[8192];
      for (int n; (n = in.read(b)) > 0;)
        out.write(b, 0, n);
    }
    catch (IOException e)
    {
      Alerts.toast(a, "تعذّرت الإضافة");
      return;
    }
    BookmarkManager.INSTANCE.loadBookmarksFile(f.getAbsolutePath(), true);
    FloatService.prefs(a).edit().putBoolean("camps", true).apply();
    Alerts.toast(a, "أُضيفت مواقع الكشتات");
  }

  /** Sends a place of the map to the others on the frequency, or to the user's own devices. */
  @NonNull
  public static ArrayList<MenuBottomSheetItem> shareItems(@NonNull Activity a, @NonNull MapObject o,
                                                          @NonNull Runnable plain)
  {
    final String name = o.getName().isEmpty() ? "موقع" : o.getName().replaceAll("[\u2066-\u2069]", "");
    final ArrayList<MenuBottomSheetItem> l = new ArrayList<>();
    l.add(new MenuBottomSheetItem(R.string.share, R.drawable.ic_share, plain::run));
    if (Radio.get(a).isOn())
      l.add(new MenuBottomSheetItem(R.string.dk_share_radio, R.drawable.ic_dk_radio, () -> {
        Radio.get(a).sendPlace(o.getLat(), o.getLon(), name);
        Alerts.toast(a, "أُرسل الموقع على التردد " + Radio.get(a).frequency());
      }));
    if (!DeviceShare.channel(a).isEmpty())
      l.add(new MenuBottomSheetItem(R.string.dk_share_devices, R.drawable.ic_dk_devices,
                                    () -> DeviceShare.send(a, o.getLat(), o.getLon(), name)));
    return l;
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

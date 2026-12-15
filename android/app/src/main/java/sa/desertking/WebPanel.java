package sa.desertking;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.MutableContextWrapper;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import app.organicmaps.MwmActivity;
import app.organicmaps.R;
import app.organicmaps.util.ThemeUtils;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * The «ملك الصحراء» web app in a pane over the CoMaps map. It is the same site the iPhone uses, so
 * each of its updates arrives here too. The page stays alive while the pane is closed, so the radio
 * goes on. assets/dk/hybrid.js hands its guidance over to the map (see {@link Host}).
 */
final class WebPanel
{
  private static final String HOST = "hishamads.github.io";
  private static final String HOME = "https://" + HOST + "/desert-king/index.html";

  /** What the page can ask of the map. Called on the UI thread. */
  interface Host
  {
    void route(String json);
    void follow(String json);
    void importGpx(String name, String text);
  }

  // The page outlives the screen: Android rebuilds that for a rotation and for day and night, and
  // the radio must not stop each time.
  @SuppressLint("StaticFieldLeak")
  private static WebView sWeb;
  private static boolean sShown;
  private static boolean sFull;
  @SuppressLint("StaticFieldLeak")
  private static WebPanel sCurrent;
  private static volatile boolean sNight;

  private final MwmActivity mActivity;
  private final FrameLayout mRoot;
  private final Host mHost;
  private final ActivityResultLauncher<Intent> mFilePicker;
  private final ActivityResultLauncher<String> mMicPermission;
  private ValueCallback<Uri[]> mFileCallback;
  private PermissionRequest mMicRequest;
  private LinearLayout mPane;
  private WebView mWeb;
  private TextView mError;

  /** Must be built in onCreate: it registers activity results. */
  WebPanel(@NonNull MwmActivity activity, @NonNull FrameLayout root, @NonNull Host host)
  {
    mActivity = activity;
    mRoot = root;
    mHost = host;
    mFilePicker = activity.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
      if (mFileCallback != null)
        mFileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r.getResultCode(), r.getData()));
      mFileCallback = null;
    });
    mMicPermission = activity.registerForActivityResult(new ActivityResultContracts.RequestPermission(), ok -> {
      if (mMicRequest != null)
      {
        if (ok)
          mMicRequest.grant(new String[] {PermissionRequest.RESOURCE_AUDIO_CAPTURE});
        else
          mMicRequest.deny();
      }
      mMicRequest = null;
    });
    sCurrent = this;
    sNight = ThemeUtils.isNightTheme();
    if (sWeb != null && build())
    {
      mPane.setVisibility(sShown ? View.VISIBLE : View.GONE);
      layout();
      mPane.post(this::layout);
      mWeb.evaluateJavascript("window.dkTheme&&dkTheme()", null);
    }
  }

  /** Opens the page without showing it, for the radio. */
  void warm()
  {
    if (mPane == null && build())
      mPane.setVisibility(View.GONE);
  }

  boolean visible()
  {
    return mPane != null && mPane.getVisibility() == View.VISIBLE;
  }

  void hide()
  {
    sShown = false;
    if (mPane != null)
      mPane.setVisibility(View.GONE);
  }

  void show()
  {
    if (mPane == null && !build())
      return;
    sShown = true;
    mPane.setVisibility(View.VISIBLE);
    layout();
  }

  /** Back closes a window of the page first, then the pane. */
  boolean back()
  {
    if (!visible())
      return false;
    mWeb.evaluateJavascript("(window.dkBack&&dkBack())?1:0", r -> {
      if (!"1".equals(r))
        hide();
    });
    return true;
  }

  void destroy(boolean finishing)
  {
    if (mWeb != null)
    {
      mRoot.removeView(mPane);
      ((ViewGroup) mWeb.getParent()).removeView(mWeb);
      if (finishing)
      {
        mWeb.destroy();
        sWeb = null;
        sShown = false;
      }
      else
        ((MutableContextWrapper) mWeb.getContext()).setBaseContext(mActivity.getApplicationContext());
    }
    mWeb = null;
    mPane = null;
    if (sCurrent == this)
      sCurrent = null;
    mFilePicker.unregister();
    mMicPermission.unregister();
  }

  /** Landscape: the right side, so the map stays on the left by the driver. Portrait: all of it. */
  @SuppressLint("RtlHardcoded")
  void layout()
  {
    if (mPane == null)
      return;
    // Below the clock and icons of the system, above its buttons.
    final WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(mRoot);
    if (insets != null)
    {
      final Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
      mPane.setPadding(0, bars.top, 0, bars.bottom);
    }
    final boolean wide =
        mActivity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE && !sFull;
    final int w = wide ? Math.round(mActivity.getResources().getDisplayMetrics().widthPixels * 0.46f)
                       : ViewGroup.LayoutParams.MATCH_PARENT;
    mPane.setLayoutParams(new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.RIGHT));
  }

  private int dp(float v)
  {
    return Math.round(v * mActivity.getResources().getDisplayMetrics().density);
  }

  private ImageView icon(int res, String description, View.OnClickListener l)
  {
    final ImageView b = new ImageView(mActivity);
    b.setImageResource(res);
    b.setColorFilter(ContextCompat.getColor(mActivity, R.color.white_primary));
    b.setScaleType(ImageView.ScaleType.CENTER);
    b.setContentDescription(description);
    b.setOnClickListener(l);
    return b;
  }

  @SuppressLint("SetJavaScriptEnabled")
  private boolean build()
  {
    final boolean fresh = sWeb == null;
    if (fresh)
    {
      try
      {
        sWeb = new WebView(new MutableContextWrapper(mActivity));
      }
      catch (RuntimeException e)
      {
        return false; // No WebView on this device.
      }
    }
    else
      ((MutableContextWrapper) sWeb.getContext()).setBaseContext(mActivity);
    final WebView web = sWeb;
    mWeb = web;

    // The same colours as CoMaps' own toolbar, by day and by night.
    final int toolbar = ThemeUtils.getColor(mActivity, androidx.appcompat.R.attr.colorPrimary);
    final LinearLayout pane = new LinearLayout(mActivity);
    pane.setOrientation(LinearLayout.VERTICAL);
    pane.setBackgroundColor(toolbar);
    pane.setElevation(dp(8));
    pane.setClickable(true); // Touches on the pane must not reach the map.

    final LinearLayout bar = new LinearLayout(mActivity);
    bar.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    bar.setGravity(Gravity.CENTER_VERTICAL);
    final TextView title = new TextView(mActivity);
    title.setText(R.string.dk_title);
    title.setTextColor(ContextCompat.getColor(mActivity, R.color.white_primary));
    title.setTextSize(20);
    title.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
    title.setPaddingRelative(dp(16), 0, 0, 0);
    bar.addView(title, new LinearLayout.LayoutParams(0, dp(56), 1));
    bar.addView(icon(R.drawable.ic_dk_fullscreen, "تكبير أو تصغير",
                     v -> {
                       sFull = !sFull;
                       layout();
                     }),
                new LinearLayout.LayoutParams(dp(56), dp(56)));
    bar.addView(icon(R.drawable.ic_close, "إغلاق", v -> hide()), new LinearLayout.LayoutParams(dp(56), dp(56)));
    pane.addView(bar);

    final FrameLayout body = new FrameLayout(mActivity);
    body.addView(web, new FrameLayout.LayoutParams(-1, -1));
    mError = new TextView(mActivity);
    mError.setText("لا يوجد إنترنت.\n\nأول مرة تحتاج إنترنت، وبعدها تفتح النافذة بدونه.\n\nاضغط هنا للمحاولة.");
    mError.setTextAppearance(mActivity, R.style.MwmTextAppearance_Body1);
    mError.setGravity(Gravity.CENTER);
    mError.setBackgroundColor(ThemeUtils.getColor(mActivity, R.attr.cardBackground));
    mError.setOnClickListener(v -> {
      mError.setVisibility(View.GONE);
      web.loadUrl(HOME);
    });
    mError.setVisibility(View.GONE);
    body.addView(mError, new FrameLayout.LayoutParams(-1, -1));
    pane.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

    web.setWebViewClient(new Client());
    web.setWebChromeClient(new Chrome());
    mPane = pane;
    mRoot.addView(pane);
    if (!fresh)
      return true;

    final WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setGeolocationEnabled(true);
    s.setMediaPlaybackRequiresUserGesture(false);
    s.setAllowFileAccess(false);
    s.setAllowContentAccess(true);
    web.addJavascriptInterface(new Bridge(), "DKCar");
    web.loadUrl(HOME);
    return true;
  }

  private final class Client extends WebViewClient
  {
    @Override
    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request)
    {
      return leave(request.getUrl());
    }

    @Override
    public boolean shouldOverrideUrlLoading(WebView view, String url)
    {
      return leave(Uri.parse(url));
    }

    /** Only the app's own site runs in the pane, because the page there can command the map. */
    private boolean leave(Uri uri)
    {
      if ("https".equals(uri.getScheme()) && HOST.equals(uri.getHost()))
        return false;
      try
      {
        mActivity.startActivity(new Intent(Intent.ACTION_VIEW, uri));
      }
      catch (ActivityNotFoundException ignored)
      {
        // Nothing on this screen opens such a link.
      }
      return true;
    }

    @Override
    public void onPageFinished(WebView view, String url)
    {
      view.evaluateJavascript(asset("dk/hybrid.js"), null);
    }

    @Override
    public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error)
    {
      if (request.isForMainFrame())
        mError.setVisibility(View.VISIBLE);
    }
  }

  private final class Chrome extends WebChromeClient
  {
    @Override
    public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback)
    {
      callback.invoke(origin, origin.startsWith("https://" + HOST), false);
    }

    @Override
    public void onPermissionRequest(PermissionRequest request)
    {
      boolean mic = HOST.equals(request.getOrigin().getHost());
      for (String r : request.getResources())
        mic &= PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r);
      if (!mic)
        request.deny();
      else if (ContextCompat.checkSelfPermission(mActivity, Manifest.permission.RECORD_AUDIO)
               == PackageManager.PERMISSION_GRANTED)
        request.grant(request.getResources());
      else
      {
        mMicRequest = request;
        mMicPermission.launch(Manifest.permission.RECORD_AUDIO);
      }
    }

    @Override
    public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params)
    {
      if (mFileCallback != null)
        mFileCallback.onReceiveValue(null);
      mFileCallback = callback;
      try
      {
        mFilePicker.launch(params.createIntent());
      }
      catch (ActivityNotFoundException e)
      {
        mFileCallback = null;
        return false;
      }
      return true;
    }
  }

  private String asset(String path)
  {
    try (InputStream in = mActivity.getAssets().open(path))
    {
      final ByteArrayOutputStream out = new ByteArrayOutputStream();
      final byte[] b = new byte[8192];
      for (int n; (n = in.read(b)) > 0;)
        out.write(b, 0, n);
      return out.toString("UTF-8");
    }
    catch (IOException e)
    {
      return "";
    }
  }

  /** Called from the page, on a thread of the WebView. It outlives each screen, as the page does. */
  private static final class Bridge
  {
    private interface Act
    {
      void on(WebPanel p);
    }

    private static void run(Act act)
    {
      new Handler(Looper.getMainLooper()).post(() -> {
        if (sCurrent != null)
          act.on(sCurrent);
      });
    }

    @JavascriptInterface
    public void route(String json)
    {
      run(p -> p.mHost.route(json));
    }

    @JavascriptInterface
    public void follow(String json)
    {
      run(p -> p.mHost.follow(json));
    }

    @JavascriptInterface
    public void importGpx(String name, String text)
    {
      run(p -> p.mHost.importGpx(name, text));
    }

    /** The map's theme, so the pane is dark exactly when the map is. */
    @JavascriptInterface
    public boolean isNight()
    {
      return sNight;
    }
  }
}

package app.organicmaps.sdk.sound;

import android.content.Context;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.ToneGenerator;
import android.os.SystemClock;
import android.util.Log;
import androidx.annotation.NonNull;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Arabic voice for a screen that has no voice engine of its own, or one without Arabic: the voice of Google, as in
 * the first application. A sentence is cut into the distance, the turn and the street; each piece is kept on the disk,
 * so that the distances and the turns are also said where there is no internet.
 */
final class NetVoice
{
  static final String TAG = "dk-voice";
  private static final String ADDRESS =
      "https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl=ar&ttsspeed=0.95&q=";
  // A turn that could not be said in this time is already behind the car.
  private static final long STALE_MS = 9_000;

  private static final Pattern DISTANCE = Pattern.compile(
      "^((?:بعد .*?(?:متراً|مترًا|متر|كيلومترات|كيلومترين ونصف|كيلومترين|كيلومتر ونصف|كيلومتر واحد)|في نهاية الطريق))[ ،.]+(.+)$");
  private static final Pattern STREET = Pattern.compile("^(.+?) (إلى (?!الأمام|أقصى).+)$");

  private static final String[] COMMON = {
      "بعد خمسين متراً", "بعد مئة متر", "بعد مئتي متر", "بعد مئتين وخمسين متراً", "بعد ثلاثمئة متر", "بعد أربعمئة متر",
      "بعد خمسمئة متر", "بعد ستمئة متر", "بعد سبعمئة متر", "بعد سبعمئة وخمسين مترًا", "بعد ثمانمئة متر",
      "بعد تسعمئة متر", "بعد كيلومتر واحد", "بعد كيلومتر ونصف", "بعد كيلومترين", "بعد كيلومترين ونصف",
      "بعد ثلاثة كيلومترات", "الزم اليمين", "انعطف يميناً", "إلى أقصى اليمين", "الزم اليسار", "انعطف يسارًا",
      "إلى أقصى اليسار", "استدر للعودة", "استمر إلى الأمام", "خروج", "اخرج من الدوار", "سوف تصل", "لقد وصلت",
      "إعادة حساب المسار", "في نهاية الطريق", "عند الدوار. اسلك المخرج الأول", "عند الدوار. اسلك المخرج الثاني",
      "عند الدوار. اسلك المخرج الثالث", "عند الدوار. اسلك المخرج الرابع", "الكاميرا أمامك", "ثم", "بعد أكثر من ثلاثة كيلومترات"};

  interface Focus
  {
    void take();
    void leave();
  }

  private final ExecutorService mQueue = Executors.newSingleThreadExecutor();
  private final ExecutorService mLoader = Executors.newSingleThreadExecutor();
  private final File mDir;
  private final Focus mFocus;
  private volatile int mTurn;
  private volatile MediaPlayer mPlayer;
  private boolean mStocked;

  NetVoice(@NonNull Context context, @NonNull Focus focus)
  {
    mDir = new File(context.getFilesDir(), "voice");
    mFocus = focus;
  }

  @NonNull
  static List<String> pieces(@NonNull String text)
  {
    final List<String> out = new ArrayList<>();
    String rest = text.trim();
    if (rest.startsWith("ثم "))
    {
      out.add("ثم");
      rest = rest.substring(3);
    }
    final Matcher d = DISTANCE.matcher(rest);
    if (d.matches())
    {
      out.add(d.group(1));
      rest = d.group(2);
    }
    final Matcher s = STREET.matcher(rest);
    if (s.matches())
    {
      out.add(clean(s.group(1)));
      rest = s.group(2);
    }
    out.add(clean(rest));
    return out;
  }

  @NonNull
  private static String clean(@NonNull String s)
  {
    return s.replaceAll("[.،; ]+$", "").replace(";", "،").trim();
  }

  void speak(@NonNull String text, float volume)
  {
    final int turn = mTurn;
    final long asked = SystemClock.elapsedRealtime();
    mQueue.execute(() -> {
      if (turn != mTurn || SystemClock.elapsedRealtime() - asked > STALE_MS)
        return;
      final List<File> files = new ArrayList<>();
      for (String p : pieces(text))
      {
        final File f = load(p, 1);
        if (f != null)
          files.add(f);
      }
      if (turn != mTurn || SystemClock.elapsedRealtime() - asked > STALE_MS)
        return;
      Log.i(TAG, "net says: " + text + " pieces " + files.size());
      mFocus.take();
      try
      {
        if (files.isEmpty())
          tone(volume); // No voice here: at least a sign to look at the screen.
        for (File f : files)
          if (turn == mTurn)
            play(f, volume);
      }
      finally
      {
        mFocus.leave();
      }
    });
    stock();
  }

  void stop()
  {
    mTurn++;
    final MediaPlayer p = mPlayer;
    if (p != null)
      try
      {
        p.setVolume(0, 0);
      }
      catch (IllegalStateException ignored)
      {}
  }

  /** The distances and the turns are fetched once, slowly, for the roads without internet. */
  synchronized void stock()
  {
    if (mStocked)
      return;
    mStocked = true;
    mLoader.execute(() -> {
      int failed = 0;
      for (String s : COMMON)
      {
        if (file(s).length() > 0)
          continue;
        failed = load(s, 1) == null ? failed + 1 : 0;
        if (failed == 3)
        {
          mStocked = false; // No internet now: again with the next sentence.
          return;
        }
        SystemClock.sleep(1200);
      }
      Log.i(TAG, "the common sentences are on the disk");
    });
  }

  @NonNull
  private File file(@NonNull String text)
  {
    try
    {
      final byte[] h = MessageDigest.getInstance("MD5").digest(text.getBytes("UTF-8"));
      return new File(mDir, new BigInteger(1, h).toString(16) + ".mp3");
    }
    catch (java.security.NoSuchAlgorithmException | java.io.UnsupportedEncodingException e)
    {
      return new File(mDir, text.hashCode() + ".mp3");
    }
  }

  private File load(@NonNull String text, int retries)
  {
    final File f = file(text);
    if (f.length() > 0)
      return f;
    if (text.isEmpty() || text.length() > 190)
      return null;
    for (int i = 0; i <= retries; i++)
    {
      final File part = new File(mDir, f.getName() + "." + Thread.currentThread().getId());
      try
      {
        mDir.mkdirs();
        final HttpURLConnection c = (HttpURLConnection) new URL(ADDRESS + URLEncoder.encode(text, "UTF-8")).openConnection();
        c.setConnectTimeout(4000);
        c.setReadTimeout(4000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0");
        if (c.getResponseCode() != 200)
          throw new IOException("HTTP " + c.getResponseCode());
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(part))
        {
          final byte[] b = new byte[8192];
          for (int n; (n = in.read(b)) > 0;)
            out.write(b, 0, n);
        }
        if (part.length() > 500 && part.renameTo(f))
          return f;
      }
      catch (IOException e)
      {
        Log.w(TAG, "voice of «" + text + "»: " + e);
      }
      part.delete();
    }
    return null;
  }

  private void play(@NonNull File f, float volume)
  {
    final CountDownLatch done = new CountDownLatch(1);
    final MediaPlayer p = new MediaPlayer();
    try
    {
      p.setAudioAttributes(AudioFocusManager.AUDIO_ATTRIBUTES);
      p.setDataSource(f.getPath());
      p.setOnCompletionListener(x -> done.countDown());
      p.setOnErrorListener((x, what, extra) -> {
        Log.w(TAG, "player " + what + " " + extra);
        f.delete();
        done.countDown();
        return true;
      });
      p.prepare();
      p.setVolume(volume, volume);
      mPlayer = p;
      p.start();
      done.await(15, TimeUnit.SECONDS);
    }
    catch (IOException | IllegalStateException e)
    {
      Log.w(TAG, "player", e);
      f.delete();
    }
    catch (InterruptedException ignored)
    {}
    finally
    {
      mPlayer = null;
      p.release();
    }
  }

  private static void tone(float volume)
  {
    try
    {
      final ToneGenerator t = new ToneGenerator(AudioManager.STREAM_MUSIC, Math.max(1, Math.round(volume * 100)));
      t.startTone(ToneGenerator.TONE_PROP_BEEP2, 400);
      SystemClock.sleep(500);
      t.release();
    }
    catch (RuntimeException e)
    {
      Log.w(TAG, "tone", e);
    }
  }
}

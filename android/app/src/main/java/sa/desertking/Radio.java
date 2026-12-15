package sa.desertking;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import app.organicmaps.MwmApplication;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * «اللاسلكي»: everyone on the same frequency hears and reads the others, over the internet. The same
 * channel and messages as the iPhone app, so both talk to each other: a transmission goes out in
 * pieces of four seconds while the button is held. One object for the life of the app; what it holds
 * is used on the UI thread only, except where said.
 */
public final class Radio
{
  public static final class Member
  {
    public String name = "؟";
    public double lat = Double.NaN;
    public double lon = Double.NaN;
    public long seen;
  }

  public static final class Message
  {
    public String id = "";
    public String name = "";
    public String text = "";
    /** File with µ-law sound, or empty. */
    public String voice = "";
    public double seconds;
    public long at;
    public boolean mine;
    public boolean failed;
    public double lat = Double.NaN;
    public double lon = Double.NaN;
    public String place = "";

    public boolean hasPlace()
    {
      return !Double.isNaN(lat) && !Double.isNaN(lon);
    }
  }

  public interface Listener
  {
    void onRadioChanged();
  }

  // The owner's own free channel service, as in the iPhone app; the key can only send and read messages.
  private static final String REST = "https://rest.ably.io/channels/";
  private static final String LIVE = "https://realtime.ably.io/sse?v=2&key=";
  private static final long AWAY = 400_000;
  private static final int PIECE_SECONDS = 4;
  private static final int MAX_TALK = 60_000;
  private static final int KEEP_MESSAGES = 150;

  @SuppressLint("StaticFieldLeak") // The application itself.
  private static Radio sSelf;

  private final Context mContext;
  private final SharedPreferences mPrefs;
  private final Handler mUi = new Handler(Looper.getMainLooper());
  private final ExecutorService mSender = Executors.newSingleThreadExecutor(); // Keeps the order of the pieces.
  private final Set<Listener> mListeners = new CopyOnWriteArraySet<>();
  private final Map<String, Member> mMembers = new HashMap<>();
  private final Map<String, Long> mGreeted = new HashMap<>();
  private final Map<String, Boolean> mSeenIds = new LinkedHashMap<>();
  private final Map<String, String[]> mVoiceParts = new HashMap<>();
  private final List<Message> mMessages = new ArrayList<>();
  private String mMessagesOf = "";
  private int mUnread;

  private volatile Connection mConnection;
  private boolean mOnline;
  private String mError = "";
  private long mPushed;

  // Who holds the channel: the first one to press.
  private String mFloorId = "";
  private String mFloorName = "";
  private long mFloorUntil;

  private final LinkedBlockingQueue<Runnable> mSounds = new LinkedBlockingQueue<>();
  private volatile String mTalker = "";
  private volatile boolean mPlaying;
  @Nullable
  private volatile Recording mRecording;
  private String mTransmission = "";
  private long mMyTalkAt;

  public static synchronized Radio get(@NonNull Context c)
  {
    if (sSelf == null)
      sSelf = new Radio(c.getApplicationContext());
    return sSelf;
  }

  private Radio(Context c)
  {
    mContext = c;
    mPrefs = FloatService.prefs(c);
    final Thread player = new Thread(() -> {
      while (true)
      {
        try
        {
          mSounds.take().run();
        }
        catch (InterruptedException e)
        {
          return;
        }
        catch (RuntimeException ignored)
        {
          // This sound could not be played; the next may.
        }
      }
    }, "dk-radio-sound");
    player.setDaemon(true);
    player.start();
  }

  // ---------------------------------------------------------------- settings

  public boolean isOn()
  {
    return mPrefs.getBoolean("radio_on", false) && !topic().isEmpty();
  }

  public String text(String key)
  {
    return mPrefs.getString(key, "");
  }

  public void setText(String key, String value)
  {
    mPrefs.edit().putString(key, value.trim()).apply();
    if (mPrefs.getBoolean("radio_on", false))
      restart();
    changed();
  }

  public String frequency()
  {
    return text("radio_freq");
  }

  public String myName()
  {
    final String n = text("radio_name");
    return n.isEmpty() ? "السيارة" : n;
  }

  public boolean isToggle()
  {
    return mPrefs.getBoolean("radio_toggle", false);
  }

  public void setToggle(boolean on)
  {
    mPrefs.edit().putBoolean("radio_toggle", on).apply();
    changed();
  }

  public float boost()
  {
    return mPrefs.getFloat("radio_boost", 3);
  }

  public void setBoost(float v)
  {
    mPrefs.edit().putFloat("radio_boost", v).apply();
  }

  public boolean isButtonOnMap()
  {
    return mPrefs.getBoolean("radio_button", true);
  }

  public void setButtonOnMap(boolean on)
  {
    mPrefs.edit().putBoolean("radio_button", on).apply();
    changed();
  }

  /** The same name of the channel as the iPhone app makes from the same frequency and code. */
  private String topic()
  {
    final String f = latin(text("radio_freq")).replaceAll("[^0-9a-zA-Z.]", "").replace('.', '_');
    final String pin = latin(text("radio_pin")).replaceAll("[^0-9a-zA-Z]", "");
    return f.isEmpty() ? "" : "dkr-" + f + (pin.isEmpty() ? "" : "-" + pin);
  }

  /** Arabic digits of the keyboard are the same frequency as Latin ones. */
  static String latin(String s)
  {
    final StringBuilder b = new StringBuilder();
    for (char c : s.toCharArray())
      b.append(c >= '٠' && c <= '٩' ? (char) (c - '٠' + '0') : c == '٫' || c == '،' || c == ',' ? '.' : c);
    return b.toString();
  }

  String deviceId()
  {
    String id = mPrefs.getString("device_id", "");
    if (id.isEmpty())
    {
      id = random();
      mPrefs.edit().putString("device_id", id).apply();
    }
    return id;
  }

  private static String random()
  {
    final Random r = new Random();
    final StringBuilder b = new StringBuilder();
    for (int i = 0; i < 8; i++)
      b.append("abcdefghijklmnopqrstuvwxyz0123456789".charAt(r.nextInt(36)));
    return b.toString();
  }

  /** @return false when there is no frequency yet. */
  public boolean setOn(boolean on)
  {
    if (on && topic().isEmpty())
      return false;
    if (!on)
      signal(json("t", "bye"), null);
    mPrefs.edit().putBoolean("radio_on", on).apply();
    restart();
    changed();
    return true;
  }

  // ---------------------------------------------------------------- state

  public void addListener(Listener l)
  {
    mListeners.add(l);
  }

  public void removeListener(Listener l)
  {
    mListeners.remove(l);
  }

  private void changed()
  {
    for (Listener l : mListeners)
      l.onRadioChanged();
  }

  public boolean isOnline()
  {
    return isOn() && mOnline;
  }

  public boolean isTalking()
  {
    return mRecording != null;
  }

  /** The name of the one who talks now, or empty. */
  public String talker()
  {
    if (!mTalker.isEmpty())
      return mTalker;
    return busy() ? mFloorName : "";
  }

  private boolean busy()
  {
    return !mFloorId.isEmpty() && mFloorUntil > now();
  }

  @NonNull
  public List<Member> members()
  {
    final List<Member> l = new ArrayList<>();
    for (Member m : mMembers.values())
      if (m.seen > now() - AWAY)
        l.add(m);
    return l;
  }

  @NonNull
  public String state()
  {
    if (!isOn())
      return "مغلق";
    if (isTalking())
      return "على الهواء…";
    if (!talker().isEmpty())
      return talker() + " يتكلم";
    if (!mOnline)
      return mError.isEmpty() ? "يتصل…" : mError;
    final int n = members().size();
    return n == 0 ? "متصل، بانتظار من يدخل التردد" : "متصل، ومعك على التردد: " + n;
  }

  private static long now()
  {
    return System.currentTimeMillis();
  }

  // ---------------------------------------------------------------- connection

  /** Called when the map opens, and after each change of the settings. */
  public void start()
  {
    if (isOn() && mConnection == null)
      restart();
    else if (isOn())
      RadioService.update(mContext, true);
  }

  private void restart()
  {
    final Connection old = mConnection;
    mConnection = null;
    if (old != null)
      old.close();
    mOnline = false;
    mError = "";
    mMembers.clear();
    mGreeted.clear();
    mFloorUntil = 0;
    loadMessages();
    mUi.removeCallbacks(mBeat);
    RadioService.update(mContext, isOn());
    if (!isOn())
      return;
    final Connection c = new Connection(topic());
    mConnection = c;
    c.start();
    mUi.postDelayed(mBeat, 120_000);
  }

  private final Runnable mBeat = new Runnable() {
    @Override
    public void run()
    {
      hello("hello");
      changed(); // Someone may have left.
      mUi.postDelayed(this, 120_000);
    }
  };

  private static String key()
  {
    final byte[] b = Base64.decode("NENNeFRHOU95b000UlZpMHpZN01JbzlMT01OVVRaMEtPdjVuXzNETmZpQjpRcXFBTFcuQXprcHE5",
                                   Base64.DEFAULT);
    return new StringBuilder(new String(b, StandardCharsets.ISO_8859_1)).reverse().toString();
  }

  private static String encode(String s)
  {
    try
    {
      return URLEncoder.encode(s, "UTF-8");
    }
    catch (IOException e)
    {
      throw new IllegalStateException(e);
    }
  }

  /** The live stream of the channel, opened again after each break. */
  private final class Connection extends Thread
  {
    private final String mTopic;
    private volatile boolean mClosed;
    private volatile HttpURLConnection mHttp;
    private String mLast = "";

    Connection(String topic)
    {
      super("dk-radio");
      setDaemon(true);
      mTopic = topic;
    }

    void close()
    {
      mClosed = true;
      final HttpURLConnection http = mHttp;
      // Closing waits for the network, which the UI thread may not.
      new Thread(() -> {
        if (http != null)
          http.disconnect();
        interrupt();
      }).start();
    }

    @Override
    public void run()
    {
      history();
      int failures = 0;
      while (!mClosed)
      {
        String error = "لا يوجد اتصال، أعيد المحاولة…";
        try
        {
          final HttpURLConnection http =
              (HttpURLConnection) new URL(LIVE + encode(key()) + "&clientId=" + encode(deviceId())
                                          + "&channels=" + encode(mTopic)
                                          + (mLast.isEmpty() ? "" : "&lastEvent=" + encode(mLast)))
                  .openConnection();
          mHttp = http;
          http.setConnectTimeout(15_000);
          http.setReadTimeout(90_000);
          http.setRequestProperty("Accept", "text/event-stream");
          if (http.getResponseCode() != 200)
          {
            error = "الخادم رفض الاتصال (" + http.getResponseCode() + ")";
            mLast = "";
          }
          else
          {
            failures = 0;
            mUi.post(() -> {
              if (mConnection != this)
                return;
              mOnline = true;
              mError = "";
              hello("hello");
              changed();
            });
            read(http.getInputStream());
            error = "";
          }
          http.disconnect();
        }
        catch (IOException | RuntimeException ignored)
        {
          // Without internet, or the line was cut: again below.
        }
        if (mClosed)
          return;
        final String shown = error;
        mUi.post(() -> {
          if (mConnection != this)
            return;
          mOnline = false;
          mError = shown;
          changed();
        });
        try
        {
          sleep(Math.min(30_000, 2_000L << Math.min(4, failures++)));
        }
        catch (InterruptedException e)
        {
          if (mClosed)
            return;
        }
      }
    }

    private void read(InputStream in) throws IOException
    {
      final BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
      final StringBuilder data = new StringBuilder();
      for (String line; !mClosed && (line = r.readLine()) != null;)
      {
        if (line.startsWith("id:"))
          mLast = line.substring(3).trim();
        else if (line.startsWith("data:"))
          data.append(line.substring(5).trim());
        else if (line.isEmpty() && data.length() > 0)
        {
          final String all = data.toString();
          data.setLength(0);
          try
          {
            deliver(new JSONObject(all), true);
          }
          catch (JSONException ignored)
          {
            // Not a message of the radio.
          }
        }
      }
    }

    /** What was written while this device was away (the channel keeps it for some hours). */
    private void history()
    {
      try
      {
        final JSONArray a = new JSONArray(request(
            "GET", REST + encode(mTopic) + "/messages?direction=backwards&limit=100&start=" + (now() - 12 * 3600_000L),
            null));
        for (int i = a.length() - 1; i >= 0; i--)
          deliver(a.getJSONObject(i), false);
      }
      catch (IOException | JSONException | RuntimeException ignored)
      {
        // The live stream follows anyway.
      }
    }

    private void deliver(JSONObject m, boolean live)
    {
      mUi.post(() -> {
        if (mConnection == this)
          onMessage(m, live);
      });
    }
  }

  private String request(String method, String url, @Nullable String body) throws IOException
  {
    final HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
    try
    {
      c.setConnectTimeout(12_000);
      c.setReadTimeout(15_000);
      c.setRequestMethod(method);
      c.setRequestProperty("X-Ably-Version", "2");
      c.setRequestProperty("Authorization", "Basic " + base64(key().getBytes(StandardCharsets.UTF_8)));
      // The key serves only devices that say who they are, for reading too.
      c.setRequestProperty("X-Ably-ClientId", base64(deviceId().getBytes(StandardCharsets.UTF_8)));
      if (body != null)
      {
        c.setRequestProperty("Content-Type", "application/json");
        c.setDoOutput(true);
        try (OutputStream o = c.getOutputStream())
        {
          o.write(body.getBytes(StandardCharsets.UTF_8));
        }
      }
      final int code = c.getResponseCode();
      if (code >= 300)
        throw new IOException("HTTP " + code);
      final ByteArrayOutputStream out = new ByteArrayOutputStream();
      try (InputStream in = c.getInputStream())
      {
        final byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0;)
          out.write(b, 0, n);
      }
      return out.toString("UTF-8");
    }
    finally
    {
      c.disconnect();
    }
  }

  private static String base64(byte[] b)
  {
    return Base64.encodeToString(b, Base64.NO_WRAP);
  }

  // ---------------------------------------------------------------- sending

  public interface Sent
  {
    void on(boolean ok);
  }

  private static JSONObject json(Object... pairs)
  {
    final JSONObject j = new JSONObject();
    try
    {
      for (int i = 0; i < pairs.length; i += 2)
        j.put((String) pairs[i], pairs[i + 1]);
    }
    catch (JSONException e)
    {
      throw new IllegalArgumentException(e);
    }
    return j;
  }

  /**
   * Android writes «/» as «\\/». Silence is a long row of «/» in base64, and inside the second JSON each
   * would become four bytes: more than a message of the channel may hold.
   */
  private static String compact(String json)
  {
    return json.replace("\\/", "/");
  }

  private void publish(String channel, String name, String data, @Nullable JSONObject extras, int tries,
                       @Nullable Sent sent)
  {
    final JSONObject body = json("name", name, "data", compact(data), "clientId", deviceId());
    if (extras != null)
      try
      {
        body.put("extras", extras);
      }
      catch (JSONException e)
      {
        throw new IllegalArgumentException(e);
      }
    mSender.execute(() -> {
      boolean ok = false;
      for (int i = 0; i < tries && !ok; i++)
      {
        try
        {
          if (i > 0)
            Thread.sleep(1500L * i);
          request("POST", REST + encode(channel) + "/messages", compact(body.toString()));
          ok = true;
        }
        catch (IOException ignored)
        {
          // Once more, or reported.
        }
        catch (InterruptedException e)
        {
          break;
        }
      }
      final boolean result = ok;
      if (sent != null)
        mUi.post(() -> sent.on(result));
    });
  }

  private void signal(JSONObject o, @Nullable Sent sent)
  {
    final String topic = topic();
    if (topic.isEmpty())
    {
      if (sent != null)
        sent.on(false);
      return;
    }
    try
    {
      o.put("k", "dkr2").put("from", deviceId()).put("n", myName());
    }
    catch (JSONException e)
    {
      throw new IllegalArgumentException(e);
    }
    publish(topic, "sig", o.toString(), null, 3, sent);
  }

  /** Where this car is, or null. */
  @Nullable
  Location position()
  {
    return MwmApplication.from(mContext).getLocationHelper().getSavedLocation();
  }

  private static double round(double v, double parts)
  {
    return Math.round(v * parts) / parts;
  }

  private void putPosition(JSONObject o)
  {
    final Location l = position();
    if (l == null)
      return;
    try
    {
      o.put("lat", round(l.getLatitude(), 1e5)).put("lon", round(l.getLongitude(), 1e5));
    }
    catch (JSONException e)
    {
      throw new IllegalArgumentException(e);
    }
  }

  private void hello(String kind)
  {
    final JSONObject o = json("t", kind);
    putPosition(o);
    signal(o, null);
  }

  /** A notification on the iPhones of the frequency, where the app is closed. */
  private void push(String title, String body)
  {
    publish("push:" + topic(), "n", "",
            json("push", json("notification", json("title", title, "body", body), "data", json("kind", "chat"))), 1, null);
  }

  // ---------------------------------------------------------------- receiving

  private void onMessage(JSONObject m, boolean live)
  {
    final String id = m.optString("id");
    if (!id.isEmpty())
    {
      if (mSeenIds.put(id, true) != null)
        return;
      if (mSeenIds.size() > 600)
        mSeenIds.remove(mSeenIds.keySet().iterator().next());
    }
    final long at = m.optLong("timestamp", now());
    try
    {
      final Object raw = m.opt("data");
      final JSONObject d = raw instanceof JSONObject ? (JSONObject) raw : new JSONObject(String.valueOf(raw));
      switch (m.optString("name"))
      {
      case "sig": onSignal(d, id, at, live); break;
      case "clip":
        if (live)
          onPiece(d);
        break;
      case "vn": onVoicePart(d, at, live); break;
      default: break;
      }
    }
    catch (JSONException ignored)
    {
      // Not a message of the radio.
    }
    changed();
  }

  private void onSignal(JSONObject d, String id, long at, boolean live)
  {
    final String from = d.optString("from");
    final String type = d.optString("t");
    final boolean mine = from.equals(deviceId());
    if (!"dkr2".equals(d.optString("k")))
      return;
    if ("chat".equals(type))
    {
      if (!mine)
        onChat(d, id, at, live);
      return;
    }
    if (mine)
    {
      if ("talk".equals(type) && d.optInt("on") == 1 && d.optString("tx").equals(mTransmission))
        mMyTalkAt = at;
      return;
    }
    if (!live || from.isEmpty() || !d.optString("to", deviceId()).equals(deviceId()))
      return;

    if ("bye".equals(type))
    {
      mMembers.remove(from);
      return;
    }
    Member who = mMembers.get(from);
    if (who == null)
      mMembers.put(from, who = new Member());
    who.seen = now();
    if (!d.optString("n").isEmpty())
      who.name = d.optString("n");
    if (!d.isNull("lat") && !d.isNull("lon"))
    {
      who.lat = d.optDouble("lat");
      who.lon = d.optDouble("lon");
    }
    switch (type)
    {
    case "hello":
      // One answer for a newcomer is enough: each message counts in the free channel.
      final Long greeted = mGreeted.get(from);
      if (greeted == null || now() - greeted > 3600_000)
      {
        mGreeted.put(from, now());
        hello("here");
      }
      break;
    case "talk": onTalk(d, from, who.name, at); break;
    case "sos":
      if (!Double.isNaN(who.lat) && !d.isNull("lat"))
        Alerts.sos(mContext, who.name, who.lat, who.lon, d.isNull("bat") ? -1 : d.optInt("bat", -1),
                   d.optBoolean("old"));
      break;
    case "sosoff": Alerts.sosOver(mContext, who.name); break;
    default: break;
    }
  }

  private void onTalk(JSONObject d, String from, String name, long at)
  {
    if (d.optInt("on") == 1)
    {
      hold(from, name);
      // Both pressed at once: the one whom the server heard first keeps the channel.
      if (isTalking() && mMyTalkAt != 0 && at < mMyTalkAt)
      {
        stopTalking(true);
        Alerts.toast(mContext, name + " بدأ قبلك، القناة له الآن");
      }
    }
    else if (from.equals(mFloorId))
      hold(from, name, mPlaying || !mSounds.isEmpty() ? 6000 : 400);
  }

  private void hold(String from, String name)
  {
    hold(from, name, 9000);
  }

  private void hold(String from, String name, long time)
  {
    mFloorId = from;
    mFloorName = name;
    mFloorUntil = now() + time;
    mUi.postDelayed(this::changed, time + 100);
  }

  private void onPiece(JSONObject d) throws JSONException
  {
    final JSONObject m = d.getJSONObject("m");
    if (!"dkr1".equals(m.optString("k")) || m.optString("dev").equals(deviceId()))
      return;
    final String name = m.optString("n", "؟");
    final boolean last = m.optInt("last", 1) != 0;
    final boolean first = m.optInt("s") == 0;
    final int rate = d.optInt("r", VoiceCodec.RATE);
    final byte[] sound = Base64.decode(d.getString("a"), Base64.DEFAULT);
    hold(m.optString("dev"), name, last ? 2500 : 9000);
    mSounds.add(() -> {
      while (isTalking())
        pause(200);
      mPlaying = true;
      mTalker = name;
      mUi.post(this::changed);
      focus(true);
      if (first)
        play(VoiceCodec.beeps(950, 70, 35, 1350, 70, 60), VoiceCodec.RATE);
      play(VoiceCodec.decode(sound), rate);
      if (last)
        play(VoiceCodec.beeps(1250, 120, 80, 1250, 120, 0), VoiceCodec.RATE);
      mPlaying = false;
      if (last)
        mTalker = "";
      if (mSounds.isEmpty())
        // In the middle of a transmission the others on the speakers wait for the next piece.
        mUi.postDelayed(() -> {
          if (mSounds.isEmpty() && !mPlaying && !isTalking())
          {
            mTalker = "";
            focus(false);
            changed();
          }
        }, last ? 300 : 6000);
      mUi.post(this::changed);
    });
  }

  // ---------------------------------------------------------------- sound

  private static void pause(long ms)
  {
    try
    {
      Thread.sleep(ms);
    }
    catch (InterruptedException e)
    {
      Thread.currentThread().interrupt();
    }
  }

  /** Waits until the sound has ended. Not on the UI thread. */
  private void play(short[] pcm, int rate)
  {
    if (pcm.length == 0)
      return;
    final int least = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
    final AudioTrack t = new AudioTrack(
        new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build(),
        new AudioFormat.Builder()
            .setSampleRate(rate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build(),
        Math.max(least, 8192), AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
    try
    {
      final long begin = now();
      t.play();
      t.write(pcm, 0, pcm.length);
      t.stop(); // Plays what was written to its end.
      pause(Math.max(0, pcm.length * 1000L / rate - (now() - begin)) + 60);
    }
    finally
    {
      t.release();
    }
  }

  private boolean mFocused;

  /** The music is lowered while someone talks. */
  @SuppressWarnings("deprecation") // The newer form needs Android 8.
  private synchronized void focus(boolean on)
  {
    if (mFocused == on)
      return;
    mFocused = on;
    final AudioManager a = (AudioManager) mContext.getSystemService(Context.AUDIO_SERVICE);
    if (a == null)
      return;
    if (on)
      a.requestAudioFocus(mFocusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
    else
      a.abandonAudioFocus(mFocusListener);
  }

  private final AudioManager.OnAudioFocusChangeListener mFocusListener = change -> {};

  void sound(int... beeps)
  {
    mSounds.add(() -> play(VoiceCodec.beeps(beeps), VoiceCodec.RATE));
  }

  public void playVoice(@NonNull Message m)
  {
    final File f = new File(m.voice);
    mSounds.add(() -> {
      try
      {
        focus(true);
        play(VoiceCodec.decode(read(f)), VoiceCodec.RATE);
      }
      catch (IOException e)
      {
        Alerts.toast(mContext, "الرسالة الصوتية لم تعد موجودة");
      }
      if (mSounds.isEmpty())
        focus(false);
    });
  }

  // ---------------------------------------------------------------- talking

  public boolean hasMicPermission()
  {
    return ContextCompat.checkSelfPermission(mContext, Manifest.permission.RECORD_AUDIO)
        == PackageManager.PERMISSION_GRANTED;
  }

  private interface Pieces
  {
    /** Called on the thread of the recording. */
    void on(byte[] ulaw, double seconds, boolean last);
  }

  private final class Recording extends Thread
  {
    private final Pieces mPieces;
    private volatile boolean mStop;
    volatile boolean mDrop;
    /** Loudest sample so far, for the test of the microphone. */
    volatile int mPeak;

    Recording(Pieces pieces)
    {
      super("dk-radio-mic");
      mPieces = pieces;
    }

    void end()
    {
      mStop = true;
    }

    @SuppressLint("MissingPermission") // Checked before it is started.
    @Override
    public void run()
    {
      for (int rate : new int[] {16_000, 44_100, 48_000, 8_000})
      {
        final int least =
            AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (least <= 0)
          continue;
        AudioRecord mic = null;
        try
        {
          mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
                                AudioFormat.ENCODING_PCM_16BIT, Math.max(least, rate / 2));
          if (mic.getState() != AudioRecord.STATE_INITIALIZED)
            continue;
          mic.startRecording();
          if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
            continue;
          record(mic, rate);
          return;
        }
        catch (RuntimeException ignored)
        {
          // Another rate may work.
        }
        finally
        {
          if (mic != null)
            mic.release();
        }
      }
      mUi.post(() -> {
        if (mRecording == this)
          stopTalking(true);
        Alerts.toast(mContext, "تعذّر فتح الميكروفون. قد يكون مشغولًا بمكالمة أو بالمساعد الصوتي");
      });
    }

    private void record(AudioRecord mic, int rate)
    {
      final VoiceCodec codec = new VoiceCodec(rate, boost());
      final short[] piece = new short[rate * PIECE_SECONDS];
      int n = 0;
      while (!mStop)
      {
        final int got = mic.read(piece, n, Math.min(rate / 20, piece.length - n));
        if (got < 0)
          break;
        for (int i = n; i < n + got; i++)
          mPeak = Math.max(mPeak, Math.abs(piece[i]));
        n += got;
        if (n == piece.length)
        {
          if (!mDrop)
            mPieces.on(codec.encode(piece, n), PIECE_SECONDS, false);
          n = 0;
        }
      }
      mic.stop();
      if (!mDrop)
        mPieces.on(codec.encode(piece, n), (double) n / rate, true);
    }
  }

  /** @return null when the transmission began, otherwise the reason why it did not. */
  @Nullable
  public String startTalking()
  {
    if (isTalking())
      return null;
    if (!isOn())
      return "شغّل اللاسلكي واكتب التردد أولًا";
    if (busy())
    {
      sound(300, 120, 60, 300, 120, 0);
      return mFloorName + " يتحدث الآن، انتظر حتى ينتهي";
    }
    final String topic = topic();
    final String transmission = random();
    final int[] number = {0};
    mTransmission = transmission;
    mMyTalkAt = 0;
    mRecording = new Recording((ulaw, seconds, last) -> {
      if (number[0] == 0 && seconds < 0.4)
        return; // Too short to say anything.
      final JSONObject m = json("k", "dkr1", "n", myName(), "dev", deviceId(), "tx", transmission, "s", number[0]++,
                                "last", last ? 1 : 0, "d", round(seconds, 10));
      putPosition(m);
      publish(topic, "clip", json("m", m, "r", VoiceCodec.RATE, "a", base64(ulaw)).toString(), null, 3, ok -> {
        if (!ok)
          Alerts.toast(mContext, "تعذّر إرسال جزء من كلامك. تحقق من الإنترنت");
      });
    });
    signal(json("t", "talk", "on", 1, "tx", transmission), null);
    if (now() - mPushed > 60_000)
    {
      mPushed = now();
      push("📻 " + myName(), "يتكلم على التردد " + frequency() + "، افتح التطبيق لتسمعه");
    }
    focus(true);
    mRecording.start();
    sound(1500, 110, 0);
    mUi.postDelayed(mTooLong, MAX_TALK);
    changed();
    return null;
  }

  private final Runnable mTooLong = () -> stopTalking(false);

  public void stopTalking()
  {
    stopTalking(false);
  }

  private void stopTalking(boolean drop)
  {
    final Recording r = mRecording;
    if (r == null)
      return;
    mRecording = null;
    mUi.removeCallbacks(mTooLong);
    r.mDrop = drop;
    r.end();
    signal(json("t", "talk", "on", 0, "tx", mTransmission), null);
    if (!drop)
      sound(1250, 120, 80, 1250, 120, 0);
    mUi.postDelayed(() -> {
      if (!isTalking() && mSounds.isEmpty() && !mPlaying)
        focus(false);
    }, 900);
    changed();
  }

  public interface MicResult
  {
    /** @param percent how loud the voice was; below 0 when the microphone did not open. */
    void on(int percent);
  }

  public void testMic(@NonNull MicResult result)
  {
    final boolean[] opened = {false};
    final Recording r = new Recording((ulaw, seconds, last) -> opened[0] |= seconds > 0.5);
    r.start();
    mUi.postDelayed(() -> {
      r.end();
      mUi.postDelayed(() -> result.on(opened[0] ? r.mPeak * 100 / 32768 : -1), 700);
    }, 4000);
  }

  // ---------------------------------------------------------------- messages

  @NonNull
  public List<Message> messages()
  {
    if (!topic().equals(mMessagesOf))
      loadMessages();
    return new ArrayList<>(mMessages);
  }

  public int unread()
  {
    return isOn() ? mUnread : 0;
  }

  public void markRead()
  {
    if (mUnread == 0)
      return;
    mUnread = 0;
    changed();
  }

  private File messagesFile()
  {
    final File dir = new File(mContext.getFilesDir(), "dk_radio");
    //noinspection ResultOfMethodCallIgnored
    dir.mkdirs();
    return new File(dir, topic() + ".json");
  }

  private static byte[] read(File f) throws IOException
  {
    final ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (InputStream in = new FileInputStream(f))
    {
      final byte[] b = new byte[16384];
      for (int n; (n = in.read(b)) > 0;)
        out.write(b, 0, n);
    }
    return out.toByteArray();
  }

  private static void write(File f, byte[] data) throws IOException
  {
    final File part = new File(f.getPath() + ".part");
    try (OutputStream out = new FileOutputStream(part))
    {
      out.write(data);
    }
    if (!part.renameTo(f))
      throw new IOException("rename");
  }

  private void loadMessages()
  {
    mMessages.clear();
    mMessagesOf = topic();
    mUnread = 0;
    try
    {
      final JSONArray a = new JSONArray(new String(read(messagesFile()), StandardCharsets.UTF_8));
      for (int i = 0; i < a.length(); i++)
      {
        final JSONObject j = a.getJSONObject(i);
        final Message m = new Message();
        m.id = j.optString("id");
        m.name = j.optString("n");
        m.text = j.optString("txt");
        m.voice = j.optString("voice");
        m.seconds = j.optDouble("d", 0);
        m.at = j.optLong("at");
        m.mine = j.optBoolean("me");
        m.failed = j.optBoolean("failed");
        m.lat = j.optDouble("lat");
        m.lon = j.optDouble("lon");
        m.place = j.optString("place");
        mMessages.add(m);
      }
    }
    catch (IOException | JSONException ignored)
    {
      // Nothing was written on this frequency yet.
    }
  }

  private void saveMessages()
  {
    while (mMessages.size() > KEEP_MESSAGES)
    {
      final Message old = mMessages.remove(0);
      if (!old.voice.isEmpty())
        //noinspection ResultOfMethodCallIgnored
        new File(old.voice).delete();
    }
    final JSONArray a = new JSONArray();
    for (Message m : mMessages)
    {
      final JSONObject j = json("id", m.id, "n", m.name, "txt", m.text, "voice", m.voice, "d", m.seconds, "at", m.at,
                                "me", m.mine, "failed", m.failed, "place", m.place);
      if (m.hasPlace())
        try
        {
          j.put("lat", m.lat).put("lon", m.lon);
        }
        catch (JSONException e)
        {
          throw new IllegalArgumentException(e);
        }
      a.put(j);
    }
    try
    {
      write(messagesFile(), a.toString().getBytes(StandardCharsets.UTF_8));
    }
    catch (IOException ignored)
    {
      // The messages stay until the app closes.
    }
  }

  /** @return false when it is there already. */
  private boolean add(Message m)
  {
    if (!topic().equals(mMessagesOf))
      loadMessages();
    for (Message x : mMessages)
      if (!m.id.isEmpty() && x.id.equals(m.id))
        return false;
    int at = mMessages.size();
    while (at > 0 && mMessages.get(at - 1).at > m.at)
      at--;
    mMessages.add(at, m);
    saveMessages();
    return true;
  }

  private void onChat(JSONObject d, String id, long at, boolean live)
  {
    final Message m = new Message();
    m.id = id;
    m.name = d.optString("n", "؟");
    m.text = d.optString("txt");
    m.at = at;
    final JSONObject loc = d.optJSONObject("loc");
    if (loc != null && !loc.isNull("lat") && !loc.isNull("lon"))
    {
      m.lat = loc.optDouble("lat");
      m.lon = loc.optDouble("lon");
      m.place = loc.optString("name");
    }
    arrived(m, live);
  }

  private void arrived(Message m, boolean live)
  {
    if (!add(m) || (!live && now() - m.at > 12 * 3600_000L))
      return;
    mUnread++;
    if (!live)
      return;
    sound(1100, 60, 40, 1500, 80, 0);
    if (m.hasPlace())
      Alerts.place(mContext, m.name, m.place, m.lat, m.lon);
    else
      Alerts.message(mContext, m.name, m.voice.isEmpty() ? m.text : "رسالة صوتية");
  }

  private void onVoicePart(JSONObject d, long at, boolean live) throws JSONException
  {
    final JSONObject m = d.getJSONObject("m");
    final String id = m.optString("id");
    final int of = m.optInt("of", 1);
    final int i = m.optInt("i");
    if (m.optString("dev").equals(deviceId()) || !id.matches("\\w{1,20}") || of < 1 || of > 60 || i < 0 || i >= of)
      return;
    String[] parts = mVoiceParts.get(id);
    if (parts == null || parts.length != of)
      mVoiceParts.put(id, parts = new String[of]);
    parts[i] = d.getString("a");
    final ByteArrayOutputStream all = new ByteArrayOutputStream();
    for (String p : parts)
    {
      if (p == null)
        return;
      final byte[] b = Base64.decode(p, Base64.DEFAULT);
      all.write(b, 0, b.length);
    }
    mVoiceParts.remove(id);
    final Message v = new Message();
    v.id = "vn" + id;
    v.name = m.optString("n", "؟");
    v.seconds = m.optDouble("d", 0);
    v.at = at;
    v.voice = keepVoice(id, all.toByteArray());
    arrived(v, live);
  }

  private String keepVoice(String id, byte[] ulaw)
  {
    final File f = new File(messagesFile().getParentFile(), "v_" + id + ".ulaw");
    try
    {
      write(f, ulaw);
    }
    catch (IOException ignored)
    {
      // Said when it is played.
    }
    return f.getPath();
  }

  private Message mine()
  {
    final Message m = new Message();
    m.id = "me" + random();
    m.name = myName();
    m.at = now();
    m.mine = true;
    return m;
  }

  private void send(Message m, JSONObject o, String note)
  {
    add(m);
    changed();
    signal(o, ok -> {
      if (ok)
        push("💬 " + myName(), note);
      else
      {
        m.failed = true;
        saveMessages();
        Alerts.toast(mContext, "لم تُرسل الرسالة. تحقق من الإنترنت");
        changed();
      }
    });
  }

  public void sendText(@NonNull String text)
  {
    final Message m = mine();
    m.text = text.length() > 1000 ? text.substring(0, 1000) : text;
    final JSONObject o = json("t", "chat", "txt", m.text);
    final GoogleLinks.Result r = GoogleLinks.parse(m.text);
    if (r != null && !r.route)
    {
      m.lat = r.dest.lat;
      m.lon = r.dest.lon;
      m.place = r.dest.name;
      putPlace(o, m);
    }
    send(m, o, m.text);
  }

  public void sendPlace(double lat, double lon, @NonNull String name)
  {
    final Message m = mine();
    m.lat = lat;
    m.lon = lon;
    m.place = name.length() > 80 ? name.substring(0, 80) : name;
    final JSONObject o = json("t", "chat", "txt", "");
    putPlace(o, m);
    send(m, o, "أرسل موقعًا: " + m.place);
  }

  private static void putPlace(JSONObject o, Message m)
  {
    try
    {
      o.put("loc", json("lat", round(m.lat, 1e6), "lon", round(m.lon, 1e6), "name", m.place));
    }
    catch (JSONException e)
    {
      throw new IllegalArgumentException(e);
    }
  }

  @Nullable
  private Recording mNote;

  /** «رسالة صوتية»: kept with the messages of the frequency, unlike a transmission. */
  public void startNote()
  {
    if (mNote != null || isTalking() || !isOn())
      return;
    final List<byte[]> parts = new ArrayList<>();
    final double[] seconds = {0};
    final String topic = topic();
    mNote = new Recording((ulaw, length, last) -> {
      parts.add(ulaw);
      seconds[0] += length;
      if (last)
        mUi.post(() -> sendNote(topic, parts, seconds[0]));
    });
    mNote.start();
    sound(1500, 110, 0);
    mUi.postDelayed(mNoteTooLong, 120_000);
    changed();
  }

  private final Runnable mNoteTooLong = this::stopNote;

  public boolean isNoting()
  {
    return mNote != null;
  }

  public void stopNote()
  {
    mUi.removeCallbacks(mNoteTooLong);
    if (mNote != null)
      mNote.end();
    mNote = null;
    changed();
  }

  private void sendNote(String topic, List<byte[]> parts, double seconds)
  {
    if (seconds < 0.6)
    {
      Alerts.toast(mContext, "اضغط الميكروفون، تكلّم، ثم اضغطه مرة ثانية للإرسال");
      return;
    }
    final String id = random();
    final ByteArrayOutputStream all = new ByteArrayOutputStream();
    for (byte[] p : parts)
      all.write(p, 0, p.length);
    final Message m = mine();
    m.seconds = round(seconds, 10);
    m.voice = keepVoice(id, all.toByteArray());
    add(m);
    changed();
    final boolean[] failed = {false};
    for (int i = 0; i < parts.size(); i++)
    {
      final boolean last = i == parts.size() - 1;
      publish(topic, "vn",
              json("m", json("n", myName(), "dev", deviceId(), "d", m.seconds, "id", id, "i", i, "of", parts.size()), "r",
                   VoiceCodec.RATE, "a", base64(parts.get(i)))
                  .toString(),
              null, 3, ok -> {
                failed[0] |= !ok;
                if (!last)
                  return;
                if (!failed[0])
                  push("🎤 " + myName(), "رسالة صوتية على التردد " + frequency());
                else
                {
                  m.failed = true;
                  saveMessages();
                  Alerts.toast(mContext, "لم تُرسل الرسالة الصوتية. تحقق من الإنترنت");
                  changed();
                }
              });
    }
  }

  // ---------------------------------------------------------------- SOS

  public void sendSos(int battery, @NonNull Sent sent)
  {
    final Location l = position();
    final JSONObject o = json("t", "sos", "at", now());
    try
    {
      o.put("lat", l == null ? JSONObject.NULL : round(l.getLatitude(), 1e6));
      o.put("lon", l == null ? JSONObject.NULL : round(l.getLongitude(), 1e6));
      o.put("acc", l == null ? JSONObject.NULL : Math.round(l.getAccuracy()));
      o.put("old", l == null || now() - l.getTime() > 120_000);
      o.put("bat", battery < 0 ? JSONObject.NULL : battery);
    }
    catch (JSONException e)
    {
      throw new IllegalArgumentException(e);
    }
    signal(o, sent);
  }

  public void cancelSos(@NonNull Sent sent)
  {
    signal(json("t", "sosoff"), sent);
  }
}

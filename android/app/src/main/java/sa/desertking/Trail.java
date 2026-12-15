package sa.desertking;

import android.content.Context;
import android.location.Location;
import androidx.annotation.NonNull;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The points of each track recording, kept beside CoMaps' own recording, which gives Java no access
 * to its points. Every point is written to disk at once, so a power cut in the car loses nothing.
 * One file per recording: «lat,lon» lines.
 */
public final class Trail
{
  private static final double MIN_STEP_M = 4;
  private static final float MAX_ACCURACY_M = 60;
  private static final int KEEP = 30;

  private static File sFile;
  private static double sLat = Double.NaN;
  private static double sLon;
  private static double sMetres;
  private static long sBegan;

  private Trail() {}

  private static File dir(@NonNull Context context)
  {
    final File d = new File(context.getFilesDir(), "dk_trails");
    //noinspection ResultOfMethodCallIgnored
    d.mkdirs();
    return d;
  }

  /** Safe to call again while the same recording goes on. */
  public static synchronized void begin(@NonNull Context context)
  {
    if (sFile != null)
      return;
    final List<File> old = list(context);
    for (int i = KEEP; i < old.size(); i++)
      //noinspection ResultOfMethodCallIgnored
      old.get(i).delete();
    sFile = new File(dir(context), new SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(new Date()) + ".csv");
    sLat = Double.NaN;
    sMetres = 0;
    sBegan = android.os.SystemClock.elapsedRealtime();
  }

  /** When the recording began, in the time since the start of the device; 0 without a recording. */
  static synchronized long began()
  {
    return sFile == null ? 0 : sBegan;
  }

  static synchronized double metres()
  {
    return sMetres;
  }

  public static synchronized void add(@NonNull Location l)
  {
    if (sFile == null || (l.hasAccuracy() && l.getAccuracy() > MAX_ACCURACY_M))
      return;
    final double lat = l.getLatitude();
    final double lon = l.getLongitude();
    if (!Double.isNaN(sLat) && GoogleLinks.distance(sLat, sLon, lat, lon) < MIN_STEP_M)
      return;
    try (FileWriter w = new FileWriter(sFile, true))
    {
      w.write(String.format(Locale.US, "%.7f,%.7f\n", lat, lon));
      if (!Double.isNaN(sLat))
        sMetres += GoogleLinks.distance(sLat, sLon, lat, lon);
      sLat = lat;
      sLon = lon;
    }
    catch (IOException ignored)
    {
      // Storage full: CoMaps' own recording goes on, and the next point tries again.
    }
  }

  public static synchronized void end()
  {
    sFile = null;
  }

  public static synchronized File current()
  {
    return sFile;
  }

  /** Newest first. */
  @NonNull
  public static List<File> list(@NonNull Context context)
  {
    final File[] files = dir(context).listFiles((d, n) -> n.endsWith(".csv"));
    if (files == null)
      return new ArrayList<>();
    final List<File> out = new ArrayList<>(Arrays.asList(files));
    Collections.sort(out, (a, b) -> b.getName().compareTo(a.getName()));
    return out;
  }

  @NonNull
  public static List<double[]> read(@NonNull File f)
  {
    final List<double[]> pts = new ArrayList<>();
    try (BufferedReader r = new BufferedReader(new FileReader(f)))
    {
      for (String line; (line = r.readLine()) != null;)
      {
        final int c = line.indexOf(',');
        try
        {
          if (c > 0)
            pts.add(new double[] {Double.parseDouble(line.substring(0, c)), Double.parseDouble(line.substring(c + 1))});
        }
        catch (NumberFormatException ignored)
        {
          // A line cut short by a power loss.
        }
      }
    }
    catch (IOException ignored)
    {
      // Returned as far as it was read.
    }
    return pts;
  }
}

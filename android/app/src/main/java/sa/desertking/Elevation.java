package sa.desertking;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Height above sea level of any point of the map, from the open «Terrain Tiles» (SRTM and others,
 * hosted by AWS). Each tile covers about 9 km and stays on the device, so a place seen once with
 * internet is known without it afterwards.
 */
public final class Elevation
{
  public interface Result
  {
    /** @param metres null when the tile is not on the device and there is no internet. */
    void on(@Nullable Integer metres);
  }

  private static final String URL = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/%d/%d/%d.png";
  private static final int ZOOM = 12;
  private static final int SIZE = 256;
  private static final int KEEP = 1500; // About 150 MB, or an area of 300 × 300 km.

  private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
  private static final Handler UI = new Handler(Looper.getMainLooper());
  // The last tile, for the many points asked about in one place. Used by the worker only.
  private static String sKey;
  private static Bitmap sTile;

  private Elevation() {}

  public static void at(@NonNull Context context, double lat, double lon, @NonNull Result result)
  {
    final Context app = context.getApplicationContext();
    WORKER.execute(() -> {
      Integer m = null;
      try
      {
        m = read(app, lat, lon);
      }
      catch (IOException | RuntimeException ignored)
      {
        // Reported as unknown.
      }
      final Integer found = m;
      UI.post(() -> result.on(found));
    });
  }

  @Nullable
  private static Integer read(Context context, double lat, double lon) throws IOException
  {
    if (Math.abs(lat) > 85)
      return null;
    final double n = 1 << ZOOM;
    final double x = (lon + 180) / 360 * n;
    final double r = Math.toRadians(lat);
    final double y = (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n;
    final int tx = (int) Math.min(n - 1, Math.max(0, Math.floor(x)));
    final int ty = (int) Math.min(n - 1, Math.max(0, Math.floor(y)));
    final Bitmap b = tile(context, tx, ty);
    if (b == null)
      return null;

    // Between the four nearest pixels; a pixel is about 35 m wide here.
    final double px = Math.max(0, Math.min(SIZE - 1.001, (x - tx) * SIZE - 0.5));
    final double py = Math.max(0, Math.min(SIZE - 1.001, (y - ty) * SIZE - 0.5));
    final int ix = (int) px;
    final int iy = (int) py;
    final double fx = px - ix;
    final double fy = py - iy;
    return (int) Math.round((1 - fy) * ((1 - fx) * metres(b.getPixel(ix, iy)) + fx * metres(b.getPixel(ix + 1, iy)))
                            + fy * ((1 - fx) * metres(b.getPixel(ix, iy + 1)) + fx * metres(b.getPixel(ix + 1, iy + 1))));
  }

  static double metres(int pixel)
  {
    return Color.red(pixel) * 256.0 + Color.green(pixel) + Color.blue(pixel) / 256.0 - 32768.0;
  }

  @Nullable
  private static Bitmap tile(Context context, int x, int y) throws IOException
  {
    final String key = x + "_" + y;
    if (key.equals(sKey))
      return sTile;
    final File dir = new File(context.getFilesDir(), "dk_elevation");
    //noinspection ResultOfMethodCallIgnored
    dir.mkdirs();
    final File f = new File(dir, key + ".png");
    Bitmap b = f.exists() ? BitmapFactory.decodeFile(f.getPath()) : null;
    if (b == null)
    {
      final ByteArrayOutputStream out = new ByteArrayOutputStream();
      try (InputStream in = Updater.open(String.format(java.util.Locale.US, URL, ZOOM, x, y)).getInputStream())
      {
        final byte[] buf = new byte[16384];
        for (int n; (n = in.read(buf)) > 0;)
          out.write(buf, 0, n);
      }
      final byte[] png = out.toByteArray();
      b = BitmapFactory.decodeByteArray(png, 0, png.length);
      if (b == null)
        return null;
      final File part = new File(dir, key + ".part");
      try (FileOutputStream w = new FileOutputStream(part))
      {
        w.write(png);
      }
      //noinspection ResultOfMethodCallIgnored
      part.renameTo(f);
      trim(dir);
    }
    if (b.getWidth() != SIZE || b.getHeight() != SIZE)
      return null;
    sKey = key;
    sTile = b;
    return b;
  }

  private static void trim(File dir)
  {
    final File[] files = dir.listFiles();
    if (files == null || files.length <= KEEP)
      return;
    Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
    for (int i = 0; i < files.length - KEEP; i++)
      //noinspection ResultOfMethodCallIgnored
      files[i].delete();
  }
}

package sa.desertking;

import java.util.ArrayList;
import java.util.List;

/**
 * Follows a line of points (a recorded walk, forwards or back) without any road: where on the line
 * the user is, how far off it, how much is left, and which way to head. Works offline.
 * No Android classes here, so it runs in a desktop test.
 */
public final class PathFollower
{
  private static final double AHEAD_M = 40;
  private static final double ARRIVE_M = 25;

  private final double[] mLat;
  private final double[] mLon;
  private final double[] mCum;
  private int mNear;
  private boolean mFullSearch = true;

  public double offM;
  public double alongM;
  public double leftM;
  /** Degrees from north to the next steering point. */
  public double bearing;
  public boolean arrived;

  /** @param pts {lat, lon} pairs; @param reverse true to go back the way one came. */
  public PathFollower(List<double[]> pts, boolean reverse)
  {
    final List<double[]> clean = new ArrayList<>();
    for (int k = 0; k < pts.size(); k++)
    {
      final double[] p = pts.get(reverse ? pts.size() - 1 - k : k);
      final double[] q = clean.isEmpty() ? null : clean.get(clean.size() - 1);
      if (q == null || GoogleLinks.distance(p[0], p[1], q[0], q[1]) > 0.5)
        clean.add(p);
    }
    final int n = clean.size();
    mLat = new double[n];
    mLon = new double[n];
    mCum = new double[n];
    for (int i = 0; i < n; i++)
    {
      mLat[i] = clean.get(i)[0];
      mLon[i] = clean.get(i)[1];
      mCum[i] = i == 0 ? 0 : mCum[i - 1] + GoogleLinks.distance(mLat[i - 1], mLon[i - 1], mLat[i], mLon[i]);
    }
  }

  public boolean valid()
  {
    return mLat.length >= 2;
  }

  public double total()
  {
    return mCum.length == 0 ? 0 : mCum[mCum.length - 1];
  }

  public void update(double lat, double lon)
  {
    final int last = mLat.length - 1;
    final double kx = 111320 * Math.cos(Math.toRadians(lat));
    final double ky = 110574;
    // Look only near the last place on the line, so a loop or a crossing does not make it jump.
    final int from = mFullSearch ? 0 : Math.max(0, mNear - 30);
    final int to = mFullSearch ? last : Math.min(last, mNear + 200);
    double best = Double.MAX_VALUE;
    double bestF = 0;
    int bestI = mNear;
    for (int i = from; i < to; i++)
    {
      final double ax = (mLon[i] - lon) * kx;
      final double ay = (mLat[i] - lat) * ky;
      final double dx = (mLon[i + 1] - mLon[i]) * kx;
      final double dy = (mLat[i + 1] - mLat[i]) * ky;
      final double len2 = dx * dx + dy * dy;
      final double f = len2 > 0 ? Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len2)) : 0;
      final double d = Math.hypot(ax + f * dx, ay + f * dy);
      // On equal distance (out and back on the same ground) the earlier piece wins.
      if (d < best - 0.01)
      {
        best = d;
        bestF = f;
        bestI = i;
      }
    }
    mNear = bestI;
    offM = best;
    mFullSearch = best > 300;
    alongM = mCum[bestI] + bestF * (mCum[bestI + 1] - mCum[bestI]);
    leftM = total() - alongM;
    arrived = leftM < ARRIVE_M && GoogleLinks.distance(lat, lon, mLat[last], mLon[last]) < ARRIVE_M * 1.6;

    // Far from the line: straight to its nearest point. On it: a point a little further along.
    final double goal = Math.min(total(), alongM + (offM > AHEAD_M ? 0 : AHEAD_M));
    int g = bestI;
    while (g < last - 1 && mCum[g + 1] < goal)
      g++;
    final double len = mCum[g + 1] - mCum[g];
    final double f = len > 0 ? Math.max(0, Math.min(1, (goal - mCum[g]) / len)) : 0;
    bearing = bearing(lat, lon, mLat[g] + f * (mLat[g + 1] - mLat[g]), mLon[g] + f * (mLon[g + 1] - mLon[g]));
  }

  public static double bearing(double lat1, double lon1, double lat2, double lon2)
  {
    final double a = Math.toRadians(lat1);
    final double b = Math.toRadians(lat2);
    final double d = Math.toRadians(lon2 - lon1);
    final double deg = Math.toDegrees(
        Math.atan2(Math.sin(d) * Math.cos(b), Math.cos(a) * Math.sin(b) - Math.sin(a) * Math.cos(b) * Math.cos(d)));
    return (deg + 360) % 360;
  }
}

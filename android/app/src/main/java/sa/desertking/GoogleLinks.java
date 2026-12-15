package sa.desertking;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the three kinds of Google Maps link: a place, a route between two points, and a route
 * through several points. Also plain «lat, lon» text, geo: links and Apple / OSM / Waze links.
 * A port of googleDest()/parsePair() of the «ملك الصحراء» web app. No Android classes here, so it
 * runs in a desktop test.
 */
public final class GoogleLinks
{
  public static final class Point
  {
    public double lat = Double.NaN;
    public double lon = Double.NaN;
    public String name = "";

    Point() {}

    public Point(double lat, double lon, String name)
    {
      this.lat = lat;
      this.lon = lon;
      this.name = name;
    }

    public boolean ok()
    {
      return !Double.isNaN(lat) && !Double.isNaN(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180
          && !(lat == 0 && lon == 0);
    }
  }

  public static final class Result
  {
    /** True for a directions link; false for a single place. */
    public boolean route;
    public Point dest;
    public final List<Point> stops = new ArrayList<>();
    /** Stops that the link gives by name only, without coordinates. */
    public int lost;
  }

  private static final String NUM = "(-?\\d{1,3}\\.\\d+)";
  private static final Pattern URL = Pattern.compile("https?://\\S+");
  private static final Pattern COORD = Pattern.compile("^(-?\\d{1,2}\\.\\d+),(-?\\d{1,3}\\.\\d+)$");
  private static final Pattern[] PLACE = {
      Pattern.compile("!3d" + NUM + "!4d" + NUM),
      Pattern.compile("[?&](?:q|ll|query|destination|daddr|center|sll|coordinate)=(?:loc:)?" + NUM + "\\s*,\\s*" + NUM),
      Pattern.compile("/(?:place|search|dir)/\\+?" + NUM + "\\s*,\\s*\\+?" + NUM),
      Pattern.compile("@" + NUM + ",\\s*" + NUM),
      Pattern.compile("[?&]mlat=" + NUM + "&mlon=" + NUM),
      Pattern.compile("#map=\\d+/" + NUM + "/" + NUM),
      Pattern.compile("geo:" + NUM + ",\\s*" + NUM),
      Pattern.compile("(-?\\d{1,2}\\.\\d+)\\s*[,،\\s]\\s*(-?\\d{1,3}\\.\\d+)"),
  };

  private GoogleLinks() {}

  /** The first web address inside a shared text, or null. */
  public static String findUrl(String text)
  {
    if (text == null)
      return null;
    final Matcher m = URL.matcher(text);
    return m.find() ? m.group() : null;
  }

  /** Short links hold no coordinates: they have to be opened on the internet first. */
  public static boolean isShort(String url)
  {
    return url != null && (url.contains("maps.app.goo.gl") || url.contains("goo.gl/") || url.contains("g.co/"));
  }

  public static Result parse(String text)
  {
    if (text == null)
      return null;
    final String raw = latinDigits(text.trim());
    final Result r = parseRoute(raw);
    if (r != null)
      return r;

    // «%2B» would otherwise decode to a plus that hides the number.
    final String s = decode(raw);
    for (Pattern p : PLACE)
    {
      final Matcher m = p.matcher(s);
      if (!m.find())
        continue;
      final Point pt = new Point(Double.parseDouble(m.group(1)), Double.parseDouble(m.group(2)), "");
      if (!pt.ok())
        continue;
      final Matcher n = Pattern.compile("/place/([^/@?]+)").matcher(raw);
      if (n.find())
      {
        final String name = shortName(decode(n.group(1).replace('+', ' ')));
        if (!name.matches("[-\\d.,°'\"NSEW ]*"))
          pt.name = name;
      }
      final Result out = new Result();
      out.dest = pt;
      return out;
    }
    return null;
  }

  private static Result parseRoute(String s)
  {
    final List<Point> pts = new ArrayList<>();
    final String daddr = query(s, "daddr");
    final String destination = query(s, "destination");
    if (daddr != null)
    {
      // ?saddr=A&daddr=B+to:C+to:D&geocode=gA;gB;gC;gD
      final String saddr = query(s, "saddr");
      pts.add(point(saddr == null ? "" : saddr));
      int named = 0;
      for (String part : daddr.split("\\s*\\bto:\\s*"))
      {
        if (part.trim().isEmpty())
          continue;
        pts.add(point(part));
        named++;
      }
      final String geocode = query(s, "geocode");
      if (geocode != null)
      {
        final String[] geo = geocode.replace(' ', '+').split(";", -1);
        final int off = geo.length == pts.size() ? 0 : geo.length == named ? 1 : -1;
        for (int i = 0; off >= 0 && i < geo.length; i++)
        {
          final Point p = pts.get(i + off);
          if (!p.ok())
            geocode(geo[i], p);
        }
      }
    }
    else if (destination != null && s.contains("/maps/dir"))
    {
      // Official form: /maps/dir/?api=1&origin=A&destination=B&waypoints=C|D
      final String origin = query(s, "origin");
      pts.add(point(origin == null ? "" : origin));
      final String way = query(s, "waypoints");
      if (way != null)
        for (String w : way.split("\\|"))
          pts.add(point(w));
      pts.add(point(destination));
    }
    else
    {
      final Matcher m = Pattern.compile("/maps/dir/(.*?)(?:/@|/data=|\\?|#|\\s|$)").matcher(s);
      if (!m.find())
        return null;
      final String[] parts = m.group(1).split("/", -1);
      int n = parts.length;
      while (n > 0 && parts[n - 1].isEmpty())
        n--;
      for (int i = 0; i < n; i++)
        pts.add(point(decode(parts[i].replace('+', ' '))));
      // Named points take the coordinate pairs of the «data» part, matched from the end.
      final List<Point> pairs = new ArrayList<>();
      final Matcher d = Pattern.compile("!1d(-?\\d+\\.\\d+)!2d(-?\\d+\\.\\d+)").matcher(decode(s));
      while (d.find())
        pairs.add(new Point(Double.parseDouble(d.group(2)), Double.parseDouble(d.group(1)), ""));
      final List<Point> named = new ArrayList<>();
      for (Point p : pts)
        if (!p.ok() && !p.name.isEmpty())
          named.add(p);
      for (int k = 1; k <= Math.min(named.size(), pairs.size()); k++)
      {
        named.get(named.size() - k).lat = pairs.get(pairs.size() - k).lat;
        named.get(named.size() - k).lon = pairs.get(pairs.size() - k).lon;
      }
    }

    if (pts.size() < 2 || !pts.get(pts.size() - 1).ok())
      return null;
    final Result r = new Result();
    r.route = true;
    r.dest = pts.get(pts.size() - 1);
    final Point start = pts.get(0);
    for (int i = 1; i < pts.size() - 1; i++)
    {
      final Point p = pts.get(i);
      if (!p.ok())
        r.lost++;
      else if (!start.ok() || distance(p.lat, p.lon, start.lat, start.lon) >= 150) // a stop at the start is no stop
        r.stops.add(p);
    }
    return r;
  }

  private static Point point(String text)
  {
    final Point p = new Point();
    final Matcher m = COORD.matcher(text.replaceAll("\\s", ""));
    if (m.find())
    {
      p.lat = Double.parseDouble(m.group(1));
      p.lon = Double.parseDouble(m.group(2));
    }
    else
      p.name = shortName(text);
    return p;
  }

  /** Each geocode entry is a small protobuf: field 2 = lat·1e6 and field 3 = lon·1e6, both fixed32. */
  private static void geocode(String b64, Point into)
  {
    final byte[] b = base64(b64);
    double lat = Double.NaN;
    double lon = Double.NaN;
    final int[] i = {0};
    while (i[0] < b.length)
    {
      final long tag = varint(b, i);
      final int field = (int) (tag >> 3);
      final int wire = (int) (tag & 7);
      if (wire == 5)
      {
        if (i[0] + 4 > b.length)
          return;
        final int v = (b[i[0]] & 255) | (b[i[0] + 1] & 255) << 8 | (b[i[0] + 2] & 255) << 16 | (b[i[0] + 3] & 255) << 24;
        i[0] += 4;
        if (field == 2)
          lat = v / 1e6;
        else if (field == 3)
          lon = v / 1e6;
      }
      else if (wire == 0)
        varint(b, i);
      else if (wire == 1)
        i[0] += 8;
      else if (wire == 2)
      {
        final long len = varint(b, i);
        if (len < 0 || len > b.length)
          return;
        i[0] += (int) len;
      }
      else
        break;
    }
    if (!Double.isNaN(lat) && !Double.isNaN(lon))
    {
      into.lat = lat;
      into.lon = lon;
    }
  }

  private static long varint(byte[] b, int[] i)
  {
    long v = 0;
    for (int shift = 0; i[0] < b.length && shift < 64; shift += 7)
    {
      final int x = b[i[0]++] & 255;
      v |= (long) (x & 127) << shift;
      if ((x & 128) == 0)
        break;
    }
    return v;
  }

  /** java.util.Base64 needs Android 8, the app runs from Android 5. */
  private static byte[] base64(String s)
  {
    final String abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    final ByteArrayOutputStream out = new ByteArrayOutputStream();
    int acc = 0;
    int bits = 0;
    for (char c : s.replace('-', '+').replace('_', '/').toCharArray())
    {
      final int v = abc.indexOf(c);
      if (v < 0)
        continue;
      acc = acc << 6 | v;
      bits += 6;
      if (bits >= 8)
      {
        bits -= 8;
        out.write(acc >> bits & 255);
        acc &= (1 << bits) - 1;
      }
    }
    return out.toByteArray();
  }

  private static String query(String url, String key)
  {
    final Matcher m = Pattern.compile("[?&]" + key + "=([^&#\\s]*)").matcher(url);
    return m.find() ? decode(m.group(1).replace('+', ' ')).trim() : null;
  }

  private static String shortName(String s)
  {
    final String t = s.replaceAll("[\\u200e\\u200f\\u202a-\\u202e]", "").split("[،,]")[0].trim();
    return t.length() > 80 ? t.substring(0, 80) : t;
  }

  /** Percent-decoding only: a «+» stays as it is, and a broken sequence does no harm. */
  static String decode(String s)
  {
    if (s.indexOf('%') < 0)
      return s;
    final ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (int i = 0; i < s.length(); i++)
    {
      final char c = s.charAt(i);
      if (c == '%' && i + 2 < s.length() && Character.digit(s.charAt(i + 1), 16) >= 0
          && Character.digit(s.charAt(i + 2), 16) >= 0)
      {
        out.write(Character.digit(s.charAt(i + 1), 16) << 4 | Character.digit(s.charAt(i + 2), 16));
        i += 2;
      }
      else
      {
        final byte[] b = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
        out.write(b, 0, b.length);
      }
    }
    return new String(out.toByteArray(), StandardCharsets.UTF_8);
  }

  private static String latinDigits(String s)
  {
    final StringBuilder b = new StringBuilder(s.length());
    for (char c : s.toCharArray())
      b.append(c >= '٠' && c <= '٩' ? (char) ('0' + (c - '٠')) : c == '٫' ? '.' : c);
    return b.toString();
  }

  public static double distance(double lat1, double lon1, double lat2, double lon2)
  {
    final double a = Math.toRadians(lat1);
    final double b = Math.toRadians(lat2);
    final double h = Math.pow(Math.sin((b - a) / 2), 2)
                   + Math.cos(a) * Math.cos(b) * Math.pow(Math.sin(Math.toRadians(lon2 - lon1) / 2), 2);
    return 2 * 6371000 * Math.asin(Math.min(1, Math.sqrt(h)));
  }
}

package sa.desertking;

/**
 * The radio's voice, in the same form as the iPhone app: telephone µ-law, one byte for a sample, at
 * 10 kHz. Before that the voice is cleaned: rumble and hiss are cut, loud and soft speech evened out
 * and the level lifted, since the microphone of a car is quiet. No Android classes here, so it runs in
 * a desktop test.
 */
final class VoiceCodec
{
  static final int RATE = 10_000;

  /** One second-order filter. */
  private static final class Filter
  {
    private final double mB0, mB1, mB2, mA1, mA2;
    private double mX1, mX2, mY1, mY2;

    Filter(boolean highPass, double frequency, double rate)
    {
      final double w = 2 * Math.PI * frequency / rate;
      final double alpha = Math.sin(w) / (2 * 0.7071);
      final double cos = Math.cos(w);
      final double a0 = 1 + alpha;
      final double b = highPass ? (1 + cos) / 2 : (1 - cos) / 2;
      mB0 = b / a0;
      mB1 = (highPass ? -2 * b : 2 * b) / a0;
      mB2 = b / a0;
      mA1 = -2 * cos / a0;
      mA2 = (1 - alpha) / a0;
    }

    double next(double x)
    {
      final double y = mB0 * x + mB1 * mX1 + mB2 * mX2 - mA1 * mY1 - mA2 * mY2;
      mX2 = mX1;
      mX1 = x;
      mY2 = mY1;
      mY1 = y;
      return y;
    }
  }

  private final int mRate;
  private final double mBoost;
  private final Filter[] mFilters;
  private double mEnvelope;

  /** @param boost 1.5, 3 or 5: «حساسية الميكروفون». */
  VoiceCodec(int rate, double boost)
  {
    mRate = rate;
    mBoost = boost;
    mFilters = new Filter[] {new Filter(true, 220, rate), new Filter(true, 220, rate), new Filter(false, 3600, rate)};
  }

  /** One piece of a transmission. The filters go on from piece to piece. */
  byte[] encode(short[] pcm, int n)
  {
    final double[] v = new double[n];
    final double attack = 1 - Math.exp(-1 / (0.004 * mRate));
    final double release = 1 - Math.exp(-1 / (0.25 * mRate));
    for (int i = 0; i < n; i++)
    {
      double x = pcm[i] / 32768.0;
      for (Filter f : mFilters)
        x = f.next(x);
      final double a = Math.abs(x);
      mEnvelope += (a - mEnvelope) * (a > mEnvelope ? attack : release);
      final double db = 20 * Math.log10(Math.max(mEnvelope, 1e-5));
      // Six to one above -42 dB, then everything lifted by 21 dB.
      final double gain = (db > -42 ? -(db + 42) * 5 / 6 : 0) + 21;
      v[i] = x * Math.pow(10, gain / 20) * mBoost;
    }
    gate(v);

    double peak = 0;
    for (double x : v)
      peak = Math.max(peak, Math.abs(x));
    final double amp = peak > 0.01 ? Math.min(5, 0.9 / peak) * 1.6 : 1.6;
    final double step = (double) mRate / RATE;
    final byte[] out = new byte[(int) (n / step)];
    for (int i = 0; i < out.length; i++)
    {
      final int from = (int) (i * step);
      final int to = Math.max(from + 1, Math.min(n, (int) ((i + 1) * step)));
      double sum = 0;
      for (int j = from; j < to; j++)
        sum += v[j];
      out[i] = compress((int) (Math.max(-1, Math.min(1, sum / (to - from) * amp)) * 32767));
    }
    return out;
  }

  /** What is near the level of the background, between the words, is turned down. */
  private void gate(double[] v)
  {
    final int frame = Math.max(64, mRate / 50);
    final int count = v.length / frame;
    if (count <= 4)
      return;
    final double[] rms = new double[count];
    for (int f = 0; f < count; f++)
    {
      double q = 0;
      for (int j = f * frame; j < (f + 1) * frame; j++)
        q += v[j] * v[j];
      rms[f] = Math.sqrt(q / frame);
    }
    final double[] sorted = rms.clone();
    java.util.Arrays.sort(sorted);
    final double floor = Math.max(0.004, sorted[count / 5]);
    double g = 1;
    for (int f = 0; f < count; f++)
    {
      final double want = rms[f] > floor * 2.2 ? 1 : rms[f] > floor * 1.5 ? 0.45 : 0.12;
      for (int j = f * frame; j < (f + 1) * frame; j++)
      {
        g += (want - g) * 0.004;
        v[j] *= g;
      }
    }
  }

  static byte compress(int v)
  {
    final int sign = v < 0 ? 0x80 : 0;
    v = Math.min(Math.abs(v), 32635) + 0x84;
    int e = 7;
    for (int mask = 0x4000; (v & mask) == 0 && e > 0; mask >>= 1)
      e--;
    return (byte) ~(sign | e << 4 | v >> e + 3 & 0x0F);
  }

  static short[] decode(byte[] ulaw)
  {
    final short[] out = new short[ulaw.length];
    for (int i = 0; i < out.length; i++)
    {
      final int u = ~ulaw[i] & 0xFF;
      final int v = (((u & 0x0F) << 3) + 0x84 << (u >> 4 & 7)) - 0x84;
      out[i] = (short) ((u & 0x80) != 0 ? -v : v);
    }
    return out;
  }

  /** A row of beeps: frequency, milliseconds, pause after it in milliseconds, and so on. */
  static short[] beeps(int... notes)
  {
    int total = 0;
    for (int i = 0; i < notes.length; i += 3)
      total += (notes[i + 1] + notes[i + 2]) * RATE / 1000;
    final short[] out = new short[total];
    int at = 0;
    for (int i = 0; i < notes.length; i += 3)
    {
      final int n = notes[i + 1] * RATE / 1000;
      for (int k = 0; k < n; k++)
      {
        final double edge = Math.min(1, Math.min(k, n - k) / (0.006 * RATE));
        final double s = Math.sin(2 * Math.PI * notes[i] * k / RATE);
        out[at + k] = (short) (edge * (0.6 * s + 0.1 * Math.signum(s)) * 32767);
      }
      at += n + notes[i + 2] * RATE / 1000;
    }
    return out;
  }
}

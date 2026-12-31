package io.github.matucup.ba.vision;

/** Mengukur kemiringan pindaian dari baris teks dan garis tabel yang seharusnya mendatar. */
public final class Deskew {
  /** Kemiringan yang lebih besar dari ini berarti kertasnya memang diputar, bukan miring. */
  private static final double MAX_DEGREES = 4;

  private Deskew() {}

  /** Sudut dalam derajat yang harus diputar supaya baris menjadi mendatar. */
  public static double angle(Ink ink) {
    int step = Math.max(1, ink.w / 1200);
    int n = 0;
    int[] xs = new int[ink.w / step * (ink.h / step) + 1];
    int[] ys = new int[xs.length];
    for (int y = step / 2; y < ink.h; y += step) {
      for (int x = step / 2; x < ink.w; x += step) {
        if (ink.on[y * ink.w + x] && n < xs.length) {
          xs[n] = x - ink.w / 2;
          ys[n++] = y;
        }
      }
    }
    if (n < 200) return 0;
    double best = search(xs, ys, n, ink, step, 0, MAX_DEGREES, 0.2);
    best = search(xs, ys, n, ink, step, best, 0.2, 0.04);
    best = search(xs, ys, n, ink, step, best, 0.04, 0.01);
    return Math.abs(best) > MAX_DEGREES - 0.3 ? 0 : best;
  }

  private static double search(int[] xs, int[] ys, int n, Ink ink, int step, double centre, double range, double by) {
    double best = centre;
    double top = -1;
    for (double a = centre - range; a <= centre + range + by / 2; a += by) {
      double s = sharpness(xs, ys, n, ink, step, a);
      if (s > top) {
        top = s;
        best = a;
      }
    }
    return best;
  }

  /** Makin tajam batas antara baris terisi dan kosong, makin lurus halamannya. */
  private static double sharpness(int[] xs, int[] ys, int n, Ink ink, int step, double degrees) {
    double slope = Math.tan(Math.toRadians(degrees));
    int margin = (int) Math.ceil(ink.w / 2.0 * Math.abs(slope)) + 2;
    int[] bins = new int[(ink.h + 2 * margin) / step + 2];
    for (int i = 0; i < n; i++) bins[(int) ((ys[i] + xs[i] * slope + margin) / step)]++;
    double s = 0;
    for (int i = 1; i < bins.length; i++) {
      double d = bins[i] - bins[i - 1];
      s += d * d;
    }
    return s;
  }
}

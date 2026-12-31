package io.github.matucup.ba.vision;

import io.github.matucup.ba.table.Box;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Piksel yang bertinta. Ambangnya mengikuti kecerahan sekitar, jadi latar berwarna dan bayangan pindaian tidak ikut
 * terbaca.
 */
public final class Ink {
  public final int w;
  public final int h;
  final boolean[] on;

  Ink(int w, int h) {
    this.w = w;
    this.h = h;
    this.on = new boolean[w * h];
  }

  /**
   * @param window lebar jendela sekitar yang dirata-ratakan, dalam piksel
   * @param contrast seberapa jauh lebih gelap dari sekitarnya supaya dianggap tinta (0,15 berarti 15%)
   */
  public static Ink of(Gray g, int window, double contrast) {
    int w = g.w;
    int h = g.h;
    // Jumlah kumulatif boleh melewati batas int: selisih empat sudutnya tetap benar.
    int[] sum = new int[(w + 1) * (h + 1)];
    for (int y = 0; y < h; y++) {
      int row = 0;
      for (int x = 0; x < w; x++) {
        row += g.px[y * w + x] & 0xFF;
        sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row;
      }
    }
    Ink out = new Ink(w, h);
    int half = Math.max(1, window / 2);
    long keep = Math.round((1 - contrast) * 1024);
    for (int y = 0; y < h; y++) {
      int y0 = Math.max(0, y - half);
      int y1 = Math.min(h, y + half + 1);
      for (int x = 0; x < w; x++) {
        int x0 = Math.max(0, x - half);
        int x1 = Math.min(w, x + half + 1);
        long total = sum[y1 * (w + 1) + x1] - sum[y0 * (w + 1) + x1] - sum[y1 * (w + 1) + x0] + sum[y0 * (w + 1) + x0];
        long area = (long) (x1 - x0) * (y1 - y0);
        out.on[y * w + x] = (g.px[y * w + x] & 0xFF) * area * 1024 < total * keep;
      }
    }
    return out;
  }

  public boolean at(int x, int y) {
    return x >= 0 && y >= 0 && x < w && y < h && on[y * w + x];
  }

  Ink transposed() {
    Ink t = new Ink(h, w);
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        if (on[y * w + x]) t.on[x * h + y] = true;
      }
    }
    return t;
  }

  /** Menghapus tinta di dalam kotak. */
  void clear(Box box) {
    Box b = box.clamp(w, h);
    for (int y = b.y0(); y < b.y1(); y++) Arrays.fill(on, y * w + b.x0(), y * w + b.x1(), false);
  }

  public int count(Box box) {
    Box b = box.clamp(w, h);
    int n = 0;
    for (int y = b.y0(); y < b.y1(); y++) {
      for (int x = b.x0(); x < b.x1(); x++) if (on[y * w + x]) n++;
    }
    return n;
  }

  /** Kotak terkecil yang memuat seluruh tinta di dalam {@code box}, atau null bila kosong. */
  public Box bounds(Box box) {
    Box b = box.clamp(w, h);
    int x0 = Integer.MAX_VALUE;
    int y0 = Integer.MAX_VALUE;
    int x1 = -1;
    int y1 = -1;
    for (int y = b.y0(); y < b.y1(); y++) {
      for (int x = b.x0(); x < b.x1(); x++) {
        if (!on[y * w + x]) continue;
        x0 = Math.min(x0, x);
        x1 = Math.max(x1, x + 1);
        y0 = Math.min(y0, y);
        y1 = y + 1;
      }
    }
    return x1 < 0 ? null : new Box(x0, y0, x1, y1);
  }

  /**
   * Baris-baris teks di dalam kotak, dari atas ke bawah.
   *
   * @param dpi kerapatan gambar, untuk membedakan titik kotoran dari tulisan
   */
  public List<Box> lines(Box box, int dpi) {
    Box b = box.clamp(w, h);
    int[] rows = new int[Math.max(0, b.height())];
    int peak = 0;
    for (int y = 0; y < rows.length; y++) {
      int n = 0;
      for (int x = b.x0(); x < b.x1(); x++) if (on[(b.y0() + y) * w + x]) n++;
      rows[y] = n;
      peak = Math.max(peak, n);
    }
    double quiet = Math.min(peak * 0.06, 3);
    int bridge = Math.max(1, dpi / 110);
    List<int[]> spans = new ArrayList<>();
    int start = -1;
    int last = -1;
    for (int y = 0; y < rows.length; y++) {
      if (rows[y] <= quiet) continue;
      if (start >= 0 && y - last > bridge) {
        spans.add(new int[] {start, last + 1});
        start = -1;
      }
      if (start < 0) start = y;
      last = y;
    }
    if (start >= 0) spans.add(new int[] {start, last + 1});
    attachTails(spans);

    List<Box> out = new ArrayList<>();
    for (int[] s : spans) {
      Box line = bounds(new Box(b.x0(), b.y0() + s[0], b.x1(), b.y0() + s[1]));
      if (line != null && !speck(line, dpi)) out.add(line);
    }
    return out;
  }

  /** Ekor huruf "y" dan titik huruf "i" kadang terpisah tipis dari barisnya; keduanya bukan baris tersendiri. */
  private static void attachTails(List<int[]> spans) {
    for (int i = 0; i + 1 < spans.size();) {
      int[] a = spans.get(i);
      int[] b = spans.get(i + 1);
      int tall = Math.max(a[1] - a[0], b[1] - b[0]);
      int small = Math.min(a[1] - a[0], b[1] - b[0]);
      if (small < 0.4 * tall && b[0] - a[1] <= 0.3 * tall) {
        a[1] = b[1];
        spans.remove(i + 1);
      } else {
        i++;
      }
    }
  }

  /** Bintik kotoran: terlalu kecil untuk sebuah angka, dan bukan pula tanda strip. */
  private boolean speck(Box line, int dpi) {
    double inch = 1.0 / dpi;
    double tall = line.height() * inch;
    double wide = line.width() * inch;
    boolean glyph = tall >= 0.025 && count(line) * inch * inch >= 0.0002;
    boolean dash = wide >= 0.018 && wide <= 0.35 && tall <= 0.025 && count(line) >= 0.45 * line.width() * line.height()
        && line.width() >= 1.6 * line.height();
    return !glyph && !dash;
  }
}

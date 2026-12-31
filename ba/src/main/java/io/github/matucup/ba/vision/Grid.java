package io.github.matucup.ba.vision;

import io.github.matucup.ba.table.Box;
import java.util.ArrayList;
import java.util.List;

/** Kerangka satu tabel di halaman: batas baris, batas kolom, dan sel-selnya (termasuk sel gabungan). */
public final class Grid {
  /**
   * Satu sel; {@code r1} dan {@code c1} tidak termasuk, jadi sel biasa punya r1 = r0 + 1.
   *
   * @param lines baris-baris tulisan yang terlihat di dalamnya
   */
  public record Slot(int r0, int c0, int r1, int c1, Box box, List<Box> lines) {
    public boolean empty() {
      return lines.isEmpty();
    }
  }

  public final int rows;
  public final int cols;
  public final Box box;
  public final List<Slot> slots;

  Grid(int rows, int cols, Box box, List<Slot> slots) {
    this.rows = rows;
    this.cols = cols;
    this.box = box;
    this.slots = List.copyOf(slots);
  }

  /** Sel yang dimulai di baris {@code r}, dari kiri ke kanan. */
  public List<Slot> row(int r) {
    return slots.stream().filter(s -> s.r0 == r).toList();
  }

  /**
   * Apakah garis-garisnya lebih mirip gambar teknik daripada tabel. Di tabel hampir setiap petak adalah satu sel dan
   * hurufnya seragam; di gambar, garis yang berpotongan sembarang membentuk banyak petak gabungan berisi goresan.
   */
  public boolean drawing(int dpi) {
    if (slots.size() >= 0.42 * rows * cols) return false;
    List<Box> lines = slots.stream().flatMap(s -> s.lines.stream()).filter(l -> !Ink.flat(l, dpi)).toList();
    int[] heights = lines.stream().mapToInt(Box::height).sorted().toArray();
    if (heights.length == 0) return true;
    double usual = heights[heights.length / 2];
    long alike = lines.stream().filter(l -> l.height() > 0.6 * usual && l.height() < 1.6 * usual).count();
    return alike < 0.9 * heights.length;
  }

  /** Batas atas dan bawah baris {@code r}, dari sel yang tingginya satu baris; null bila tidak ada. */
  public int[] span(int r) {
    int top = Integer.MAX_VALUE;
    int bottom = -1;
    for (Slot s : slots) {
      if (s.r0 != r || s.r1 != r + 1) continue;
      top = Math.min(top, s.box.y0());
      bottom = Math.max(bottom, s.box.y1());
    }
    return bottom < 0 ? null : new int[] {top, bottom};
  }

  /**
   * Memecah baris yang sebenarnya berisi beberapa baris data tanpa garis pemisah. Tandanya: hampir semua sel di baris
   * itu punya jumlah baris tulisan yang sama dan letaknya sejajar.
   */
  public Grid splitBands(int dpi) {
    List<Slot> out = new ArrayList<>();
    int shift = 0;
    int[] start = new int[rows + 1];
    List<List<double[]>> bands = new ArrayList<>();
    for (int r = 0; r < rows; r++) {
      start[r] = r + shift;
      List<double[]> cuts = bands(r, dpi);
      bands.add(cuts);
      shift += cuts.size() - 1;
    }
    start[rows] = rows + shift;
    if (shift == 0) return this;
    for (Slot s : slots) {
      List<double[]> cuts = bands.get(s.r0);
      if (s.r1 != s.r0 + 1 || cuts.size() == 1) {
        out.add(new Slot(start[s.r0], s.c0, start[s.r1], s.c1, s.box, s.lines));
        continue;
      }
      for (int i = 0; i < cuts.size(); i++) {
        double[] cut = cuts.get(i);
        Box part = new Box(s.box.x0(), Math.max(s.box.y0(), (int) cut[0]), s.box.x1(),
            Math.min(s.box.y1(), (int) cut[1]));
        List<Box> own = s.lines.stream().filter(l -> l.cy() >= cut[0] && l.cy() < cut[1]).toList();
        out.add(new Slot(start[s.r0] + i, s.c0, start[s.r0] + i + 1, s.c1, part, own));
      }
    }
    return new Grid(rows + shift, cols, box, out);
  }

  /** Tulisan yang dilipat karena tidak muat: semua barisnya, kecuali yang terakhir, hampir memenuhi lebar sel. */
  private static boolean wrapped(Slot s) {
    return s.lines.subList(0, s.lines.size() - 1).stream().allMatch(l -> l.width() >= 0.6 * s.box.width());
  }

  /** Batas-batas pemecahan baris {@code r}; satu isi bila tidak perlu dipecah. */
  private List<double[]> bands(int r, int dpi) {
    List<double[]> whole = List.of(new double[] {Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY});
    List<Slot> filled = row(r).stream().filter(s -> s.r1 == r + 1 && !s.empty()).toList();
    if (filled.size() < 2) return whole;
    int k = filled.stream().mapToInt(s -> s.lines.size()).max().orElse(1);
    if (k < 2) return whole;
    List<Slot> full = filled.stream().filter(s -> s.lines.size() == k).toList();
    if (full.size() * 3 < filled.size() * 2 || full.stream().filter(s -> !wrapped(s)).count() < 2) return whole;
    double[] centres = new double[k];
    for (Slot s : full) {
      for (int i = 0; i < k; i++) centres[i] += s.lines.get(i).cy() / full.size();
    }
    // Tulisan satu baris yang diletakkan di tengah sel berada tepat di antara dua baris sel sebelahnya, bukan sejajar.
    double pitch = (centres[k - 1] - centres[0]) / (k - 1);
    double tolerance = Math.min(dpi * 0.035, 0.28 * pitch);
    for (Slot s : filled) {
      for (Box line : s.lines) {
        double off = Double.MAX_VALUE;
        for (double c : centres) off = Math.min(off, Math.abs(c - line.cy()));
        if (off > tolerance) return whole;
      }
    }
    List<double[]> out = new ArrayList<>();
    for (int i = 0; i < k; i++) {
      double top = i == 0 ? Double.NEGATIVE_INFINITY : (centres[i - 1] + centres[i]) / 2;
      double bottom = i == k - 1 ? Double.POSITIVE_INFINITY : (centres[i] + centres[i + 1]) / 2;
      out.add(new double[] {top, bottom});
    }
    return out;
  }
}

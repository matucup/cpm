package io.github.matucup.ba.pdf;

import io.github.matucup.ba.table.Box;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Satu huruf dari lapisan teks PDF, posisinya dalam piksel gambar halaman.
 *
 * @param y garis dasar huruf
 * @param size tinggi huruf
 */
public record Glyph(String text, double x, double y, double width, double size) {

  /** Satu baris tulisan yang sudah dirangkai. */
  public record Line(String text, Box box) {}

  double cx() {
    return x + width / 2;
  }

  double cy() {
    return y - size * 0.35;
  }

  /** Merangkai huruf-huruf menjadi baris, dari atas ke bawah dan kiri ke kanan. */
  public static List<Line> lines(List<Glyph> glyphs) {
    List<Glyph> sorted = new ArrayList<>(glyphs);
    sorted.sort(Comparator.comparingDouble(Glyph::y).thenComparingDouble(Glyph::x));
    List<List<Glyph>> rows = new ArrayList<>();
    double base = 0;
    for (Glyph g : sorted) {
      if (rows.isEmpty() || g.y - base > 0.5 * g.size) {
        rows.add(new ArrayList<>());
        base = g.y;
      }
      rows.get(rows.size() - 1).add(g);
    }
    List<Line> out = new ArrayList<>();
    for (List<Glyph> row : rows) {
      row.sort(Comparator.comparingDouble(Glyph::x));
      StringBuilder text = new StringBuilder();
      double end = Double.NaN;
      double x1 = 0;
      double top = Double.MAX_VALUE;
      double bottom = 0;
      for (Glyph g : row) {
        if (!Double.isNaN(end) && g.x - end > 0.18 * g.size && !text.toString().endsWith(" ")) text.append(' ');
        text.append(g.text);
        end = g.x + g.width;
        x1 = Math.max(x1, end);
        top = Math.min(top, g.y - g.size * 0.75);
        bottom = Math.max(bottom, g.y + g.size * 0.2);
      }
      String t = text.toString().replaceAll("\\s+", " ").strip();
      if (!t.isEmpty()) out.add(new Line(t,
          new Box((int) row.get(0).x, (int) top, (int) Math.ceil(x1), (int) Math.ceil(bottom))));
    }
    return out;
  }
}

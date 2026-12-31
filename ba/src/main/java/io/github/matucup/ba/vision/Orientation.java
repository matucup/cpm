package io.github.matucup.ba.vision;

import io.github.matucup.ba.table.Box;
import java.util.List;

/**
 * Menentukan apakah tabel dipindai menyamping atau terbalik. Lampiran mendatar sering masuk mesin pindai bersama surat
 * yang tegak.
 *
 * <p>Petunjuknya dari angka: tulisan yang tegak lebih lebar daripada tingginya, dan titik serta komanya selalu berada
 * di bawah.
 */
public final class Orientation {
  private Orientation() {}

  /** Berapa kali halaman harus diputar 90 derajat searah jarum jam supaya tabelnya tegak. */
  public static int quarters(Gray page, int dpi, double contrast) {
    List<Grid> grids = GridFinder.find(Ink.of(page, dpi / 8, contrast), dpi);
    if (grids.isEmpty()) return 0;
    int turned = sideways(grids) ? 1 : 0;
    Gray upright = page.turn(turned);
    // Garis tabel ikut terhapus dari tinta saat dicari, jadi yang tersisa tinggal tulisannya.
    Ink ink = Ink.of(upright, dpi / 8, contrast);
    int votes = 0;
    int all = 0;
    for (Grid g : GridFinder.find(ink, dpi)) {
      for (Grid.Slot s : g.slots) {
        for (Box line : s.lines()) {
          int v = separators(ink, line);
          votes += v;
          all += Math.abs(v);
        }
      }
    }
    return all >= 4 && votes < -0.3 * all ? turned + 2 : turned;
  }

  private static boolean sideways(List<Grid> grids) {
    int tall = 0;
    int wide = 0;
    for (Grid g : grids) {
      for (Grid.Slot s : g.slots) {
        if (s.empty()) continue;
        Box b = s.lines().stream().reduce(Box::union).orElseThrow();
        if (b.height() > 1.5 * b.width()) tall++;
        if (b.width() > 1.5 * b.height()) wide++;
      }
    }
    return tall >= 4 && tall > 2 * wide;
  }

  /**
   * Suara dari satu baris tulisan: positif bila titik dan komanya di bawah, negatif bila di atas, nol bila bukan angka.
   * Kata-kata tidak dipakai, karena titik pada huruf "i" berada di atas.
   */
  private static int separators(Ink ink, Box line) {
    double h = line.height();
    if (h < 5) return 0;
    int full = 0;
    int odd = 0;
    int low = 0;
    int high = 0;
    for (int x = line.x0(); x < line.x1();) {
      Box glyph = null;
      int end = x;
      for (; end < line.x1(); end++) {
        Box column = ink.bounds(new Box(end, line.y0(), end + 1, line.y1()));
        if (column == null) break;
        glyph = glyph == null ? column : glyph.union(column);
      }
      x = end + 1;
      if (glyph == null) continue;
      if (glyph.height() >= 0.72 * h) full++;
      else if (glyph.height() > 0.45 * h || glyph.width() > 0.5 * h) odd++;
      else if (glyph.cy() > line.y0() + 0.66 * h) low++;
      else if (glyph.cy() < line.y0() + 0.34 * h) high++;
    }
    return full >= 2 && odd * 4 <= full ? Integer.signum(low - high) : 0;
  }
}

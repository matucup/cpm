package io.github.matucup.ba.read;

import io.github.matucup.ba.pdf.BaException;
import io.github.matucup.ba.pdf.PageImage;
import io.github.matucup.ba.pdf.PdfFile;
import io.github.matucup.ba.table.Box;
import io.github.matucup.ba.vision.Deskew;
import io.github.matucup.ba.vision.Gray;
import io.github.matucup.ba.vision.Grid;
import io.github.matucup.ba.vision.Grid.Slot;
import io.github.matucup.ba.vision.GridFinder;
import io.github.matucup.ba.vision.Ink;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Pengganti Qwen untuk uji. Ia mengenali potongan gambar yang dikirim aplikasi, lalu menjawab dengan isi yang
 * sebenarnya, kecuali bila diminta salah baca. Dengan begitu alur baca, periksa, dan baca ulang bisa diuji utuh tanpa
 * model sungguhan.
 */
public final class FakeQwen implements Vision {
  /** Pembacaan pertama, pertama untuk kolom satuan, kedua, dan ketiga. */
  private static final double[] ZOOMS = {1, 1.4, 1.6, 2.3};

  public final Gray page;
  public final int dpi;
  public final Grid grid;
  /** Semua perintah yang diterima, untuk memastikan jawabannya tidak pernah dibocorkan. */
  public final List<String> prompts = new ArrayList<>();
  /** Mengubah jawaban potongan baris sebelum dikirim, untuk meniru model yang melewatkan atau menggeser sel. */
  public UnaryOperator<String> garble = s -> s;
  /** Meniru model yang memecah sel dua baris ini menjadi dua nomor, sehingga jawaban sesudahnya bergeser satu. */
  public String[] splits = {};
  /** Jawaban atas pertanyaan tentang isi surat. */
  public String letter = "TIDAK ADA";
  /** Jawaban atas pertanyaan tentang arti kolom. */
  public String columns = "";
  /** Dipanggil sebelum setiap jawaban. */
  public Runnable before = () -> {};
  private final String[] truth;
  private final GridReader reader;
  private final Map<String, String> misreadings = new HashMap<>();

  /** @param truth isi sebenarnya menurut (baris, kolom), termasuk header */
  public FakeQwen(byte[] pdf, Map<String, String> truth) throws BaException {
    PageImage p;
    try (PdfFile f = PdfFile.open(pdf)) {
      p = f.page(0);
    } catch (java.io.IOException e) {
      throw new IllegalStateException(e);
    }
    dpi = p.dpi();
    double angle = Deskew.angle(Ink.of(p.image(), dpi / 8, 0.18));
    page = Math.abs(angle) > 0.03 ? p.image().rotate(angle) : p.image();
    grid = GridFinder.find(Ink.of(page, dpi / 8, 0.18), dpi).get(0).splitBands(dpi);
    this.truth = grid.slots.stream().map(s -> truth.getOrDefault(s.r0() + "," + s.c0(), "")).toArray(String[]::new);
    reader = new GridReader(this, page, dpi, new Cancel(), n -> {});
  }

  /** Isi yang sebenarnya, seurutan dengan sel di kerangka. */
  public List<String> truth() {
    return Arrays.asList(truth);
  }

  /**
   * Membuat sel di (baris, kolom) terbaca keliru.
   *
   * @param zoom pembesaran saat kekeliruan terjadi: 1 pembacaan pertama, 1.6 kedua, 2.3 ketiga
   */
  public FakeQwen misread(int row, int col, double zoom, String text) {
    misreadings.put(row + "," + col + "@" + zoom, text);
    return this;
  }

  private String read(int slot, double zoom) {
    Slot s = grid.slots.get(slot);
    return misreadings.getOrDefault(s.r0() + "," + s.c0() + "@" + zoom, truth[slot]);
  }

  @Override public String ask(String prompt, Gray image, int maxTokens, Cancel cancel) {
    before.run();
    cancel.check();
    prompts.add(prompt);
    if (image == null) return columns;
    if (prompt.startsWith("Baca surat")) return letter;
    return prompt.contains("Label B1") ? garble.apply(strips(image)) : sheet(image);
  }

  // ---------------------------------------------------------------- mengenali gambar

  private String strips(Gray image) {
    StringBuilder out = new StringBuilder();
    int n = 0;
    for (int y = 0; y < image.h;) {
      boolean found = false;
      for (int r = 0; r < grid.rows && !found; r++) {
        for (int from = 0; from < grid.cols && !found; from++) {
          List<Integer> row = filled(r, from);
          if (row.isEmpty() || grid.slots.get(row.get(0)).c0() != from) continue;
          Gray p = reader.picture(grid, row);
          if (!at(image, p, 64, y)) continue;
          out.append("B").append(++n).append(": ")
              .append(String.join(" | ", row.stream().map(i -> read(i, 1)).toList())).append('\n');
          y += Math.max(p.h, 26);
          found = true;
        }
      }
      if (!found) throw new AssertionError("Potongan baris tidak dikenali di y = " + y);
    }
    return out.toString();
  }

  private List<Integer> filled(int r, int from) {
    List<Integer> out = new ArrayList<>();
    for (int i = 0; i < grid.slots.size(); i++) {
      Slot s = grid.slots.get(i);
      if (s.r0() == r && s.c0() >= from && !s.empty() && !reader.dash(s)) out.add(i);
    }
    return out;
  }

  private String sheet(Gray image) {
    StringBuilder out = new StringBuilder();
    int n = 0;
    int asked = 0;
    for (int y = 16; y < image.h - 16;) {
      boolean found = false;
      for (double zoom : ZOOMS) {
        for (int i = 0; i < truth.length && !found; i++) {
          if (grid.slots.get(i).empty()) continue;
          Gray p = reader.crop(grid, grid.slots.get(i)).scale(zoom);
          int row = Math.max(p.h, 30);
          if (!at(image, p, 76, y + (row - p.h) / 2)) continue;
          String text = read(i, zoom == 1.4 ? 1 : zoom);
          asked++;
          if (splits.length > 1 && text.equals(String.join(" ", splits))) {
            for (String part : splits) out.append(++n).append(": ").append(part).append('\n');
          } else {
            out.append(++n).append(": ").append(text).append('\n');
          }
          y += row + 16;
          found = true;
        }
      }
      if (!found) throw new AssertionError("Potongan sel tidak dikenali di y = " + y);
    }
    // Model berhenti setelah sebanyak nomor yang diminta, jadi yang tergeser keluar tidak ikut dijawab.
    int most = asked;
    if (asked > 1 && n > asked) return String.join("\n", out.toString().lines().limit(most).toList());
    return out.toString();
  }

  private static boolean at(Gray image, Gray piece, int x, int y) {
    if (x + piece.w > image.w || y + piece.h > image.h) return false;
    for (int r = 0; r < piece.h; r++) for (int c = 0; c < piece.w; c++) if (image.at(x + c, y + r) != piece.at(c,
        r)) return false;
    return new Box(0, 0, piece.w, piece.h).width() > 0;
  }
}

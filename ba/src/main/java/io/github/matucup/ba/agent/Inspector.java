package io.github.matucup.ba.agent;

import io.github.matucup.ba.check.Audit;
import io.github.matucup.ba.pdf.BaException;
import io.github.matucup.ba.pdf.Glyph;
import io.github.matucup.ba.pdf.PageImage;
import io.github.matucup.ba.pdf.PdfFile;
import io.github.matucup.ba.read.Cancel;
import io.github.matucup.ba.read.GridReader;
import io.github.matucup.ba.read.Vision;
import io.github.matucup.ba.table.Box;
import io.github.matucup.ba.table.Cell;
import io.github.matucup.ba.table.Column;
import io.github.matucup.ba.table.Numbers;
import io.github.matucup.ba.table.RawTable;
import io.github.matucup.ba.table.Role;
import io.github.matucup.ba.table.Row;
import io.github.matucup.ba.table.Table;
import io.github.matucup.ba.table.TableBuilder;
import io.github.matucup.ba.vision.Deskew;
import io.github.matucup.ba.vision.Gray;
import io.github.matucup.ba.vision.Grid;
import io.github.matucup.ba.vision.GridFinder;
import io.github.matucup.ba.vision.Ink;
import io.github.matucup.ba.vision.Orientation;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;

/**
 * Agen pemeriksa. Urutannya: temukan tabel, baca isinya, periksa hitungannya, lalu baca ulang sel yang membuat hitungan
 * tidak cocok sebelum menyatakan dokumennya yang salah.
 *
 * <p>Qwen hanya bertugas membaca. Ia tidak pernah diberi tahu angka yang diharapkan, karena model yang tahu jawabannya
 * akan "membaca" jawaban itu walaupun yang tercetak berbeda.
 */
public final class Inspector {
  /** Batas sel yang dibaca ulang per tabel; lebih dari ini berarti masalahnya bukan salah baca satu dua angka. */
  private static final int MAX_REREAD = 80;
  private static final int ROUNDS = 3;
  /** Batas angka tanpa rumus pembanding yang dibaca dua kali per halaman. */
  private static final int MAX_CONFIRM = 160;
  /** Pembacaan ulang memakai lembar yang lebih pendek daripada pembacaan pertama. */
  private static final int FEW = 12;
  private static final int MAX_LETTERS = 3;
  /** Seberapa gelap tulisan pada pindaian dibanding kertas di sekitarnya. */
  private static final double SCAN = 0.18;

  private final Vision vision;
  private final Listener listener;
  private final Cancel cancel;

  /** @param vision model pembaca gambar, atau null bila tidak ada; halaman digital tetap bisa diperiksa tanpanya */
  public Inspector(Vision vision, Listener listener, Cancel cancel) {
    this.vision = vision;
    this.listener = listener;
    this.cancel = cancel;
  }

  /** Kerangka tabel pindaian yang menunggu dibaca, beserta cara menegakkan halamannya. */
  private record Pending(int index, int quarters, double angle, List<Grid> grids) {
    Gray upright(Gray page) {
      Gray turned = page.turn(quarters);
      return Math.abs(angle) > 0.03 ? turned.rotate(angle) : turned;
    }
  }

  /** @param wanted halaman yang diperiksa, mulai dari 1 */
  public void run(byte[] data, Document doc, IntPredicate wanted) throws BaException {
    try (PdfFile file = PdfFile.open(data)) {
      List<RawTable> raws = new ArrayList<>();
      List<Pending> scans = new ArrayList<>();
      survey(file, doc, wanted, raws, scans);
      rebuild(doc, raws);
      if (!scans.isEmpty()) read(file, doc, raws, scans);
      if (vision != null) {
        int solved = Interpreter.run(doc, vision, cancel);
        if (solved > 0) listener.step("Qwen mengenali arti " + solved + " kolom, dan angkanya membenarkan.");
        listener.changed();
        confirm(file, doc, raws, scans);
        letters(file, doc);
      }
      summary(doc);
    } catch (IOException e) {
      throw new BaException("File tidak bisa ditutup: " + e.getMessage(), e);
    }
  }

  // ---------------------------------------------------------------- menemukan tabel

  private void survey(PdfFile file, Document doc, IntPredicate wanted, List<RawTable> raws,
      List<Pending> scans) throws BaException {
    int n = file.pages();
    listener.step(n == 1 ? "Membuka 1 halaman." : "Membuka " + n + " halaman.");
    for (int i = 0; i < n; i++) {
      cancel.check();
      if (!wanted.test(i + 1)) continue;
      PageImage p = file.page(i);
      Pending pose = p.scanned() ? pose(i, p) : new Pending(i, 0, 0, List.of());
      Gray image = pose.upright(p.image());
      List<Grid> framed = GridFinder.find(ink(p, image), p.dpi()).stream().map(g -> g.splitBands(p.dpi()))
          .filter(Inspector::tabular).toList();
      List<Grid> grids = framed.stream().filter(g -> !g.drawing(p.dpi())).toList();
      Page page = new Page(p.number(), p.scanned(), image, p.dpi());
      page.tables = grids.size();
      page.cells = grids.stream().mapToInt(Inspector::filled).sum();
      doc.pages.add(page);
      List<Grid> images = new ArrayList<>();
      for (Grid g : grids) {
        RawTable raw = p.scanned() ? null : text(p, g);
        if (raw == null) images.add(g);
        else raws.add(raw);
      }
      if (images.isEmpty()) {
        page.state = grids.isEmpty() ? Page.State.SKIPPED : Page.State.DONE;
        if (grids.isEmpty()) {
          page.note = framed.isEmpty() ? "Tidak ada tabel bergaris." : "Garis di halaman ini gambar, bukan tabel.";
        }
      } else {
        scans.add(new Pending(i, pose.quarters, pose.angle, images));
      }
      if (!p.scanned()) doc.claims.addAll(Claims.find(p.number(), prose(p, grids)));
      if (!grids.isEmpty()) {
        listener.step("Halaman " + p.number() + ": " + (images.isEmpty() ? "digital" : "pindaian") + ", "
            + describe(grids) + ".");
      }
      listener.changed();
    }
  }

  /** Mengukur putaran dan kemiringan pindaian. */
  private static Pending pose(int index, PageImage p) {
    int quarters = Orientation.quarters(p.image(), p.dpi(), SCAN);
    return new Pending(index, quarters, Deskew.angle(ink(p, p.image().turn(quarters))), List.of());
  }

  private static Ink ink(PageImage p, Gray image) {
    // Pindaian berderau butuh ambang lebih tinggi; halaman digital bersih, tetapi garisnya sering abu-abu muda.
    return Ink.of(image, p.dpi() / 8, p.scanned() ? SCAN : 0.10);
  }

  private static int filled(Grid g) {
    return (int) g.slots.stream().filter(s -> !s.empty()).count();
  }

  /** Kotak tanda tangan dan kop surat juga bergaris, tetapi terlalu kecil untuk sebuah lampiran progres. */
  private static boolean tabular(Grid g) {
    return (g.rows >= 3 && g.cols >= 3 || g.rows >= 2 && g.cols >= 4) && filled(g) >= 8;
  }

  private static String describe(List<Grid> grids) {
    List<String> parts = grids.stream().map(g -> "tabel " + g.rows + " baris × " + g.cols + " kolom").toList();
    return String.join(", ", parts);
  }

  /** Isi tabel dari lapisan teks, atau null bila tabelnya ternyata gambar yang ditempel di halaman digital. */
  private static RawTable text(PageImage p, Grid g) {
    List<Cell> cells = new ArrayList<>();
    int inked = 0;
    int written = 0;
    for (Grid.Slot s : g.slots) {
      List<Glyph> inside = p.glyphs().stream()
          .filter(x -> s.box().contains(x.x() + x.width() / 2, x.y() - x.size() * 0.3)).toList();
      List<String> lines = Glyph.lines(inside).stream().map(Glyph.Line::text).toList();
      String text = String.join(" ", lines);
      if (!s.empty()) inked++;
      if (!text.isEmpty()) written++;
      cells.add(new Cell(p.number(), s.box(), s.c1() - s.c0(), text, Cell.Source.TEXT));
    }
    return written * 2 < inked ? null : new RawTable(p.number(), g, cells);
  }

  /** Tulisan di luar tabel. */
  private static String prose(PageImage p, List<Grid> grids) {
    List<Glyph> outside = p.glyphs().stream().filter(x -> grids.stream().noneMatch(g -> g.box.contains(x.x(), x.y())))
        .toList();
    return String.join(" ", Glyph.lines(outside).stream().map(Glyph.Line::text).toList());
  }

  // ---------------------------------------------------------------- membaca pindaian

  private void read(PdfFile file, Document doc, List<RawTable> raws, List<Pending> scans) throws BaException {
    int total = scans.stream().flatMap(s -> s.grids.stream()).mapToInt(Inspector::filled).sum();
    if (vision == null) {
      for (Pending s : scans) {
        Page page = page(doc, s.index + 1);
        page.state = Page.State.SKIPPED;
        page.note = "Halaman ini pindaian; butuh Qwen untuk membacanya.";
      }
      String which = scans.size() == 1 ? "Halaman " + (scans.get(0).index + 1) : scans.size() + " halaman";
      doc.notes.add(which + " berupa pindaian dan belum dibaca, karena Qwen belum siap. "
          + "Nyalakan Ollama dan pilih modelnya, lalu periksa ulang.");
      return;
    }
    int[] done = {0};
    listener.progress(0, total);
    for (Pending s : scans) {
      Page page = page(doc, s.index + 1);
      page.state = Page.State.READING;
      int own = s.grids.stream().mapToInt(Inspector::filled).sum();
      listener.step("Membaca halaman " + page.number + " dengan Qwen: " + own + " sel.");
      listener.changed();
      PageImage p = file.page(s.index);
      GridReader reader = new GridReader(vision, s.upright(p.image()), p.dpi(), cancel, n -> {
        done[0] += n;
        listener.progress(Math.min(done[0], total), total);
      });
      try {
        List<RawTable> read = new ArrayList<>();
        for (Grid g : s.grids) {
          List<String> texts = reader.read(g);
          List<Cell> cells = new ArrayList<>();
          for (int i = 0; i < g.slots.size(); i++) {
            Grid.Slot slot = g.slots.get(i);
            cells.add(new Cell(p.number(), slot.box(), slot.c1() - slot.c0(), texts.get(i), Cell.Source.QWEN));
          }
          read.add(new RawTable(p.number(), g, cells));
        }
        raws.addAll(read);
        page.state = Page.State.DONE;
        raws.sort(Comparator.comparingInt(RawTable::page));
        rebuild(doc, raws);
        reread(doc, p.number(), reader, read);
      } catch (BaException e) {
        page.state = Page.State.FAILED;
        page.note = e.getMessage();
        throw e;
      }
      listener.changed();
    }
  }

  private static Page page(Document doc, int number) {
    return doc.pages.stream().filter(p -> p.number == number).findFirst().orElseThrow();
  }

  private void rebuild(Document doc, List<RawTable> raws) {
    doc.tables(TableBuilder.build(raws));
    listener.changed();
  }

  // ---------------------------------------------------------------- membaca ulang

  /**
   * Hitungan yang tidak cocok pada pindaian bisa berarti dokumennya salah atau Qwen salah baca. Sel yang terlibat
   * dibaca lagi dari potongan yang diperbesar; bila hasilnya berbeda, pembacaan ketiga yang memutuskan.
   */
  private void reread(Document doc, int number, GridReader reader, List<RawTable> own) throws BaException {
    Set<Cell> tried = new HashSet<>();
    for (int round = 0; round < ROUNDS; round++) {
      List<Cell> suspects = suspects(doc, number, tried);
      if (suspects.isEmpty()) return;
      if (suspects.size() > MAX_REREAD) suspects = suspects.subList(0, MAX_REREAD);
      tried.addAll(suspects);
      listener.step("Halaman " + number + ": ada yang belum cocok, membaca ulang " + suspects.size()
          + " sel dari gambar yang diperbesar.");
      settle(doc, number, reader, own, suspects);
    }
  }

  /**
   * Angka yang tidak ikut rumus mana pun tidak akan ketahuan salahnya dari hitungan, jadi dibaca sekali lagi dari
   * potongan yang berbeda. Dikerjakan setelah semua halaman selesai, karena total di halaman terakhir bisa menguji angka
   * di halaman pertama.
   */
  private void confirm(PdfFile file, Document doc, List<RawTable> raws, List<Pending> scans) throws BaException {
    for (Pending s : scans) {
      int number = s.index + 1;
      List<Cell> alone = new ArrayList<>();
      for (int i = 0; i < doc.tables().size(); i++) {
        Table t = doc.tables().get(i);
        Audit a = doc.audits().get(i);
        for (Row r : t.rows) {
          for (int c = 0; c < r.cells.size(); c++) {
            Cell x = r.cell(c);
            if (r.page == number && a.blind(t, c, x) && x.readings() < 2 && x.other() == null && !dash(x)) alone.add(x);
          }
        }
      }
      if (alone.isEmpty()) continue;
      if (alone.size() > MAX_CONFIRM) alone = alone.subList(0, MAX_CONFIRM);
      listener.step("Halaman " + number + ": " + alone.size()
          + " angka tidak punya rumus pembanding, dibaca sekali lagi untuk memastikan.");
      PageImage p = file.page(s.index);
      GridReader reader = new GridReader(vision, s.upright(p.image()), p.dpi(), cancel, n -> {});
      settle(doc, number, reader, raws.stream().filter(r -> r.page() == number).toList(), alone);
    }
  }

  /** Strip dikenali dari bentuknya, bukan dibaca Qwen. */
  private static boolean dash(Cell c) {
    return c.text().equals("-");
  }

  /** Membaca ulang sel-sel ini; bila bacaan kedua berbeda dari yang pertama, bacaan ketiga yang memutuskan. */
  private void settle(Document doc, int number, GridReader reader, List<RawTable> own, List<Cell> cells)
      throws BaException {
    List<GridReader.Piece> pieces = cells.stream().map(c -> piece(own, c)).toList();
    List<String> second = again(reader, pieces, 1.6);
    List<Integer> split = new ArrayList<>();
    for (int i = 0; i < pieces.size(); i++) {
      if (same(cells.get(i).text(), second.get(i))) cells.get(i).confirm();
      else split.add(i);
    }
    if (!split.isEmpty()) {
      List<String> third = again(reader, split.stream().map(pieces::get).toList(), 2.3);
      int changed = 0;
      for (int k = 0; k < split.size(); k++) {
        Cell c = cells.get(split.get(k));
        String two = second.get(split.get(k));
        String three = third.get(k);
        if (same(three, two) && !two.isBlank()) {
          c.replace(two, 2);
          changed++;
        } else if (same(three, c.text())) {
          c.confirm();
        } else {
          c.doubt(two.isBlank() ? three : two);
        }
      }
      if (changed > 0) {
        listener.step("Halaman " + number + ": " + changed + " sel ternyata salah baca dan sudah dibetulkan.");
      }
    }
    for (Table t : doc.tables()) if (t.rows.stream().anyMatch(r -> r.page == number)) doc.recheck(t);
    listener.changed();
  }

  private static List<String> again(GridReader reader, List<GridReader.Piece> pieces, double zoom) throws BaException {
    List<String> out = new ArrayList<>();
    for (int i = 0; i < pieces.size(); i += FEW) {
      out.addAll(reader.cells(pieces.subList(i, Math.min(pieces.size(), i + FEW)), zoom));
    }
    return out;
  }

  private static GridReader.Piece piece(List<RawTable> own, Cell cell) {
    for (RawTable raw : own) {
      int i = raw.cells().indexOf(cell);
      if (i >= 0) return new GridReader.Piece(raw.grid(), raw.grid().slots.get(i));
    }
    throw new IllegalStateException("Sel tidak berasal dari halaman ini.");
  }

  /**
   * Sel di halaman ini yang patut diragukan: yang membuat hitungan tidak cocok, yang seharusnya angka tetapi tidak
   * terbaca sebagai angka, dan angka yang nyasar di kolom teks karena model membalik urutan dua sel.
   */
  private static List<Cell> suspects(Document doc, int number, Set<Cell> tried) {
    List<Cell> out = new ArrayList<>();
    List<Table> tables = doc.tables();
    List<Audit> audits = doc.audits();
    for (int i = 0; i < tables.size(); i++) {
      out.addAll(audits.get(i).suspects());
      for (Column c : tables.get(i).columns) out.addAll(misfits(tables.get(i), c));
    }
    Set<Cell> seen = new HashSet<>();
    out.removeIf(c -> c.page != number || c.source() != Cell.Source.QWEN || c.readings() > 1 || tried.contains(c)
        || !seen.add(c));
    return out;
  }

  /** Sel yang jenis isinya berbeda dari sel lain di kolomnya. */
  private static List<Cell> misfits(Table t, Column c) {
    Role.Measure measure = c.role.measure();
    if (measure == Role.Measure.NUMBER || measure == Role.Measure.LABEL) return List.of();
    List<Cell> filled = t.rows.stream().filter(r -> r.kind != Row.Kind.OTHER).map(r -> r.cell(c.index))
        .filter(x -> x != null && !x.blank() && !Numbers.isExcelError(x.text())).toList();
    if (t.numeric(c.index)) {
      int usual = decimals(filled);
      return filled.stream().filter(x -> x.number() == null || usual > 0 && fractional(x)
          && x.number().decimals() != usual).toList();
    }
    List<Cell> numbers = filled.stream().filter(x -> x.number() != null).toList();
    return numbers.size() * 3 <= filled.size() ? numbers : List.of();
  }

  /**
   * Jumlah desimal yang dipakai hampir semua angka di sebuah kolom, atau nol bila bercampur. Angka yang kehilangan
   * desimal terakhirnya tidak akan ketahuan dari rumus, karena batas pembulatannya ikut melonggar.
   */
  private static int decimals(List<Cell> filled) {
    Map<Integer, Integer> counts = new HashMap<>();
    int all = 0;
    for (Cell x : filled) {
      if (x.number() == null || !fractional(x)) continue;
      counts.merge(x.number().decimals(), 1, Integer::sum);
      all++;
    }
    for (Map.Entry<Integer, Integer> e : counts.entrySet()) {
      if (e.getValue() >= 5 && e.getValue() * 5 >= all * 4) return e.getKey();
    }
    return 0;
  }

  /** Bukan "0", "-", atau "100", yang memang lazim ditulis tanpa desimal di kolom apa pun. */
  private static boolean fractional(Cell x) {
    return x.number().decimals() > 0 || !x.number().isZero() && x.number().toDouble() != 100;
  }

  /** Dua hasil baca dianggap sama bila hanya berbeda spasi atau huruf besar. */
  private static boolean same(String a, String b) {
    return Numbers.squeeze(a).equals(Numbers.squeeze(b));
  }

  // ---------------------------------------------------------------- surat

  /**
   * Mencari persentase progres di surat yang mendahului lampiran, untuk dicocokkan dengan totalnya. Hanya beberapa
   * halaman terdekat, karena membaca satu halaman surat penuh cukup lama di komputer tanpa kartu grafis.
   */
  private void letters(PdfFile file, Document doc) throws BaException {
    int first = doc.tables().stream().flatMap(t -> t.rows.stream()).mapToInt(r -> r.page).min().orElse(0);
    if (!doc.claims.isEmpty() || !Claims.comparable(doc)) return;
    List<Page> pages = doc.pages.stream().filter(p -> p.scanned && p.number <= first).toList();
    for (Page page : pages.subList(Math.max(0, pages.size() - MAX_LETTERS), pages.size())) {
      Gray image = page.image();
      Ink ink = Ink.of(image, page.dpi / 8, SCAN);
      List<Grid> grids = GridFinder.find(ink, page.dpi);
      int bottom = grids.stream().filter(Inspector::tabular).mapToInt(g -> g.box.y0()).min().orElse(image.h);
      Box area = ink.bounds(new Box(image.w / 40, image.h / 60, image.w - image.w / 40, bottom - page.dpi / 20));
      if (area == null || area.height() < page.dpi / 2) continue;
      int[] heights = ink.lines(area, page.dpi).stream().mapToInt(Box::height).sorted().toArray();
      if (heights.length < 2) continue;
      double scale = Math.min(1, 17.0 / Math.max(6, heights[heights.length / 2]));
      scale = Math.min(scale, Math.sqrt(1_900_000.0 / ((double) area.width() * area.height())));
      listener.step("Mencari persentase progres di surat halaman " + page.number + ".");
      doc.claims.addAll(Claims.find(page.number,
          vision.ask(Claims.PROMPT, image.crop(area.grow(8)).scale(scale), 300, cancel)));
      listener.changed();
    }
  }

  // ---------------------------------------------------------------- penutup

  private void summary(Document doc) {
    int checked = doc.audits().stream().mapToInt(Audit::checked).sum();
    int matched = doc.audits().stream().mapToInt(Audit::matched).sum();
    if (doc.tables().isEmpty()) listener.step("Tidak ada tabel angka yang ditemukan.");
    else listener.step("Selesai: " + matched + " dari " + checked + " hubungan hitung cocok.");
  }
}

package io.github.matucup.ba.read;

import io.github.matucup.ba.pdf.BaException;
import io.github.matucup.ba.table.Box;
import io.github.matucup.ba.vision.Gray;
import io.github.matucup.ba.vision.Grid.Slot;
import io.github.matucup.ba.vision.Grid;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;

/**
 * Membaca isi tabel pindaian dengan Qwen.
 *
 * <p>Halaman tidak dikirim utuh: Ollama mengecilkan gambar besar sampai angka kecil kabur, dan model kecil mudah salah
 * menempatkan kolom. Kolom angka dipotong per beberapa baris, lalu jumlah sel yang dijawab dicocokkan dengan jumlah sel
 * yang memang bertinta. Baris yang tidak cocok, juga nomor dan uraian, dibaca sel demi sel.
 */
public final class GridReader {
  private static final int MAX_ROWS = 6;
  private static final int MAX_CELLS = 64;
  /** Sekitar 1.500 token gambar, masih di bawah batas pengecilan Ollama. */
  private static final int MAX_PIXELS = 1_500_000;
  private static final int SHEET = 20;
  /**
   * Tinggi angka yang nyaman dibaca model, dalam piksel. Lebih besar hanya memperlama, lebih kecil mulai salah baca.
   */
  private static final double TEXT_HEIGHT = 13;
  private static final Pattern LABEL = Pattern.compile("^\\W{0,4}B\\s?(\\d{1,2})\\**\\s*[:|.]\\s*(.*)$");
  /** Nomor item yang tergabung dengan uraiannya: "A.2 OPTICAL GROUND WIRE". */
  private static final Pattern MERGED = Pattern.compile("^(\\(?(?:[A-Za-z]|[IVXivx]{1,5}|\\d{1,3})(?:\\.[A-Za-z0-9]{1,4})*[.)]?)\\s+(\\S.*)$");

  private final Vision vision;
  private final Gray page;
  private final int dpi;
  private final Cancel cancel;
  private final IntConsumer progress;

  /** @param progress dipanggil setiap kali sejumlah sel selesai dibaca */
  public GridReader(Vision vision, Gray page, int dpi, Cancel cancel, IntConsumer progress) {
    this.vision = vision;
    this.page = page;
    this.dpi = dpi;
    this.cancel = cancel;
    this.progress = progress;
  }

  /** Isi setiap sel, seurutan dengan {@code grid.slots}. Sel kosong berisi teks kosong. */
  public List<String> read(Grid grid) throws BaException {
    String[] out = new String[grid.slots.size()];
    Arrays.fill(out, "");
    int split = split(grid);
    List<Integer> loose = new ArrayList<>();
    for (int i = 0; i < grid.slots.size(); i++) {
      if (grid.slots.get(i).c0() < split && !grid.slots.get(i).empty()) loose.add(i);
    }
    loose.addAll(strips(grid, split, out));
    loose.sort(null);
    for (int i = 0; i < loose.size(); i += SHEET) {
      List<Integer> part = loose.subList(i, Math.min(loose.size(), i + SHEET));
      List<String> texts = cells(part.stream().map(k -> crop(grid, grid.slots.get(k))).toList(), 1);
      for (int k = 0; k < part.size(); k++) out[part.get(k)] = texts.get(k);
      progress.accept(part.size());
    }
    return Arrays.asList(out);
  }

  /**
   * Batas antara kolom nomor dan uraian di kiri dengan kolom angka di kanan. Pada baris yang penuh angka, model kecil
   * cenderung melewatkan uraiannya atau mengulang-ulangnya, jadi uraian dibaca sel demi sel dan hanya angkanya yang
   * dibaca per baris.
   */
  private static int split(Grid grid) {
    int[] width = new int[grid.cols];
    for (Slot s : grid.slots) if (s.c1() == s.c0() + 1) width[s.c0()] = Math.max(width[s.c0()], s.box().width());
    int widest = 0;
    for (int c = 0; c < (grid.cols + 1) / 2; c++) if (width[c] > width[widest]) widest = c;
    return widest + 1;
  }

  /** Membaca kolom angka, mulai dari kolom {@code from}. Hasilnya sel yang masih harus dibaca satu per satu. */
  private List<Integer> strips(Grid grid, int from, String[] out) throws BaException {
    double scale = scale(grid);
    List<Integer> loose = new ArrayList<>();
    List<List<Integer>> tile = new ArrayList<>();
    int cells = 0;
    double area = 0;
    for (int r = 0; r < grid.rows; r++) {
      List<Integer> filled = new ArrayList<>();
      for (int i = 0; i < grid.slots.size(); i++) {
        Slot s = grid.slots.get(i);
        if (s.r0() == r && s.c0() >= from && !s.empty()) filled.add(i);
      }
      if (filled.isEmpty()) continue;
      if (irregular(grid, r)) {
        loose.addAll(filled);
        continue;
      }
      Box box = strip(grid, filled);
      double size = scale * scale * box.width() * box.height();
      if (!tile.isEmpty() && (tile.size() >= MAX_ROWS || cells + filled.size() > MAX_CELLS
          || area + size > MAX_PIXELS)) {
        loose.addAll(tile(grid, tile, out));
        tile = new ArrayList<>();
        cells = 0;
        area = 0;
      }
      tile.add(filled);
      cells += filled.size();
      area += size;
    }
    if (!tile.isEmpty()) loose.addAll(tile(grid, tile, out));
    return loose;
  }

  /** Bagian baris yang dikirim ke model: dari sel terisi pertama sampai terakhir. */
  private Box strip(Grid grid, List<Integer> row) {
    Box box = row.stream().map(i -> grid.slots.get(i).box()).reduce(Box::union).orElseThrow();
    int pad = Math.max(3, dpi / 60);
    return new Box(box.x0() - pad, box.y0() - 1, box.x1() + pad, box.y1() + 1);
  }

  /** Baris header bertingkat: ada sel yang menyatu ke bawah, sehingga tidak bisa dipotong mendatar. */
  private static boolean irregular(Grid grid, int r) {
    return grid.slots.stream().anyMatch(s -> s.r0() <= r && s.r1() > r && s.r1() - s.r0() > 1 && !s.empty());
  }

  // ---------------------------------------------------------------- potongan baris

  /** @return sel yang belum terbaca dan harus dibaca satu per satu */
  private List<Integer> tile(Grid grid, List<List<Integer>> rows, String[] out) throws BaException {
    Map<Integer, String[]> answer = rows(vision.ask(prompt(rows), image(grid, rows), budget(grid, rows), cancel),
        rows.size());
    List<List<Integer>> missed = new ArrayList<>();
    double pace = pace(grid, rows, answer);
    for (int i = 0; i < rows.size(); i++) {
      List<Integer> row = rows.get(i);
      List<String> texts = answer.containsKey(i + 1) ? align(answer.get(i + 1), row.size()) : null;
      boolean sound = texts != null;
      for (int k = 0; sound && k < row.size(); k++) sound = plausible(texts.get(k), grid.slots.get(row.get(k)), pace);
      if (!sound) {
        missed.add(row);
        continue;
      }
      for (int k = 0; k < row.size(); k++) out[row.get(k)] = texts.get(k);
      progress.accept(row.size());
    }
    List<Integer> left = new ArrayList<>();
    if (missed.size() > 1 && missed.size() < rows.size()) return tile(grid, missed, out);
    missed.forEach(left::addAll);
    return left;
  }

  /**
   * Perbandingan panjang teks dengan lebar tintanya untuk huruf di potongan ini, dari mediannya; 1 bila datanya kurang.
   */
  private static double pace(Grid grid, List<List<Integer>> rows, Map<Integer, String[]> answer) {
    List<Double> ratios = new ArrayList<>();
    for (int i = 0; i < rows.size(); i++) {
      List<String> texts = answer.containsKey(i + 1) ? align(answer.get(i + 1), rows.get(i).size()) : null;
      for (int k = 0; texts != null && k < texts.size(); k++) {
        double ink = ink(grid.slots.get(rows.get(i).get(k)));
        if (texts.get(k).length() >= 4 && ink > 0) ratios.add(units(texts.get(k)) / ink);
      }
    }
    if (ratios.size() < 6) return 1;
    ratios.sort(null);
    return Math.max(0.6, Math.min(1.6, ratios.get(ratios.size() / 2)));
  }

  /** Lebar teks dibanding tinggi huruf besarnya, pada huruf yang lazim dipakai (Arial, Calibri). */
  private static double units(String text) {
    return text.codePoints().mapToDouble(c -> ".,:;'|iIl!()- ".indexOf(c) >= 0 ? 0.42
        : Character.isUpperCase(c) || c == '%' || c == '&' ? 0.98 : 0.78).sum();
  }

  /**
   * Apakah panjang jawaban sepadan dengan lebar tulisannya. Jawaban yang bergeser satu kolom atau dikarang model hampir
   * selalu ketahuan dari sini, tanpa perlu tahu isinya.
   *
   * @param pace hasil {@link #pace}: hurufnya lebih rapat atau lebih renggang daripada biasanya
   */
  static boolean plausible(String text, Slot slot, double pace) {
    double ink = ink(slot) * pace;
    double units = units(text);
    // Angka lebarnya nyaris tetap, jadi bisa dinilai ketat; kata-kata lebih beragam.
    if (text.matches("[\\p{L}. ]{0,4}[\\d.,\\- ]+%?")) return Math.abs(units - ink) <= 0.22 * ink + 0.8;
    if (slot.lines().size() == 1 && text.length() < 9) return units <= 1.5 * ink + 0.5 && units >= 0.6 * ink - 0.6;
    return units <= 1.9 * ink + 1.2 && units >= 0.45 * ink - 1.2;
  }

  private static String prompt(List<List<Integer>> rows) {
    StringBuilder s = new StringBuilder("Gambar ini potongan tabel. Label B1 sampai B" + rows.size()
        + " di tepi kiri menandai setiap baris. Salin isi setiap "
        + "baris persis seperti tertulis, satu baris jawaban per label, dengan format: B1: isi sel | isi sel | isi sel. Garis tegak pada gambar adalah "
        + "batas sel. Sel yang terdiri atas beberapa baris ditulis sebagai satu sel. Lewati sel kosong. Jumlah sel berisi: ");
    for (int i = 0; i < rows.size(); i++) {
      s.append(i > 0 ? ", " : "").append("B").append(i + 1).append(" = ").append(rows.get(i).size());
    }
    return s.append(". Jangan mengubah angka, titik, koma, atau tanda persen, dan jangan menambah penjelasan.").toString();
  }

  /** Baris-baris yang diminta, disusun ke bawah dengan labelnya di tepi kiri. */
  private Gray image(Grid grid, List<List<Integer>> rows) {
    return Sheet.labelled(rows.stream().map(row -> picture(grid, row)).toList());
  }

  /** Gambar satu baris, dalam ukuran yang nyaman dibaca model. */
  Gray picture(Grid grid, List<Integer> row) {
    return legible(page.crop(strip(grid, row)), grid);
  }

  private static Gray legible(Gray g, Grid grid) {
    double scale = scale(grid);
    return Math.abs(scale - 1) < 0.08 ? g : g.scale(scale);
  }

  /** Pembesaran yang membuat tinggi tulisan di tabel ini mendekati {@link #TEXT_HEIGHT}. */
  private static double scale(Grid grid) {
    int[] heights = grid.slots.stream().flatMap(s -> s.lines().stream()).mapToInt(Box::height).sorted().toArray();
    if (heights.length == 0) return 1;
    return Math.max(0.4, Math.min(2.5, TEXT_HEIGHT / Math.max(4, heights[heights.length / 2])));
  }

  /**
   * Batas panjang jawaban: perkiraan jumlah huruf dari lebar tintanya (satu angka kira-kira satu token), dilebihkan.
   */
  private static int budget(Grid grid, List<List<Integer>> rows) {
    double tokens = 100;
    for (List<Integer> row : rows) {
      for (int i : row) tokens += 6 + 2.6 * ink(grid.slots.get(i));
    }
    return (int) Math.min(6000, tokens);
  }

  /** Panjang seluruh tulisan di sebuah sel dibanding tinggi hurufnya. */
  private static double ink(Slot slot) {
    return slot.lines().stream().mapToDouble(l -> l.width() / (double) Math.max(l.height(), 6)).sum();
  }

  /** Isi setiap baris menurut labelnya, sudah dipecah per sel. */
  static Map<Integer, String[]> rows(String answer, int n) {
    Map<Integer, String[]> out = new TreeMap<>();
    int last = 0;
    for (String raw : answer.split("\\R")) {
      java.util.regex.Matcher m = LABEL.matcher(raw.strip());
      if (!m.matches()) continue;
      int k = Integer.parseInt(m.group(1));
      if (k <= last || k > n) continue;
      last = k;
      out.put(k, m.group(2).split("\\|", -1));
    }
    return out;
  }

  /** Mencocokkan jawaban dengan sel yang bertinta, atau null bila jumlahnya berbeda. */
  static List<String> align(String[] fields, int expected) {
    List<String> texts = new ArrayList<>();
    for (String f : fields) {
      String t = clean(f);
      if (!t.isEmpty()) texts.add(t);
    }
    if (texts.size() == expected - 1 && !texts.isEmpty()) {
      java.util.regex.Matcher m = MERGED.matcher(texts.get(0));
      if (m.matches()) {
        texts.set(0, m.group(1));
        texts.add(1, m.group(2));
      }
    }
    return texts.size() == expected ? texts : null;
  }

  /** Membuang hiasan yang kadang ditambahkan model. */
  static String clean(String s) {
    return s.replace("**", "").replaceAll("(?i)<br\\s*/?>", " ").replaceAll("</?(b|strong|i|em|u|sup|sub)>", "")
        .replaceAll("^\\$(.*)\\$$", "$1")
        .replaceAll("\\\\[()]|\\\\%", s.contains("\\%") ? "%" : "").replaceAll("\\^\\{?([23])\\}?", "$1")
        .replaceAll("\\s+", " ").strip();
  }

  // ---------------------------------------------------------------- sel satu per satu

  /** Potongan gambar satu sel, dipangkas sampai batas tulisannya. */
  public Gray crop(Grid grid, Slot s) {
    Box box = s.box();
    if (s.empty()) return legible(page.crop(box), grid);
    Box tight = s.lines().stream().reduce(Box::union).orElseThrow().grow(Math.max(4, dpi / 40));
    int edge = Math.max(2, dpi / 100);
    return legible(page.crop(new Box(Math.max(tight.x0(), box.x0() + edge), Math.max(tight.y0(), box.y0() + edge),
        Math.min(tight.x1(), box.x1() - edge), Math.min(tight.y1(), box.y1() - edge))), grid);
  }

  /**
   * Membaca potongan-potongan sel lewat lembar bernomor.
   *
   * @param zoom pembesaran; pembacaan ulang memakai ukuran berbeda supaya kesalahan yang sama tidak terulang
   */
  public List<String> cells(List<Gray> pieces, double zoom) throws BaException {
    String[] out = new String[pieces.size()];
    Arrays.fill(out, "");
    List<Integer> open = new ArrayList<>();
    for (int i = 0; i < out.length; i++) open.add(i);
    // Potongan yang tidak dijawab ditanyakan lagi dalam lembar yang makin kecil, sampai sendirian.
    for (int size = out.length; !open.isEmpty(); size = Math.max(1, size / 3)) {
      List<Integer> missed = new ArrayList<>();
      for (int i = 0; i < open.size(); i += size) {
        List<Integer> part = open.subList(i, Math.min(open.size(), i + size));
        Map<Integer, String> answer = ask(part.stream().map(k -> pieces.get(k).scale(zoom)).toList());
        for (int k = 0; k < part.size(); k++) {
          if (answer.containsKey(k + 1)) out[part.get(k)] = clean(answer.get(k + 1));
          else missed.add(part.get(k));
        }
      }
      open = missed;
      if (size == 1) break;
    }
    return Arrays.asList(out);
  }

  private Map<Integer, String> ask(List<Gray> pieces) throws BaException {
    double tokens = 100 + pieces.stream().mapToDouble(p -> 8 + p.w * Math.max(1, p.h / (2.2 * TEXT_HEIGHT)) / 3.5)
        .sum();
    return Sheet.parse(vision.ask(Sheet.prompt(pieces.size()), Sheet.compose(pieces), (int) Math.min(6000, tokens),
        cancel), pieces.size());
  }
}

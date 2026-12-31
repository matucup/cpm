package io.github.matucup.ba.read;

import io.github.matucup.ba.pdf.BaException;
import io.github.matucup.ba.table.Box;
import io.github.matucup.ba.vision.Gray;
import io.github.matucup.ba.vision.Grid.Slot;
import io.github.matucup.ba.vision.Grid;
import io.github.matucup.ba.vision.Ink;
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
  /** Pangkat pada "m²" dan "m³" terlalu kecil pada ukuran biasa, dan lebih sering benar tanpa uraian di lembar yang sama. */
  private static final double UNIT_ZOOM = 1.4;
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
    int label = widest(grid);
    int split = split(grid, label);
    List<Integer> loose = new ArrayList<>();
    List<Integer> units = new ArrayList<>();
    int dashes = 0;
    for (int i = 0; i < grid.slots.size(); i++) {
      Slot s = grid.slots.get(i);
      if (dash(s)) {
        out[i] = "-";
        dashes++;
      } else if (s.c0() < split && !s.empty()) {
        (s.c0() > label ? units : loose).add(i);
      }
    }
    if (dashes > 0) progress.accept(dashes);
    loose.addAll(strips(grid, split, out));
    loose.sort(null);
    sheets(grid, units, UNIT_ZOOM, out);
    sheets(grid, loose, 1, out);
    return Arrays.asList(out);
  }

  private void sheets(Grid grid, List<Integer> slots, double zoom, String[] out) throws BaException {
    for (int i = 0; i < slots.size(); i += SHEET) {
      List<Integer> part = slots.subList(i, Math.min(slots.size(), i + SHEET));
      List<String> texts = cells(part.stream().map(k -> new Piece(grid, grid.slots.get(k))).toList(), zoom);
      for (int k = 0; k < part.size(); k++) out[part.get(k)] = texts.get(k);
      progress.accept(part.size());
    }
  }

  /** Kolom uraian: yang terlebar di paruh kiri tabel. */
  private static int widest(Grid grid) {
    int[] width = new int[grid.cols];
    for (Slot s : grid.slots) if (s.c1() == s.c0() + 1) width[s.c0()] = Math.max(width[s.c0()], s.box().width());
    int widest = 0;
    for (int c = 0; c < (grid.cols + 1) / 2; c++) if (width[c] > width[widest]) widest = c;
    return widest;
  }

  /**
   * Batas antara kolom nomor, uraian, dan satuan di kiri dengan kolom angka di kanan. Pada baris yang penuh angka, model
   * kecil cenderung melewatkan uraian dan satuannya atau mengulang-ulangnya, jadi keduanya dibaca sel demi sel dan hanya
   * angkanya yang dibaca per baris.
   */
  private int split(Grid grid, int label) {
    int from = label + 1;
    while (from <= label + 2 && from < grid.cols - 1 && brief(grid, from)) from++;
    return from;
  }

  /** Kolom yang isinya umumnya hanya beberapa huruf: "Lot", "m3", "1". */
  private boolean brief(Grid grid, int column) {
    double[] ink = grid.slots.stream().filter(s -> s.c0() == column && s.c1() == column + 1 && !s.empty() && !dash(s))
        .mapToDouble(GridReader::ink).sorted().toArray();
    return ink.length > 0 && ink[ink.length / 2] <= 2.4;
  }

  /** Membaca kolom angka, mulai dari kolom {@code from}. Hasilnya sel yang masih harus dibaca satu per satu. */
  private List<Integer> strips(Grid grid, int from, String[] out) throws BaException {
    double scale = scale(grid);
    List<Integer> loose = new ArrayList<>();
    List<List<Integer>> tile = new ArrayList<>();
    int cells = 0;
    double area = 0;
    int heading = heading(grid);
    for (int r = 0; r < grid.rows; r++) {
      List<Integer> filled = new ArrayList<>();
      for (int i = 0; i < grid.slots.size(); i++) {
        Slot s = grid.slots.get(i);
        if (s.r0() == r && s.c0() >= from && !s.empty() && !dash(s)) filled.add(i);
      }
      if (filled.isEmpty()) continue;
      if (r <= heading || irregular(grid, r)) {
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

  /**
   * Tanda strip, yang di lampiran berarti nol. Bentuknya cukup dikenali tanpa Qwen, dan memang harus begitu: di baris
   * yang penuh strip, model kecil melewatkan sebagian atau mengulang-ulangnya tanpa henti.
   */
  boolean dash(Slot s) {
    return s.lines().size() == 1 && Ink.flat(s.lines().get(0), dpi);
  }

  /** Bagian baris yang dikirim ke model: dari sel terisi pertama sampai terakhir. */
  private Box strip(Grid grid, List<Integer> row) {
    Box box = row.stream().map(i -> grid.slots.get(i).box()).reduce(Box::union).orElseThrow();
    int pad = Math.max(3, dpi / 60);
    return new Box(box.x0() - pad, box.y0() - 1, box.x1() + pad, box.y1() + 1);
  }

  /**
   * Baris judul kolom: yang pertama berisi lebih dari satu sel. Satu judul yang terlewat menggeser arti semua kolom di
   * kanannya tanpa ketahuan, jadi judul selalu dibaca sel demi sel.
   */
  private static int heading(Grid grid) {
    for (int r = 0; r < grid.rows; r++) if (grid.row(r).stream().filter(s -> !s.empty()).count() > 1) return r;
    return 0;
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
    List<Integer> left = new ArrayList<>();
    double pace = pace(grid, rows, answer);
    for (int i = 0; i < rows.size(); i++) {
      List<Integer> row = rows.get(i);
      List<Integer> open = new ArrayList<>();
      String[] placed = !answer.containsKey(i + 1) ? new String[row.size()]
          : place(fields(answer.get(i + 1), row.size()), row.stream().map(grid.slots::get).toList(), pace);
      for (int k = 0; k < placed.length; k++) if (placed[k] == null) open.add(row.get(k));
      if (open.size() * 2 > row.size()) {
        missed.add(row);
        continue;
      }
      for (int k = 0; k < placed.length; k++) if (placed[k] != null) out[row.get(k)] = placed[k];
      left.addAll(open);
      progress.accept(row.size() - open.size());
    }
    if (missed.size() > 1 && missed.size() < rows.size()) left.addAll(tile(grid, missed, out));
    else missed.forEach(left::addAll);
    return left;
  }

  /**
   * Menempatkan jawaban ke sel-selnya. Model kecil kadang melewatkan sel. Sisanya tetap dipakai, asalkan lebar
   * tulisannya hanya mungkin cocok dengan satu susunan.
   *
   * @return isi setiap sel; null untuk sel yang belum pasti
   */
  static String[] place(List<String> texts, List<Slot> cells, double pace) {
    int n = texts.size();
    int m = cells.size();
    String[] out = new String[m];
    if (n > m) return out;
    // Banyaknya susunan yang mungkin untuk i jawaban pertama di j sel pertama, dan untuk sisanya.
    double[][] before = new double[n + 1][m + 1];
    double[][] after = new double[n + 2][m + 2];
    boolean[][] fits = new boolean[n][m];
    for (int i = 0; i < n; i++) {
      for (int j = 0; j < m; j++) fits[i][j] = plausible(texts.get(i), cells.get(j), pace);
    }
    Arrays.fill(before[0], 1);
    for (int i = 1; i <= n; i++) {
      for (int j = 1; j <= m; j++) before[i][j] = before[i][j - 1] + (fits[i - 1][j - 1] ? before[i - 1][j - 1] : 0);
    }
    Arrays.fill(after[n], 1);
    for (int i = n - 1; i >= 0; i--) {
      for (int j = m - 1; j >= 0; j--) after[i][j] = after[i][j + 1] + (fits[i][j] ? after[i + 1][j + 1] : 0);
    }
    double all = before[n][m];
    for (int i = 0; all > 0 && i < n; i++) {
      for (int j = 0; j < m; j++) if (fits[i][j] && before[i][j] * after[i + 1][j + 1] == all) out[j] = texts.get(i);
    }
    return out;
  }

  /**
   * Perbandingan panjang teks dengan lebar tintanya untuk huruf di potongan ini, dari mediannya; 1 bila datanya kurang.
   */
  private static double pace(Grid grid, List<List<Integer>> rows, Map<Integer, String[]> answer) {
    List<Double> ratios = new ArrayList<>();
    for (int i = 0; i < rows.size(); i++) {
      List<String> texts = answer.containsKey(i + 1) ? fields(answer.get(i + 1), rows.get(i).size()) : List.of();
      for (int k = 0; texts.size() == rows.get(i).size() && k < texts.size(); k++) {
        ratio(texts.get(k), grid.slots.get(rows.get(i).get(k)), ratios);
      }
    }
    return pace(ratios);
  }

  private static void ratio(String text, Slot slot, List<Double> out) {
    double ink = ink(slot);
    if (text.length() >= 4 && ink > 0) out.add(units(text) / ink);
  }

  private static double pace(List<Double> ratios) {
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
    return units <= 1.9 * ink + 1.2 && units >= 0.75 * ink - 1.2;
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

  /** Gambar satu baris tanpa tanda stripnya, dalam ukuran yang nyaman dibaca model. */
  Gray picture(Grid grid, List<Integer> row) {
    Box box = strip(grid, row).clamp(page.w, page.h);
    Gray out = page.crop(box);
    int r = grid.slots.get(row.get(0)).r0();
    for (Slot s : grid.slots) {
      if (s.r0() != r || !dash(s)) continue;
      Box ink = s.lines().get(0).grow(2);
      out.cover(new Box(ink.x0() - box.x0(), ink.y0() - box.y0(), ink.x1() - box.x0(), ink.y1() - box.y0()));
    }
    return legible(out, grid);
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

  /** Isi yang dijawab untuk satu baris, tanpa sel kosong dan strip; strip sudah dihapus dari gambarnya. */
  static List<String> fields(String[] raw, int expected) {
    List<String> texts = new ArrayList<>();
    for (String f : raw) {
      String t = clean(f);
      if (!t.isEmpty() && !t.matches("[-–—]")) texts.add(t);
    }
    if (texts.size() == expected - 1 && !texts.isEmpty()) {
      java.util.regex.Matcher m = MERGED.matcher(texts.get(0));
      if (m.matches()) {
        texts.set(0, m.group(1));
        texts.add(1, m.group(2));
      }
    }
    return texts;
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

  /** Satu sel yang akan dibaca, beserta kerangka tabelnya. */
  public record Piece(Grid grid, Slot slot) {}

  /**
   * Membaca sel-sel lewat lembar bernomor.
   *
   * @param zoom pembesaran; pembacaan ulang memakai ukuran berbeda supaya kesalahan yang sama tidak terulang
   */
  public List<String> cells(List<Piece> pieces, double zoom) throws BaException {
    String[] out = new String[pieces.size()];
    Arrays.fill(out, "");
    List<Integer> open = new ArrayList<>();
    for (int i = 0; i < out.length; i++) open.add(i);
    // Yang tidak terjawab atau janggal ditanyakan lagi dalam lembar yang makin kecil, sampai sendirian. Jawaban yang sama
    // dua kali bukan bukti: lembar yang sama bentuknya bergeser dengan cara yang sama.
    for (int size = out.length; !open.isEmpty(); size = open.size() <= 3 ? 1 : Math.max(1, size / 3)) {
      List<Integer> missed = new ArrayList<>();
      for (int i = 0; i < open.size(); i += size) {
        List<Integer> part = open.subList(i, Math.min(open.size(), i + size));
        Map<Integer, String> answer = ask(part.stream().map(pieces::get)
            .map(x -> crop(x.grid, x.slot).scale(zoom)).toList());
        String[] texts = new String[part.size()];
        for (int k = 0; k < texts.length; k++) if (answer.containsKey(k + 1)) texts[k] = clean(answer.get(k + 1));
        boolean[] sound = sound(texts, part.stream().map(k -> pieces.get(k).slot).toList());
        for (int k = 0; k < texts.length; k++) {
          if (texts[k] != null && (sound[k] || size == 1)) out[part.get(k)] = texts[k];
          else missed.add(part.get(k));
        }
      }
      open = missed;
      if (size == 1) break;
    }
    return Arrays.asList(out);
  }

  /**
   * Jawaban mana di sebuah lembar yang bisa dipakai. Model kecil kadang memecah potongan dua baris menjadi dua nomor,
   * sehingga semua jawaban sesudahnya bergeser satu; sebagian yang bergeser itu kebetulan sama lebarnya.
   */
  static boolean[] sound(String[] texts, List<Slot> slots) {
    int n = texts.length;
    List<Double> ratios = new ArrayList<>();
    for (int k = 0; k < n; k++) if (texts[k] != null) ratio(texts[k], slots.get(k), ratios);
    double pace = pace(ratios);
    boolean[] out = new boolean[n];
    int first = n;
    int odd = 0;
    for (int k = 0; k < n; k++) {
      out[k] = texts[k] != null && plausible(texts[k], slots.get(k), pace);
      if (out[k]) continue;
      odd++;
      first = Math.min(first, k);
    }
    // Satu yang janggal bisa karena kotoran di kertas. Lebih dari itu, atau di ujung lembar, berarti urutannya bergeser.
    if (odd > 1 || n - first <= 4) Arrays.fill(out, first, n, false);
    return out;
  }

  private Map<Integer, String> ask(List<Gray> pieces) throws BaException {
    double tokens = 100 + pieces.stream().mapToDouble(p -> 8 + p.w * Math.max(1, p.h / (2.2 * TEXT_HEIGHT)) / 3.5)
        .sum();
    return Sheet.parse(vision.ask(Sheet.prompt(pieces.size()), Sheet.compose(pieces), (int) Math.min(6000, tokens),
        cancel), pieces.size());
  }
}

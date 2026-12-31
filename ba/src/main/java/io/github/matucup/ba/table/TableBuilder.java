package io.github.matucup.ba.table;

import io.github.matucup.ba.vision.Grid;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Menyusun tabel dari kerangka per halaman: mengenali header dan menyambung tabel yang berlanjut ke halaman berikutnya.
 */
public final class TableBuilder {
  /** Kata yang lazim ada di judul kolom lampiran progres. */
  private static final Pattern VOCABULARY =
      Pattern.compile("\\b(NO|NOMOR|ITEM|URAIAN|DESKRIPSI|DESCRIPTION|PEKERJAAN|SATUAN|SAT|UOM|UNIT"
      + "|VOLUME|VOL|QTY|QUANTITY|KUANTITAS|HARGA|NILAI|BOBOT|WEIGHT|PROGRES|PROGRESS|KEMAJUAN|PRESTASI|REALISASI|RENCANA|DEVIASI"
      + "|BULAN|MINGGU|PERIODE|MONTH|WEEK|KETERANGAN|KET|REMARKS?|KONTRAK|BAGIAN|PENYELESAIAN|SISA|PENGADAAN|TRANSPORTASI|ERECTION"
      + "|PROCUREMENT|TRANSPORT|SCOPE|TOWER|LOKASI|ATK|AMANDEMEN|RP)\\b");
  /** Baris nomor kolom, kadang beserta rumusnya: "1", "(2)", "6 = 4 x 5". */
  private static final Pattern COLUMN_NUMBER = Pattern.compile("\\(?\\s*\\d{1,2}\\s*\\)?(\\s*=.*)?|[a-z]|=.*");

  private TableBuilder() {}

  /** Bagian tabel di satu halaman yang header dan isinya sudah dipisahkan. */
  private record Part(RawTable raw, int head, String title, List<Column> columns, List<List<Table.Heading>> header,
      List<Row> rows) {}

  public static List<Table> build(List<RawTable> raws) {
    List<List<Part>> groups = new ArrayList<>();
    for (RawTable raw : raws) {
      Part part = part(raw);
      List<Part> open = groups.isEmpty() ? null : groups.get(groups.size() - 1);
      if (open != null && continues(open, part)) open.add(part);
      else groups.add(new ArrayList<>(List.of(part)));
    }
    List<Table> out = new ArrayList<>();
    for (List<Part> group : groups) {
      Part first = group.get(0);
      List<Row> rows = new ArrayList<>();
      for (Part p : group) {
        for (Row r : p.rows) rows.add(new Row(rows.size(), r.page, r.cells));
      }
      Table t = new Table(out.size() + 1, first.title, first.header, first.columns, rows);
      boolean numbers = first.columns.stream().filter(c -> t.numeric(c.index)).count() >= 1;
      if (numbers && rows.size() >= 1) out.add(t);
    }
    return out;
  }

  // ---------------------------------------------------------------- satu halaman

  private static Part part(RawTable raw) {
    Grid g = raw.grid();
    Cell[][] cover = new Cell[g.rows][g.cols];
    int[][] start = new int[g.rows][g.cols];
    for (int i = 0; i < g.slots.size(); i++) {
      Grid.Slot s = g.slots.get(i);
      for (int r = s.r0(); r < s.r1(); r++) {
        for (int c = s.c0(); c < s.c1(); c++) {
          cover[r][c] = raw.cells().get(i);
          start[r][c] = i;
        }
      }
    }
    int title = 0;
    StringBuilder caption = new StringBuilder();
    while (title < g.rows - 1 && banner(g, raw, title)) {
      caption.append(caption.isEmpty() ? "" : " ").append(text(raw, title));
      title++;
    }
    int head = header(g, raw, title);

    List<Column> columns = new ArrayList<>();
    for (int c = 0; c < g.cols; c++) {
      List<String> path = new ArrayList<>();
      for (int r = title; r < head; r++) {
        if (r > title && start[r][c] == start[r - 1][c]) continue;
        String t = cover[r][c] == null ? "" : cover[r][c].text().strip();
        if (!t.isEmpty() && !COLUMN_NUMBER.matcher(t).matches()) path.add(t);
      }
      columns.add(new Column(c, path));
    }
    List<List<Table.Heading>> header = new ArrayList<>();
    for (int r = title; r < head; r++) {
      List<Table.Heading> line = new ArrayList<>();
      for (int i = 0; i < g.slots.size(); i++) {
        Grid.Slot s = g.slots.get(i);
        if (s.r0() == r) line.add(new Table.Heading(raw.cells().get(i).text(), Math.min(s.r1(), head) - r,
            s.c1() - s.c0()));
      }
      header.add(line);
    }
    List<Row> rows = new ArrayList<>();
    for (int r = head; r < g.rows; r++) {
      Cell[] line = new Cell[g.cols];
      boolean filled = false;
      for (int i = 0; i < g.slots.size(); i++) {
        Grid.Slot s = g.slots.get(i);
        if (s.r0() != r) continue;
        line[s.c0()] = raw.cells().get(i);
        filled |= !raw.cells().get(i).blank();
      }
      if (filled) rows.add(new Row(rows.size(), raw.page(), Arrays.asList(line)));
    }
    return new Part(raw, head - title, caption.toString(), columns, header, rows);
  }

  private static String text(RawTable raw, int row) {
    StringBuilder s = new StringBuilder();
    for (int i = 0; i < raw.grid().slots.size(); i++) {
      if (raw.grid().slots.get(i).r0() == row) s.append(' ').append(raw.cells().get(i).text());
    }
    return s.toString().strip();
  }

  /** Baris judul di dalam bingkai tabel: satu sel lebar berisi tulisan. */
  private static boolean banner(Grid g, RawTable raw, int row) {
    int filled = 0;
    int span = 0;
    for (int i = 0; i < g.slots.size(); i++) {
      Grid.Slot s = g.slots.get(i);
      if (s.r0() > row || s.r1() <= row) continue;
      if (s.r1() > row + 1) return false;
      if (raw.cells().get(i).blank()) continue;
      filled++;
      span = s.c1() - s.c0();
    }
    return filled == 1 && span >= 0.6 * g.cols && g.cols > 2;
  }

  /** Baris pertama setelah header. */
  private static int header(Grid g, RawTable raw, int from) {
    if (!heading(g, raw, from, true) && !aboveNumbers(g, raw, from)) return from;
    int head = from + 1;
    boolean grown = true;
    while (grown && head < g.rows) {
      grown = false;
      int below = head;
      for (Grid.Slot s : g.slots) if (s.r0() < head && s.r0() >= from) below = Math.max(below, s.r1());
      if (below > head) {
        head = Math.min(below, g.rows);
        grown = true;
      } else if (heading(g, raw, head, false) || columnNumbers(g, raw, head)) {
        head++;
        grown = true;
      }
    }
    return Math.min(head, g.rows);
  }

  private static boolean heading(Grid g, RawTable raw, int row, boolean first) {
    int filled = 0;
    int known = 0;
    for (int i = 0; i < g.slots.size(); i++) {
      if (g.slots.get(i).r0() != row) continue;
      String t = raw.cells().get(i).text().toUpperCase(Locale.ROOT).strip();
      if (t.isEmpty()) continue;
      filled++;
      Num n = Numbers.parse(t, NumberStyle.COMMA);
      if (n != null) return false;
      if (VOCABULARY.matcher(t).find() || t.equals("%") || t.equals("(%)")) known++;
    }
    // Baris lanjutan harus lebih meyakinkan, karena judul bagian ("PEKERJAAN SIPIL") juga memuat kata-kata ini.
    return first ? known >= 2 && known * 2 >= filled : known >= 2 && known * 3 >= filled * 2;
  }

  /** Judul dengan istilah yang tidak dikenal tetap terlihat dari isinya: tulisan di atas kolom-kolom yang berisi angka. */
  private static boolean aboveNumbers(Grid g, RawTable raw, int row) {
    int[] numbers = new int[g.cols];
    int[] filled = new int[g.cols];
    boolean[] titled = new boolean[g.cols];
    for (int i = 0; i < g.slots.size(); i++) {
      Grid.Slot s = g.slots.get(i);
      String t = raw.cells().get(i).text().strip();
      if (t.isEmpty() || s.r0() < row) continue;
      boolean number = Numbers.parse(t, NumberStyle.COMMA) != null;
      if (s.r0() == row) {
        if (number) return false;
        Arrays.fill(titled, s.c0(), s.c1(), true);
      } else if (s.c1() == s.c0() + 1) {
        filled[s.c0()]++;
        if (number) numbers[s.c0()]++;
      }
    }
    int numeric = 0;
    int named = 0;
    for (int c = 0; c < g.cols; c++) {
      if (numbers[c] < 2 || numbers[c] * 5 < filled[c] * 3) continue;
      numeric++;
      if (titled[c]) named++;
    }
    return numeric >= 2 && named * 4 >= numeric * 3;
  }

  private static boolean columnNumbers(Grid g, RawTable raw, int row) {
    int filled = 0;
    for (int i = 0; i < g.slots.size(); i++) {
      if (g.slots.get(i).r0() != row) continue;
      String t = raw.cells().get(i).text().strip();
      if (t.isEmpty()) continue;
      if (!COLUMN_NUMBER.matcher(t).matches()) return false;
      filled++;
    }
    return filled >= 3 && filled * 3 >= g.cols * 2;
  }

  // ---------------------------------------------------------------- sambungan antarhalaman

  private static boolean continues(List<Part> open, Part next) {
    Part last = open.get(open.size() - 1);
    Part first = open.get(0);
    if (next.raw.page() != last.raw.page() + 1 || !sameLayout(last.raw.grid(), next.raw.grid())) return false;
    if (next.head == 0) return true;
    int same = 0;
    for (int c = 0; c < first.columns.size(); c++) {
      if (similar(first.columns.get(c).title(), next.columns.get(c).title())) same++;
    }
    if (same * 3 < first.columns.size() * 2) return false;
    // Lampiran sering dibuat rangkap: tabel yang sama dimulai lagi dari baris pertama, bukan sambungan.
    return !similar(opening(first), opening(next));
  }

  private static String opening(Part p) {
    StringBuilder s = new StringBuilder();
    for (int r = 0; r < Math.min(2, p.rows.size()); r++) {
      for (Cell c : p.rows.get(r).cells) if (c != null) s.append(c.text());
    }
    return s.toString();
  }

  private static boolean similar(String a, String b) {
    String x = letters(a);
    String y = letters(b);
    if (x.equals(y)) return true;
    int longest = Math.max(x.length(), y.length());
    return longest > 0 && distance(x, y) <= 0.2 * longest;
  }

  private static String letters(String s) {
    String t = s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    return t.length() > 300 ? t.substring(0, 300) : t;
  }

  /** Banyaknya huruf yang harus diubah supaya {@code a} menjadi {@code b}. */
  static int distance(String a, String b) {
    int[] previous = new int[b.length() + 1];
    for (int j = 0; j <= b.length(); j++) previous[j] = j;
    for (int i = 1; i <= a.length(); i++) {
      int[] current = new int[b.length() + 1];
      current[0] = i;
      for (int j = 1; j <= b.length(); j++) {
        int change = previous[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1);
        current[j] = Math.min(change, 1 + Math.min(previous[j], current[j - 1]));
      }
      previous = current;
    }
    return previous[b.length()];
  }

  private static boolean sameLayout(Grid a, Grid b) {
    if (a.cols != b.cols) return false;
    double[] x = edges(a);
    double[] y = edges(b);
    for (int c = 0; c < x.length; c++) {
      if (!Double.isNaN(x[c]) && !Double.isNaN(y[c]) && Math.abs(x[c] - y[c]) > 0.025) return false;
    }
    return true;
  }

  /** Letak tepi kiri tiap kolom, relatif terhadap lebar tabel. */
  private static double[] edges(Grid g) {
    double[] out = new double[g.cols];
    Arrays.fill(out, Double.NaN);
    for (Grid.Slot s : g.slots) out[s.c0()] = (s.box().x0() - g.box.x0()) / (double) g.box.width();
    return out;
  }
}

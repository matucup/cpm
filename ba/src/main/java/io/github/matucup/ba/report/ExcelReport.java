package io.github.matucup.ba.report;

import io.github.matucup.ba.agent.Claims;
import io.github.matucup.ba.check.Audit;
import io.github.matucup.ba.check.Finding;
import io.github.matucup.ba.report.Report.CellView;
import io.github.matucup.ba.report.Report.RowView;
import io.github.matucup.ba.report.Report.TableView;
import io.github.matucup.ba.table.Cell;
import io.github.matucup.ba.table.Num;
import io.github.matucup.ba.table.NumberStyle;
import io.github.matucup.ba.table.Numbers;
import io.github.matucup.ba.table.Row;
import io.github.matucup.ba.table.Table;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;

/** Buku kerja Excel: ringkasan, daftar temuan, dan setiap tabel dalam bentuk angka yang bisa diolah lagi. */
public final class ExcelReport {
  /** Batas panjang teks satu sel Excel. */
  private static final int MAX_CELL = 32_767;
  private static final String RED = "FAD4D4";
  private static final String AMBER = "FFEFC2";
  private static final String GREY = "E7E7E7";

  private ExcelReport() {}

  private record Column<T>(String title, int width, Function<T, Object> value) {}

  private record Line(TableView table, Finding finding) {}

  public static byte[] render(Report r) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (Workbook book = new Workbook(out, "Cek BA", null)) {
      summary(book.newWorksheet("Ringkasan"), r);
      findings(book.newWorksheet("Temuan"), r);
      for (TableView t : r.tables()) table(book.newWorksheet(sheetName(t)), t);
      rules(book.newWorksheet("Rumus yang diperiksa"), r);
    }
    return out.toByteArray();
  }

  static String sheetName(TableView t) {
    String pages = t.pages().size() == 1 ? "hal " + t.pages().get(0)
        : "hal " + t.pages().get(0) + "-" + t.pages().get(t.pages().size() - 1);
    return "Tabel " + t.id() + " (" + pages + ")";
  }

  private static void summary(Worksheet ws, Report r) {
    ws.width(0, 26);
    ws.width(1, 18);
    ws.width(2, 18);
    ws.width(3, 18);
    ws.width(4, 90);
    int row = 0;
    ws.value(row, 0, "Pemeriksaan lampiran BA: " + cell(r.file()));
    ws.style(row, 0).bold().fontSize(14).set();
    row += 2;
    String[][] facts = {{"Diperiksa", r.generatedAt().replace('T', ' ')},
        {"Pembaca pindaian", r.model().isEmpty() ? "tidak dipakai" : r.model()}};
    for (String[] f : facts) {
      ws.value(row, 0, f[0]);
      ws.style(row, 0).bold().set();
      ws.value(row++, 1, cell(f[1]));
    }
    for (Claims.Result c : r.claims()) {
      ws.value(row, 0, c.match() ? "Surat cocok" : "Surat tidak cocok");
      ws.style(row, 0).bold().set();
      ws.value(row++, 1, cell(c.note()));
    }
    for (String note : r.notes()) {
      ws.value(row, 0, "Catatan");
      ws.style(row, 0).bold().set();
      ws.value(row++, 1, cell(note));
    }
    row++;
    header(ws, row, List.of("Tabel", "Diperiksa", "Cocok", "Temuan", "Catatan"));
    for (TableView t : r.tables()) {
      row++;
      ws.value(row, 0, sheetName(t));
      ws.value(row, 1, t.checked());
      ws.value(row, 2, t.matched());
      ws.value(row, 3, t.findings().size());
      ws.value(row, 4, cell(t.checked() == 0 ? "Tidak ada hitungan yang bisa diperiksa di tabel ini."
          : String.join(" ", t.notes())));
      if (t.checked() > 0) ws.style(row, 3).fillColor(t.findings().isEmpty() ? "D8F3DC" : RED).set();
    }
  }

  private static void findings(Worksheet ws, Report r) {
    List<Line> lines = new ArrayList<>();
    for (TableView t : r.tables()) for (Finding f : t.findings()) lines.add(new Line(t, f));
    list(ws, lines, List.of(
        new Column<>("Tabel", 18, x -> sheetName(x.table())),
        new Column<>("Baris", 44, x -> x.finding().row() < 0 ? "" : x.table().rows().get(x.finding().row()).name()),
        new Column<>("Kolom", 44, x -> x.table().columns().get(x.finding().column()).title()),
        new Column<>("Jenis", 16, x -> kind(x.finding())),
        new Column<>("Tertulis", 22, x -> number(x.table(), x.finding().written())),
        new Column<>("Seharusnya", 22, x -> number(x.table(), x.finding().expected())),
        new Column<>("Selisih", 18, x -> number(x.table(), x.finding().difference().replaceFirst("^\\+", ""))),
        new Column<>("Perhitungan", 60, x -> x.finding().arithmetic()),
        new Column<>("Rumus", 60, x -> x.finding().formula()),
        new Column<>("Dugaan penyebab", 80, x -> x.finding().reason()),
        new Column<>("Pengaruh", 44, x -> x.finding().impact()),
        new Column<>("Keyakinan baca", 34, x -> trust(x.finding()))));
  }

  static String kind(Finding f) {
    return switch (f.kind()) {
      case WRONG -> f.consequence() ? "Ikut terbawa" : "Tidak cocok";
      case ROUNDING -> "Pembulatan";
      case LIMIT -> "Melewati batas";
      case BROKEN -> "Galat Excel";
    };
  }

  static String trust(Finding f) {
    return switch (f.trust()) {
      case CERTAIN -> "Pasti (teks PDF)";
      case REREAD -> "Dibaca Qwen dua kali, sama";
      case UNSURE -> "Cek dengan mata";
    };
  }

  private static void rules(Worksheet ws, Report r) {
    record Item(TableView table, Audit.RuleResult rule) {}
    List<Item> items = new ArrayList<>();
    for (TableView t : r.tables()) for (Audit.RuleResult x : t.rules()) items.add(new Item(t, x));
    list(ws, items, List.of(
        new Column<>("Tabel", 18, x -> sheetName(x.table())),
        new Column<>("Kolom", 70, x -> x.rule().column()),
        new Column<>("Rumus", 80, x -> x.rule().formula()),
        new Column<>("Diperiksa", 12, x -> x.rule().checked()),
        new Column<>("Cocok", 12, x -> x.rule().matched())));
  }

  /** Tabel seperti di dokumen, dengan sel bermasalah diberi warna dan keterangan. */
  private static void table(Worksheet ws, TableView t) {
    int row = 0;
    for (List<Table.Heading> line : t.header()) row = headings(ws, t, row, line);
    int head = t.header().size();
    if (head > 0) ws.range(0, 0, head - 1, t.columns().size() - 1).style()
        .bold().fillColor(GREY).wrapText(true).verticalAlignment("center")
        .horizontalAlignment("center").set();
    ws.freezePane(0, Math.max(1, head));
    for (int c = 0; c < t.columns().size(); c++) ws.width(c, width(t, c));
    Map<String, Finding> marks = new HashMap<>();
    for (Finding f : t.findings()) marks.putIfAbsent(f.row() + ":" + f.column(), f);
    NumberStyle style = style(t);
    for (int i = 0; i < t.rows().size(); i++) {
      RowView r = t.rows().get(i);
      for (int c = 0; c < r.cells().size(); c++) {
        CellView v = r.cells().get(c);
        if (v == null || v.text().isBlank()) continue;
        Finding f = marks.get(i + ":" + c);
        put(ws, head + i, c, t.columns().get(c).numeric() ? number(t, v.text()) : v.text());
        Num n = t.columns().get(c).numeric() ? Numbers.parse(v.text(), style) : null;
        var s = ws.style(head + i, c);
        if (n != null) s.format("#,##0" + (n.decimals() > 0 ? "." + "0".repeat(n.decimals()) : ""));
        if (r.kind() == Row.Kind.TOTAL || r.level() == 0 && c < 3) s.bold();
        if (f != null) s.fillColor(f.kind() == Finding.Kind.ROUNDING ? AMBER : RED);
        s.set();
        if (f != null) ws.comment(head + i, c, comment(f));
        else if (v.source() == Cell.Source.QWEN && v.other() != null) ws.comment(head + i, c,
            "Bacaan lain: " + cell(v.other()));
      }
    }
  }

  private static int headings(Worksheet ws, TableView t, int row, List<Table.Heading> line) {
    int c = 0;
    boolean[] taken = new boolean[t.columns().size() + 1];
    // Kolom yang masih tertutup judul dari baris di atasnya.
    for (int r = 0; r < row; r++) {
      int x = 0;
      for (Table.Heading h : t.header().get(r)) {
        while (x < taken.length - 1 && covered(t, r, x)) x++;
        for (int k = 0; k < h.colSpan(); k++, x++) if (r + h.rowSpan() > row && x < taken.length) taken[x] = true;
      }
    }
    for (Table.Heading h : line) {
      while (c < taken.length - 1 && taken[c]) c++;
      if (c >= t.columns().size()) break;
      ws.value(row, c, cell(h.text()));
      if (h.rowSpan() > 1 || h.colSpan() > 1) {
        ws.range(row, c, row + h.rowSpan() - 1, Math.min(t.columns().size(), c + h.colSpan()) - 1).merge();
      }
      c += h.colSpan();
    }
    return row + 1;
  }

  private static boolean covered(TableView t, int row, int column) {
    for (int r = 0; r < row; r++) {
      int x = 0;
      for (Table.Heading h : t.header().get(r)) {
        while (x < t.columns().size() && covered(t, r, x)) x++;
        if (column >= x && column < x + h.colSpan() && r + h.rowSpan() > row) return true;
        x += h.colSpan();
      }
    }
    return false;
  }

  private static String comment(Finding f) {
    StringBuilder s = new StringBuilder();
    if (!f.expected().isEmpty()) s.append(f.kind() == Finding.Kind.LIMIT ? "Batasnya " : "Seharusnya ")
        .append(f.expected()).append('\n');
    if (!f.arithmetic().isEmpty()) s.append(f.arithmetic()).append('\n');
    s.append(f.reason());
    return cell(s.toString().strip());
  }

  private static double width(TableView t, int c) {
    double longest = 8;
    for (RowView r : t.rows()) {
      CellView v = r.cells().get(c);
      if (v != null && v.span() == 1) longest = Math.max(longest, v.text().length());
    }
    return Math.min(60, longest + 3);
  }

  private static NumberStyle style(TableView t) {
    return t.decimal().equals(",") ? NumberStyle.COMMA : NumberStyle.DOT;
  }

  /** Angka sungguhan bila bisa, supaya bisa dijumlahkan di Excel. */
  private static Object number(TableView t, String text) {
    Num n = Numbers.parse(text, style(t));
    return n == null ? text : n.value();
  }

  private static <T> void list(Worksheet ws, List<T> rows, List<Column<T>> columns) {
    header(ws, 0, columns.stream().map(Column::title).toList());
    for (int c = 0; c < columns.size(); c++) ws.width(c, columns.get(c).width());
    ws.freezePane(0, 1);
    for (int i = 0; i < rows.size(); i++) {
      for (int c = 0; c < columns.size(); c++) put(ws, i + 1, c, columns.get(c).value().apply(rows.get(i)));
    }
    if (!rows.isEmpty()) ws.setAutoFilter(0, 0, rows.size(), columns.size() - 1);
  }

  private static void header(Worksheet ws, int row, List<String> titles) {
    for (int c = 0; c < titles.size(); c++) ws.value(row, c, titles.get(c));
    ws.range(row, 0, row, titles.size() - 1).style().bold().fillColor(GREY).set();
  }

  private static void put(Worksheet ws, int row, int col, Object v) {
    if (v == null) return;
    if (v instanceof Number n) {
      ws.value(row, col, n);
    } else {
      ws.value(row, col, cell(v.toString()));
      ws.style(row, col).verticalAlignment("top").set();
    }
  }

  /** Karakter kontrol tidak sah di XML, dan sel Excel punya batas panjang. */
  private static String cell(String v) {
    if (v == null) return "";
    String clean = v.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", " ");
    return clean.length() > MAX_CELL ? clean.substring(0, MAX_CELL) : clean;
  }
}

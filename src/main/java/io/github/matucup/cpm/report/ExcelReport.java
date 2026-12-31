package io.github.matucup.cpm.report;

import io.github.matucup.cpm.dcma.Check;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;

/** Buku kerja Excel berisi semua temuan, untuk dikerjakan satu per satu oleh penyusun jadwal. */
public final class ExcelReport {
  /** Batas panjang teks satu sel Excel. */
  private static final int MAX_CELL = 32_767;

  private ExcelReport() {}

  private record Column<T>(String title, int width, Function<T, Object> value) {}

  public static byte[] render(Report r) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (Workbook book = new Workbook(out, "CPM", null)) {
      summary(book.newWorksheet("Ringkasan"), r);
      table(book.newWorksheet("Rencana perbaikan"), r.actions(), List.of(
          new Column<>("Prioritas", 10, Report.Action::priority),
          new Column<>("Langkah", 44, Report.Action::title),
          new Column<>("Alasan", 80, Report.Action::why),
          new Column<>("Cara", 80, Report.Action::how),
          new Column<>("Sumber", 22, Report.Action::ref)));
      table(book.newWorksheet("Critical path"), r.path().rows(), pathColumns("Maks. percepatan (hari)"));
      if (!r.path().bridge().isEmpty()) {
        table(book.newWorksheet("Hulu titik putus"), r.path().bridge(), pathColumns(null));
      }
      table(book.newWorksheet("Hampir kritis"), r.path().near(), pathColumns(null));
      comparison(book, r);
      findings(book.newWorksheet("Temuan DCMA"), r);
      extras(book.newWorksheet("Pemeriksaan tambahan"), r);
    }
    return out.toByteArray();
  }

  private static void summary(Worksheet ws, Report r) {
    ws.width(0, 30);
    ws.width(1, 34);
    ws.width(2, 16);
    ws.width(3, 16);
    ws.width(4, 110);
    int row = 0;
    ws.value(row, 0, "Evaluasi DCMA 14: " + cell(r.project().title()));
    ws.style(row, 0).bold().fontSize(14).set();
    row += 2;
    String[][] facts = {
        {"File", r.project().file()}, {"Sumber", r.project().source()},
        {"Hasil", MarkdownReport.passed(r) + " dari " + MarkdownReport.assessed(r) + " metrik lulus"},
        {"Critical path", r.path().headline()}};
    for (String[] f : facts) {
      ws.value(row, 0, f[0]);
      ws.style(row, 0).bold().set();
      ws.value(row++, 1, cell(f[1]));
    }
    String[][] dates = {{"Status date", r.project().statusDate()}, {"Mulai", r.project().start()},
        {"Selesai di file", MarkdownReport.finish(r)}, {"Selesai menurut logika", r.path().logicFinish()},
        {"Baseline", r.path().baseline()}};
    for (String[] d : dates) {
      ws.value(row, 0, d[0]);
      ws.style(row, 0).bold().set();
      put(ws, row++, 1, d[1] == null ? "-" : LocalDate.parse(d[1]));
    }
    for (String note : r.notes()) {
      ws.value(row, 0, "Catatan");
      ws.style(row, 0).bold().set();
      ws.value(row++, 1, cell(note));
    }
    row++;
    header(ws, row, List.of("Metrik", "Hasil", "Batas", "Status", "Penjelasan"));
    for (Check c : r.checks()) {
      row++;
      ws.value(row, 0, c.number() + ". " + c.name());
      ws.value(row, 1, c.value());
      ws.value(row, 2, c.threshold());
      ws.value(row, 3, switch (c.status()) {
        case PASS -> "Lulus";
        case FAIL -> "Gagal";
        case NA -> "Tidak dinilai";
      });
      if (c.status() != Check.Status.NA) {
        ws.style(row, 3).fillColor(c.status() == Check.Status.PASS ? "D8F3DC" : "FAD4D4").set();
      }
      ws.value(row, 4, cell(c.result()));
      ws.range(row, 0, row, 4).style().verticalAlignment("top").set();
      ws.style(row, 4).wrapText(true).verticalAlignment("top").set();
    }
  }

  private static List<Column<Report.Row>> pathColumns(String gainTitle) {
    List<Column<Report.Row>> columns = new java.util.ArrayList<>(List.of(
        new Column<>("ID", 8, Report.Row::id),
        new Column<>("Unique ID", 10, Report.Row::uid),
        new Column<>("Task", 52, Report.Row::task),
        new Column<>("WBS", 34, Report.Row::group),
        new Column<>("Mulai", 13, x -> LocalDate.parse(x.start())),
        new Column<>("Selesai", 13, x -> LocalDate.parse(x.finish())),
        new Column<>("Mulai di file", 13, x -> LocalDate.parse(x.fileStart() == null ? x.start() : x.fileStart())),
        new Column<>("Selesai di file", 13, x -> LocalDate.parse(x.fileFinish() == null ? x.finish() : x.fileFinish())),
        new Column<>("Tanggal dipaksa di file", 34, Report.Row::forced),
        new Column<>("Durasi (hari)", 13, Report.Row::days),
        new Column<>("Progres (%)", 12, Report.Row::percent),
        new Column<>("Digerakkan oleh", 60, Report.Row::drivenBy),
        new Column<>("Ruang (hari)", 13, x -> x.room() < 0 ? "tidak tersambung" : x.room()),
        new Column<>("Kritis di MS Project", 20, x -> x.flagged() ? "Ya" : "Tidak")));
    if (gainTitle != null) columns.add(new Column<>(gainTitle, 24, Report.Row::gain));
    return columns;
  }

  private static void comparison(Workbook book, Report r) {
    record Line(String kind, Report.Mismatch m) {}
    List<Line> lines = new java.util.ArrayList<>();
    r.path().hidden().forEach(m -> lines.add(new Line("Penentu, tidak ditandai", m)));
    r.path().falseCritical().forEach(m -> lines.add(new Line("Ditandai, bukan penentu", m)));
    table(book.newWorksheet("Beda dengan MS Project"), lines, List.of(
        new Column<>("Jenis", 26, Line::kind),
        new Column<>("ID", 8, x -> x.m().id()),
        new Column<>("Unique ID", 10, x -> x.m().uid()),
        new Column<>("Task", 52, x -> x.m().task()),
        new Column<>("WBS", 34, x -> x.m().group()),
        new Column<>("Alasan", 110, x -> x.m().reason())));
  }

  private static void findings(Worksheet ws, Report r) {
    record Line(Check c, Check.Finding f) {}
    List<Line> lines = r.checks().stream()
        .flatMap(c -> c.findings().stream().map(f -> new Line(c, f))).toList();
    table(ws, lines, List.of(
        new Column<>("Metrik", 30, x -> x.c().number() + ". " + x.c().name()),
        new Column<>("ID", 8, x -> x.f().id()),
        new Column<>("Unique ID", 10, x -> x.f().uid()),
        new Column<>("Task", 52, x -> x.f().task()),
        new Column<>("WBS", 34, x -> x.f().group()),
        new Column<>("Masalah", 60, x -> x.f().issue()),
        new Column<>("Saran", 100, x -> x.f().fix()),
        new Column<>("Di critical path", 16, x -> x.f().critical() ? "Ya" : "Tidak"),
        new Column<>("Dihitung metrik", 16, x -> x.f().counted() ? "Ya" : "Tidak")));
  }

  private static void extras(Worksheet ws, Report r) {
    record Line(Report.Extra e, Report.Item i) {}
    List<Line> lines = r.extras().stream()
        .flatMap(e -> e.items().stream().map(i -> new Line(e, i))).toList();
    table(ws, lines, List.of(
        new Column<>("Pemeriksaan", 36, x -> x.e().title()),
        new Column<>("ID", 8, x -> x.i().id()),
        new Column<>("Unique ID", 10, x -> x.i().uid()),
        new Column<>("Task", 52, x -> x.i().task()),
        new Column<>("Keterangan", 70, x -> x.i().detail()),
        new Column<>("Saran", 90, x -> x.e().fix())));
  }

  private static <T> void table(Worksheet ws, List<T> rows, List<Column<T>> columns) {
    header(ws, 0, columns.stream().map(Column::title).toList());
    for (int c = 0; c < columns.size(); c++) ws.width(c, columns.get(c).width());
    ws.freezePane(0, 1);
    for (int i = 0; i < rows.size(); i++) {
      for (int c = 0; c < columns.size(); c++) {
        put(ws, i + 1, c, columns.get(c).value().apply(rows.get(i)));
      }
    }
    if (!rows.isEmpty()) ws.setAutoFilter(0, 0, rows.size(), columns.size() - 1);
  }

  private static void header(Worksheet ws, int row, List<String> titles) {
    for (int c = 0; c < titles.size(); c++) ws.value(row, c, titles.get(c));
    ws.range(row, 0, row, titles.size() - 1).style().bold().fillColor("E7E7E7").set();
  }

  private static void put(Worksheet ws, int row, int col, Object v) {
    if (v == null) return;
    if (v instanceof LocalDate d) {
      ws.value(row, col, d);
      ws.style(row, col).format("dd mmm yyyy").horizontalAlignment("left").set();
    } else if (v instanceof Number n) {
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

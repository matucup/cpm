package io.github.matucup.ba.report;

import io.github.matucup.ba.agent.Claims;
import io.github.matucup.ba.agent.Document;
import io.github.matucup.ba.agent.Page;
import io.github.matucup.ba.check.Audit;
import io.github.matucup.ba.check.Finding;
import io.github.matucup.ba.table.Box;
import io.github.matucup.ba.table.Cell;
import io.github.matucup.ba.table.Column;
import io.github.matucup.ba.table.NumberStyle;
import io.github.matucup.ba.table.Role;
import io.github.matucup.ba.table.Row;
import io.github.matucup.ba.table.Table;
import io.github.matucup.ba.vision.Gray;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Hasil pemeriksaan satu dokumen, siap ditampilkan atau disimpan.
 *
 * @param evidence potongan gambar di sekitar sel yang bermasalah (kunci "tabel:baris:kolom"), hanya untuk laporan
 *     mandiri
 */
public record Report(String version, String generatedAt, String file, String model, List<PageView> pages,
    List<TableView> tables,
    List<Claims.Result> claims, List<String> notes, Map<String, String> evidence) {

  public record PageView(int number, boolean scanned, int width, int height, int tables, int cells, Page.State state,
      String note) {}

  /**
   * @param blind banyaknya angka hasil baca Qwen yang tidak ikut rumus mana pun, sehingga salah bacanya tidak akan
   * ketahuan
   */
  public record TableView(int id, String title, List<Integer> pages, boolean scanned, String decimal,
      List<List<Table.Heading>> header,
      List<ColumnView> columns, List<RowView> rows, int checked, int matched, int blind, List<Finding> findings,
      List<Audit.RuleResult> rules,
      List<String> notes) {}

  public record ColumnView(String title, boolean numeric, Role role, String roleText, String roleBrief,
      boolean pinned) {}

  public record RowView(int page, Row.Kind kind, int level, String name, List<CellView> cells) {}

  /**
   * @param number true bila isinya terbaca sebagai angka
   * @param other hasil baca lain yang berbeda, atau null
   * @param blind angka hasil baca Qwen yang tidak ikut rumus mana pun
   */
  public record CellView(String text, int span, Cell.Source source, boolean number, String other, int readings,
      boolean blind, int[] box) {}

  private static final int MAX_EVIDENCE = 60;

  public static Report of(Document doc) {
    return of(doc, false);
  }

  /** @param standalone true bila laporannya akan dibuka tanpa aplikasi, sehingga gambarnya harus ikut disimpan */
  public static Report of(Document doc, boolean standalone) {
    synchronized (doc) {
      List<PageView> pages = doc.pages.stream()
          .map(p -> new PageView(p.number, p.scanned, p.width, p.height, p.tables, p.cells, p.state, p.note)).toList();
      List<TableView> tables = new ArrayList<>();
      for (int i = 0; i < doc.tables().size(); i++) tables.add(view(doc.tables().get(i), doc.audits().get(i)));
      return new Report(Version.VALUE, LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString(), doc.name,
          pages.stream().anyMatch(PageView::scanned) ? doc.model : "", pages, tables,
          Claims.compare(doc), List.copyOf(doc.notes), standalone ? evidence(doc) : Map.of());
    }
  }

  private static TableView view(Table t, Audit a) {
    List<ColumnView> columns = t.columns.stream().map(c -> column(t, c)).toList();
    List<RowView> rows = new ArrayList<>();
    int blind = 0;
    for (Row r : t.rows) {
      List<CellView> cells = new ArrayList<>();
      for (int c = 0; c < r.cells.size(); c++) {
        Cell x = r.cell(c);
        boolean unseen = x != null && x.source() == Cell.Source.QWEN && x.number() != null && columns.get(c).numeric()
            && columns.get(c).role().measure() != Role.Measure.NUMBER && !a.tested().contains(x);
        if (unseen) blind++;
        cells.add(cell(x, unseen));
      }
      rows.add(new RowView(r.page, r.kind, r.level, r.name(), cells));
    }
    List<Integer> pages = t.rows.stream().map(r -> r.page).distinct().toList();
    return new TableView(t.id, t.title, pages, t.scanned(), t.style == NumberStyle.COMMA ? "," : ".", t.header, columns,
        rows, a.checked(), a.matched(),
        blind, a.findings(), a.rules(), a.notes());
  }

  private static ColumnView column(Table t, Column c) {
    return new ColumnView(c.title(), t.numeric(c.index), c.role, c.role.text(), c.role.brief(), c.pinned);
  }

  private static CellView cell(Cell c, boolean blind) {
    if (c == null) return null;
    Box b = c.box;
    return new CellView(c.text(), c.span, c.source(), c.number() != null, c.other(), c.readings(), blind,
        new int[] {b.x0(), b.y0(), b.x1(), b.y1()});
  }

  /** Potongan gambar di sekitar setiap sel yang punya temuan. */
  private static Map<String, String> evidence(Document doc) {
    Map<Integer, Page> pages = doc.pages.stream().collect(Collectors.toMap(p -> p.number, p -> p, (a, b) -> a));
    Map<String, String> out = new LinkedHashMap<>();
    int number = 0;
    Gray image = null;
    for (int i = 0; i < doc.tables().size(); i++) {
      Table t = doc.tables().get(i);
      for (Finding f : doc.audits().get(i).findings()) {
        String key = t.id + ":" + f.row() + ":" + f.column();
        if (f.row() < 0 || out.containsKey(key) || out.size() >= MAX_EVIDENCE) continue;
        Row r = t.rows.get(f.row());
        Page p = pages.get(r.page);
        Box box = around(r, f);
        if (box == null || p == null) continue;
        if (image == null || number != r.page) {
          image = p.image();
          number = r.page;
        }
        out.put(key, "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(image.crop(box.grow(5)).jpeg(0.7)));
      }
    }
    return out;
  }

  /** Bagian baris yang ikut dihitung, ditambah satu sel di kiri dan kanannya. */
  private static Box around(Row r, Finding f) {
    int from = f.column();
    int to = f.column();
    for (Finding.Ref c : f.cells()) {
      if (c.row() != f.row()) continue;
      from = Math.min(from, c.column());
      to = Math.max(to, c.column());
    }
    Box box = null;
    for (int c = Math.max(0, from - 1); c <= to + 1; c++) {
      if (r.cell(c) != null) box = box == null ? r.cell(c).box : box.union(r.cell(c).box);
    }
    return box;
  }
}

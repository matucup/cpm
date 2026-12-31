package io.github.matucup.ba.check;

import io.github.matucup.ba.table.Box;
import io.github.matucup.ba.table.Cell;
import io.github.matucup.ba.table.Column;
import io.github.matucup.ba.table.Headings;
import io.github.matucup.ba.table.Row;
import io.github.matucup.ba.table.Table;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Menyusun tabel kecil dari teks untuk uji pemeriksaan. */
public final class Tables {
  private Tables() {}

  /**
   * @param header judul kolom dipisah titik koma; jenjang judul dipisah " / "
   * @param lines baris data dengan sel dipisah titik koma
   */
  public static Table of(String header, String... lines) {
    List<Column> columns = new ArrayList<>();
    for (String h : header.split(";")) columns.add(new Column(columns.size(),
        Arrays.stream(h.split(" / ")).map(String::strip).toList()));
    List<Row> rows = new ArrayList<>();
    for (String line : lines) {
      String[] parts = line.split(";", -1);
      Cell[] cells = new Cell[columns.size()];
      for (int c = 0; c < cells.length; c++) {
        cells[c] = new Cell(1, new Box(100 * c, 20 * rows.size(), 100 * c + 100, 20 * rows.size() + 20), 1,
            c < parts.length ? parts[c].strip() : "", Cell.Source.TEXT);
      }
      rows.add(new Row(rows.size(), 1, Arrays.asList(cells)));
    }
    return new Table(1, "", List.of(), columns, rows);
  }

  static Audit audit(String header, String... lines) {
    return audit(of(header, lines));
  }

  static Audit audit(Table t) {
    Headings.assign(t);
    return Auditor.run(t);
  }
}

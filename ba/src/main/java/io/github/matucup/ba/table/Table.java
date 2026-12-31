package io.github.matucup.ba.table;

import java.util.ArrayList;
import java.util.List;

/** Satu tabel lampiran yang sudah tersusun, bisa bersambung ke beberapa halaman. */
public final class Table {
  /** Sel header untuk ditampilkan apa adanya, lengkap dengan gabungannya. */
  public record Heading(String text, int rowSpan, int colSpan) {}

  public final int id;
  public final String title;
  public final List<List<Heading>> header;
  public final List<Column> columns;
  public final List<Row> rows;
  public NumberStyle style;

  public Table(int id, String title, List<List<Heading>> header, List<Column> columns, List<Row> rows) {
    this.id = id;
    this.title = title;
    this.header = header;
    this.columns = columns;
    this.rows = rows;
    interpret();
  }

  /** Menerjemahkan ulang semua teks menjadi angka; dipanggil setiap kali ada sel yang berubah. */
  public void interpret() {
    List<String> texts = new ArrayList<>();
    for (Row r : rows) {
      for (Cell c : r.cells) if (c != null) texts.add(c.text());
    }
    style = Numbers.detect(texts);
    for (Row r : rows) {
      for (Cell c : r.cells) {
        if (c == null) continue;
        c.mend(style);
        c.interpret(style);
      }
    }
  }

  /** Kolom yang isinya angka: sebagian besar sel terisinya bisa dibaca sebagai angka. */
  public boolean numeric(int c) {
    int filled = 0;
    int numbers = 0;
    for (Row r : rows) {
      Cell cell = r.cell(c);
      if (cell == null || cell.blank() || cell.span > 1) continue;
      filled++;
      if (cell.number() != null || Numbers.isExcelError(cell.text())) numbers++;
    }
    return numbers > 0 && numbers >= 0.6 * filled;
  }

  public boolean scanned() {
    return rows.stream().flatMap(r -> r.cells.stream()).anyMatch(c -> c != null && c.source() == Cell.Source.QWEN);
  }
}

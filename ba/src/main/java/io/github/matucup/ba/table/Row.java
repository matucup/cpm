package io.github.matucup.ba.table;

import java.util.ArrayList;
import java.util.List;

/** Satu baris data. */
public final class Row {
  public enum Kind {
    /** Baris pekerjaan biasa, termasuk induk yang membawahi baris lain. */
    ITEM,
    /** Jumlah, subtotal, atau total. */
    TOTAL,
    /** Baris yang bukan pekerjaan: PPN, pembulatan, terbilang, tanda tangan, dan sejenisnya. */
    OTHER
  }

  public final int index;
  public final int page;
  public final List<Cell> cells;
  public Kind kind = Kind.ITEM;
  /** Nomor item seperti tertulis: "A.1", "II", "3". Kosong bila tidak bernomor. */
  public String number = "";
  public String label = "";
  /** Kedalaman jenjang, mulai dari 0. */
  public int level;
  public Row parent;
  public final List<Row> children = new ArrayList<>();

  public Row(int index, int page, List<Cell> cells) {
    this.index = index;
    this.page = page;
    this.cells = cells;
  }

  /** Sel di kolom {@code c}; null bila tertutup sel gabungan di sebelah kirinya. */
  public Cell cell(int c) {
    return c < cells.size() ? cells.get(c) : null;
  }

  public Num number(int c) {
    Cell cell = cell(c);
    return cell == null ? null : cell.number();
  }

  /** Sebutan baris untuk pesan kepada pengguna. */
  public String name() {
    String s = (number + " " + label).strip();
    return s.isEmpty() ? "baris " + (index + 1) : s;
  }
}

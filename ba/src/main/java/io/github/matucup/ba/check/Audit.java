package io.github.matucup.ba.check;

import io.github.matucup.ba.table.Cell;
import io.github.matucup.ba.table.Role;
import io.github.matucup.ba.table.Table;
import java.util.List;
import java.util.Set;

/**
 * Hasil pemeriksaan satu tabel.
 *
 * @param checked banyaknya hubungan hitung yang diperiksa
 * @param matched yang cocok
 * @param suspects sel yang terlibat dalam hubungan yang tidak cocok, yang paling dicurigai lebih dulu; kandidat untuk
 *     dibaca ulang
 * @param tested semua sel yang ikut dalam sedikitnya satu hubungan
 */
public record Audit(List<Finding> findings, List<RuleResult> rules, int checked, int matched, List<String> notes,
    List<Cell> suspects,
    Set<Cell> tested) {

  /** Angka hasil baca Qwen yang tidak ikut rumus mana pun, sehingga salah bacanya tidak akan ketahuan dari hitungan. */
  public boolean blind(Table t, int column, Cell c) {
    return c != null && c.source() == Cell.Source.QWEN && c.number() != null && t.numeric(column)
        && t.columns.get(column).role.measure() != Role.Measure.NUMBER && !tested.contains(c);
  }

  /** Rekap satu rumus di satu kolom. */
  public record RuleResult(String formula, String column, int checked, int matched) {}
}

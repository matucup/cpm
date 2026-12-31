package io.github.matucup.ba.check;

import io.github.matucup.ba.table.Cell;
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

  /** Rekap satu rumus di satu kolom. */
  public record RuleResult(String formula, String column, int checked, int matched) {}
}

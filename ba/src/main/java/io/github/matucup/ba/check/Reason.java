package io.github.matucup.ba.check;

import io.github.matucup.ba.table.Cell;
import io.github.matucup.ba.table.Num;
import java.math.BigDecimal;

/** Menduga mengapa sebuah angka salah, dari pola kesalahan yang lazim. Hasilnya dugaan, bukan kepastian. */
final class Reason {
  private Reason() {}

  /** Kesalahan ketik: koma tergeser, tanda terbalik, angka tertukar, atau satu angka keliru. */
  static String typing(Num written, BigDecimal expected, double tolerance) {
    double w = written.toDouble();
    double e = expected.doubleValue();
    if (w == 0 || e == 0) return "";
    if (Math.abs(w + e) <= tolerance) return "Tandanya terbalik.";
    for (int k = 1; k <= 6; k++) {
      double p = Math.pow(10, k);
      double strict = Math.max(tolerance, 1e-6 * Math.abs(e));
      if (Math.abs(w / p - e) <= strict || Math.abs(w * p - e) <= strict) {
        return "Letak koma tergeser " + k + " angka.";
      }
    }
    String digits = written.value().abs().unscaledValue().toString();
    double unit = Math.pow(10, -written.value().scale()) * Math.signum(w);
    for (int i = 0; i + 1 < digits.length(); i++) {
      if (digits.charAt(i) == digits.charAt(i + 1)) continue;
      String swapped = digits.substring(0, i) + digits.charAt(i + 1) + digits.charAt(i) + digits.substring(i + 2);
      if (Math.abs(Double.parseDouble(swapped) * unit - e) <= tolerance) {
        return "Dua angka tampaknya tertukar: tertulis " + digits.charAt(i) + digits.charAt(i + 1) + ", seharusnya "
            + digits.charAt(i + 1) + digits.charAt(i) + ".";
      }
    }
    // Angka terakhir saja yang berbeda lebih mungkin soal pembulatan daripada salah ketik.
    for (int i = 0; i + 1 < digits.length(); i++) {
      for (char d = '0'; d <= '9'; d++) {
        if (d == digits.charAt(i)) continue;
        String changed = digits.substring(0, i) + d + digits.substring(i + 1);
        if (Math.abs(Double.parseDouble(changed) * unit - e) <= tolerance) {
          return "Hanya satu angka yang berbeda: tertulis " + digits.charAt(i) + ", seharusnya " + d
              + ". Kemungkinan salah ketik.";
        }
      }
    }
    return "";
  }

  /**
   * Kesalahan pada penjumlahan ke bawah: ada baris yang terlewat atau terhitung dua kali.
   *
   * @return sel yang dimaksud, atau null
   */
  static Cell missing(Relation sum, double off, double tolerance, boolean twice) {
    for (Cell c : sum.inputs) {
      double v = c.number().toDouble();
      if (Math.abs(v) <= 4 * tolerance) continue;
      if (Math.abs(twice ? off - v : off + v) <= tolerance) return c;
    }
    return null;
  }

  /** Progres total yang dihitung dengan merata-ratakan persentasenya begitu saja. */
  static boolean plainAverage(Relation weighted) {
    double sum = 0;
    int n = 0;
    for (int i = 1; i < weighted.inputs.size(); i += 2) {
      sum += weighted.inputs.get(i).number().toDouble();
      n++;
    }
    return Math.abs(sum / n - weighted.actual().doubleValue()) <= 2 * weighted.target.number().half();
  }
}

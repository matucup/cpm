package io.github.matucup.ba.table;

import java.math.BigDecimal;

/**
 * Angka seperti tertulis di dokumen.
 *
 * @param decimals jumlah angka di belakang koma yang tercetak; menentukan seberapa besar pembulatannya
 * @param percent true bila ditulis dengan tanda persen
 */
public record Num(BigDecimal value, int decimals, boolean percent) {

  public static Num of(String value) {
    BigDecimal v = new BigDecimal(value);
    return new Num(v, Math.max(0, v.scale()), false);
  }

  public double toDouble() {
    return value.doubleValue();
  }

  public boolean isZero() {
    return value.signum() == 0;
  }

  /** Selisih terbesar antara nilai asli dan yang tercetak: setengah satuan angka terakhir. */
  public double half() {
    return 0.5 * Math.pow(10, -decimals);
  }
}

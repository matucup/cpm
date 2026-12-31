package io.github.matucup.cpm.dcma;

import io.github.matucup.cpm.model.Task;
import io.github.matucup.cpm.model.Times;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/** Pembentuk teks berbahasa Indonesia untuk laporan. */
public final class Text {
  private Text() {}

  /** Pemisah ditetapkan di sini supaya tidak bergantung pada data bahasa di runtime Java. */
  private static String format(String pattern, double v) {
    DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.ROOT);
    symbols.setDecimalSeparator(',');
    symbols.setGroupingSeparator('.');
    symbols.setMinusSign('-');
    DecimalFormat f = new DecimalFormat(pattern, symbols);
    f.setRoundingMode(RoundingMode.HALF_UP);
    return f.format(v);
  }

  /** Angka dengan koma desimal, tanpa nol di belakang: 12,5 atau 12. */
  public static String num(double v) {
    if (Double.isInfinite(v)) return "tak hingga";
    double r = Math.round(v * 10) / 10.0;
    return format("#,##0.#", r == 0 ? 0 : r);
  }

  /** Dibulatkan dua angka tanpa pernah membuat nilai yang gagal tampak menyentuh batasnya. */
  public static String index(double v) {
    double r = Math.round(v * 100) / 100.0;
    if (v < 0.95 - 1e-9 && r >= 0.95) r = 0.94;
    return format("0.00", r);
  }

  /** Satu angka desimal, kecuali bila pembulatan membuat nilai tampak tepat di batas metrik (0, 5, 90, 100). */
  public static String percent(double part, double whole) {
    if (whole == 0) return "0%";
    double v = 100 * part / whole;
    double r = Math.round(v * 10) / 10.0;
    boolean misleading = Math.abs(v - r) > 1e-9 && (r == 0 || r == 5 || r == 90 || r == 100);
    if (!misleading) return num(v) + "%";
    return v < 0.01 ? "<0,01%" : format("0.00", v) + "%";
  }

  public static String days(double v) {
    return num(v) + " hari";
  }

  public static String date(long t) {
    return Times.id(t);
  }

  /** Contoh: ID 46 "Curing". */
  public static String ref(Task t) {
    return "ID " + t.id + " \"" + shorten(t.name, 70) + "\"";
  }

  public static String shorten(String s, int max) {
    return s.length() <= max ? s : s.substring(0, max - 1).stripTrailing() + "…";
  }
}

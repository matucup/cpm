package io.github.matucup.cpm.model;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Waktu disimpan sebagai detik sejak epoch dalam waktu lokal jadwal (tanpa zona waktu),
 * karena MS Project juga tidak menyimpan zona waktu.
 */
public final class Times {
  /** Penanda "tidak ada tanggal". */
  public static final long NONE = Long.MIN_VALUE;
  public static final long DAY = 86_400L;

  /** Ditulis langsung karena data bahasa Indonesia tidak selalu ada di runtime Java yang diperkecil. */
  private static final String[] MONTHS =
      {"Jan", "Feb", "Mar", "Apr", "Mei", "Jun", "Jul", "Agu", "Sep", "Okt", "Nov", "Des"};

  private Times() {}

  public static long of(LocalDateTime t) {
    return t == null ? NONE : t.toEpochSecond(ZoneOffset.UTC);
  }

  public static long of(LocalDate d) {
    return d == null ? NONE : d.toEpochDay() * DAY;
  }

  public static LocalDateTime toDateTime(long t) {
    return t == NONE ? null : LocalDateTime.ofEpochSecond(t, 0, ZoneOffset.UTC);
  }

  public static LocalDate toDate(long t) {
    return t == NONE ? null : LocalDate.ofEpochDay(Math.floorDiv(t, DAY));
  }

  /** Format ISO (yyyy-MM-ddTHH:mm) untuk JSON, atau null. */
  public static String iso(long t) {
    return t == NONE ? null : toDateTime(t).toString();
  }

  /** Format tanggal Indonesia, contoh "5 Agu 2026". */
  public static String id(long t) {
    if (t == NONE) return "-";
    LocalDate d = toDate(t);
    return d.getDayOfMonth() + " " + MONTHS[d.getMonthValue() - 1] + " " + d.getYear();
  }

  public static boolean has(long t) {
    return t != NONE;
  }
}

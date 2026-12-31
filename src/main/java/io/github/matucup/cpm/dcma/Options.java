package io.github.matucup.cpm.dcma;

import java.time.LocalDate;

/**
 * Pengaturan evaluasi.
 *
 * @param statusDate pengganti status date di file, atau null
 * @param targetUid Unique ID task yang dijadikan titik selesai, atau null untuk akhir proyek
 * @param nearCriticalDays batas float jalur hampir kritis, dalam hari kerja
 */
public record Options(LocalDate statusDate, Integer targetUid, double nearCriticalDays) {
  public static final Options DEFAULT = new Options(null, null, 10);
}

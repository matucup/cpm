package io.github.matucup.cpm.dcma;

import java.util.List;

/**
 * Hasil satu metrik DCMA.
 *
 * @param toFix jumlah minimum yang harus dibenahi supaya lulus, atau null
 * @param outside temuan serupa pada milestone, yang tidak dihitung dalam metrik resmi
 */
public record Check(int number, String name, String title, Status status, String value, String threshold,
    Integer count, Integer total, Integer toFix, String meaning, String result, List<String> advice,
    List<Finding> findings, int outside) {

  public enum Status { PASS, FAIL, NA }

  /**
   * Satu temuan beserta saran perbaikannya.
   *
   * @param critical true bila task berada di critical path sebenarnya
   * @param counted false untuk milestone, yang tidak ikut dihitung dalam metrik
   */
  public record Finding(int id, int uid, String task, String group, String issue, String fix,
      boolean critical, boolean counted) {}
}

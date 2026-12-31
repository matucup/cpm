package io.github.matucup.cpm.engine;

import io.github.matucup.cpm.model.Link;

/** Penyebab yang menentukan tanggal mulai sebuah task. */
public record Driver(Kind kind, Link link) {
  public enum Kind {
    /** Predecessor (logika jaringan). */
    LINK,
    /** Tidak punya predecessor yang menahan, jadi mulai di awal proyek. */
    PROJECT_START,
    /** Tanggal constraint (SNET, FNET, MSO, MFO, SNLT, FNLT). */
    CONSTRAINT,
    /** Task manual, tanggalnya diketik. */
    MANUAL,
    /** Sudah berjalan; sisa pekerjaan dimulai dari tanggal resume. */
    IN_PROGRESS,
    /** Sudah selesai. */
    COMPLETE,
    /** Task dari file proyek lain. */
    EXTERNAL,
    /** Resource leveling. */
    LEVELING,
    /** Tanggal di file lebih lambat daripada tuntutan logika tanpa sebab yang terbaca. */
    UNEXPLAINED
  }

  static Driver of(Kind kind) {
    return new Driver(kind, null);
  }
}

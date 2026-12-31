package io.github.matucup.cpm.model;

/** Jenis hubungan antar task. */
public enum LinkType {
  FS, SS, FF, SF;

  /** True bila ujung predecessor yang dipakai adalah finish. */
  public boolean fromFinish() {
    return this == FS || this == FF;
  }

  /** True bila ujung successor yang dikendalikan adalah start. */
  public boolean toStart() {
    return this == FS || this == SS;
  }
}

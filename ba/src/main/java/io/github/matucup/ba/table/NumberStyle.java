package io.github.matucup.ba.table;

/** Cara menulis angka di sebuah tabel. Lampiran BA memakai keduanya, kadang di satu dokumen. */
public enum NumberStyle {
  /** 1.234.567,89 */
  COMMA(',', '.'),
  /** 1,234,567.89 */
  DOT('.', ',');

  public final char decimal;
  public final char group;

  NumberStyle(char decimal, char group) {
    this.decimal = decimal;
    this.group = group;
  }
}

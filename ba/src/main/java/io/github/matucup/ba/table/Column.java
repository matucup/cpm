package io.github.matucup.ba.table;

import java.util.List;

/** Satu kolom tabel. */
public final class Column {
  public final int index;
  /** Judul dari baris header paling atas sampai paling bawah, misalnya "PROGRES", "BULAN INI", "BOBOT %". */
  public final List<String> path;
  /** Arti kolom; menentukan rumus apa yang seharusnya berlaku. */
  public Role role = Role.OTHER;
  /** True bila artinya dipilih pengguna, sehingga tidak ditebak ulang. */
  public boolean pinned;
  /** Arti menurut Qwen, hanya dipakai bila judulnya tidak dikenali aplikasi; null bila tidak ada. */
  public Role hint;

  public Column(int index, List<String> path) {
    this.index = index;
    this.path = List.copyOf(path);
  }

  /** Judul lengkap dalam satu baris. */
  public String title() {
    return path.isEmpty() ? "Kolom " + (index + 1) : String.join(" › ", path);
  }

  public String leaf() {
    return path.isEmpty() ? "" : path.get(path.size() - 1);
  }
}

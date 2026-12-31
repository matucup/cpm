package io.github.matucup.ba.agent;

/** Pengamat jalannya pemeriksaan, supaya antarmuka bisa menampilkan kemajuannya. */
public interface Listener {
  Listener SILENT = new Listener() {};

  /** Langkah baru yang patut diketahui pengguna. */
  default void step(String message) {}

  /**
   * Kemajuan membaca pindaian.
   *
   * @param done sel yang sudah dibaca
   * @param total sel yang harus dibaca
   */
  default void progress(int done, int total) {}

  /** Hasil sementara sudah berubah. */
  default void changed() {}
}

package io.github.matucup.ba.check;

import java.util.List;

/**
 * Satu temuan pada tabel.
 *
 * @param row nomor baris data, atau -1 bila temuannya menyangkut seluruh kolom
 * @param place sebutan baris dan kolomnya
 * @param written angka yang tertulis
 * @param expected angka menurut hitung ulang
 * @param difference selisihnya, beserta satuannya
 * @param formula rumus dalam kata-kata
 * @param arithmetic rumus dengan angka-angkanya
 * @param reason dugaan penyebab, atau kosong
 * @param impact pengaruhnya dalam rupiah, atau kosong
 * @param cells semua sel yang terlibat, untuk disorot
 * @param evidence banyaknya hubungan hitung yang menunjuk ke sel ini
 * @param group penanda temuan sejenis pada kolom yang sama, atau kosong
 * @param consequence true bila selisihnya hanya terbawa dari temuan lain
 */
public record Finding(Kind kind, int row, int column, String place, String written, String expected, String difference, String formula,
    String arithmetic, String reason, String impact, List<Ref> cells, int evidence, Trust trust, String group, boolean consequence) {

  public enum Kind {
    /** Hasil hitungnya berbeda di luar batas pembulatan. */
    WRONG,
    /** Cocok hanya bila ada desimal yang tidak tercetak. */
    ROUNDING,
    /** Melewati batas yang masuk akal, misalnya progres di atas 100%. */
    LIMIT,
    /** Sel berisi galat Excel seperti #REF!. */
    BROKEN
  }

  /** Seberapa pasti angkanya memang tertulis begitu di dokumen. */
  public enum Trust {
    /** Dari lapisan teks PDF atau dibenarkan pengguna. */
    CERTAIN,
    /** Dibaca Qwen lebih dari sekali dengan hasil sama. */
    REREAD,
    /** Baru dibaca sekali, atau hasil bacanya berbeda-beda. */
    UNSURE
  }

  /** Letak satu sel: nomor baris data dan nomor kolom, mulai dari 0. */
  public record Ref(int row, int column) {}
}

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
public record Finding(Kind kind, int row, int column, String place, String written, String expected, String difference,
    String formula,
    String arithmetic, String reason, String impact, List<Ref> cells, int evidence, Trust trust, String group,
    boolean consequence) {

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

  /** Temuan tanpa penjelasan; dilengkapi dengan metode-metode di bawah. */
  static Finding of(Kind kind, Ref at, String place, String written, String expected, String difference) {
    return new Finding(kind, at.row, at.column, place, written, expected, difference, "", "", "", "", List.of(at), 1,
        Trust.CERTAIN, "", false);
  }

  Finding computed(String formula, String arithmetic) {
    return new Finding(kind, row, column, place, written, expected, difference, formula, arithmetic, reason, impact,
        cells, evidence, trust, group, consequence);
  }

  Finding because(String reason, String impact) {
    return new Finding(kind, row, column, place, written, expected, difference, formula, arithmetic, reason, impact,
        cells, evidence, trust, group, consequence);
  }

  Finding shownBy(List<Ref> cells, int evidence, Trust trust) {
    return new Finding(kind, row, column, place, written, expected, difference, formula, arithmetic, reason, impact,
        cells, evidence, trust, group, consequence);
  }

  Finding in(String group) {
    return new Finding(kind, row, column, place, written, expected, difference, formula, arithmetic, reason, impact,
        cells, evidence, trust, group, consequence);
  }

  /** Temuan yang sama, ditandai hanya terbawa dari kesalahan di baris lain. */
  Finding carriedFrom(String origin) {
    return new Finding(kind, row, column, place, written, expected, difference, formula, arithmetic,
        "Selisihnya terbawa dari baris “" + origin + "”.", impact, cells, evidence, trust, group, true);
  }
}

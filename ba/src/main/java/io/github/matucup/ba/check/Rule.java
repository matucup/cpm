package io.github.matucup.ba.check;

/**
 * Rumus yang seharusnya berlaku di sebuah kolom.
 *
 * @param id pengenal rumus, untuk mengelompokkan hubungan sejenis
 * @param text rumus dalam kata-kata, memakai judul kolom yang tertulis di dokumen
 * @param firm true bila rumusnya pasti berlaku; false bila bergantung pada tebakan arti kolom
 */
public record Rule(String id, String text, boolean firm) {}

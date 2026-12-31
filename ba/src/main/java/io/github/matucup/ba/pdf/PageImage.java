package io.github.matucup.ba.pdf;

import io.github.matucup.ba.vision.Gray;
import java.util.List;

/**
 * Satu halaman yang siap dibaca.
 *
 * @param glyphs huruf dari lapisan teks; kosong untuk pindaian
 * @param scanned true bila halamannya berupa gambar, sehingga tulisannya harus dibaca Qwen
 */
public record PageImage(int number, Gray image, int dpi, List<Glyph> glyphs, boolean scanned) {}

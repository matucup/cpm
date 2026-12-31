package io.github.matucup.ba.read;

import io.github.matucup.ba.pdf.BaException;
import io.github.matucup.ba.vision.Gray;

/** Model yang bisa membaca gambar. Dipisahkan dari Ollama supaya alur bacanya bisa diuji tanpa model sungguhan. */
public interface Vision {
  /**
   * Menjawab satu perintah.
   *
   * @param image gambar yang disertakan, atau null
   * @param maxTokens batas panjang jawaban; model kecil kadang mengulang-ulang tanpa henti
   */
  String ask(String prompt, Gray image, int maxTokens, Cancel cancel) throws BaException;
}

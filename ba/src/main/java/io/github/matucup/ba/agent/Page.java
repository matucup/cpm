package io.github.matucup.ba.agent;

import io.github.matucup.ba.vision.Gray;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import javax.imageio.ImageIO;

/** Satu halaman dokumen beserta gambarnya, yang sudah diluruskan. */
public final class Page {
  public enum State {
    /** Belum diproses. */
    WAITING,
    /** Pindaian yang sedang dibaca Qwen. */
    READING,
    DONE,
    /** Tidak dibaca: tidak ada tabel, dilewati pengguna, atau Qwen tidak tersedia. */
    SKIPPED,
    FAILED
  }

  public final int number;
  public final boolean scanned;
  public final int width;
  public final int height;
  public final int dpi;
  public final byte[] jpeg;
  /** Banyaknya tabel dan sel berisi yang ditemukan. */
  public int tables;
  public int cells;
  public State state = State.WAITING;
  public String note = "";

  Page(int number, boolean scanned, Gray image, int dpi) {
    this.number = number;
    this.scanned = scanned;
    this.width = image.w;
    this.height = image.h;
    this.dpi = dpi;
    this.jpeg = image.jpeg(0.75);
  }

  public Gray image() {
    try {
      return Gray.of(ImageIO.read(new ByteArrayInputStream(jpeg)));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}

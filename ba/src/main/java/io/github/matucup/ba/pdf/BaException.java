package io.github.matucup.ba.pdf;

/** Masalah yang bisa dijelaskan kepada pengguna. */
public class BaException extends Exception {
  private static final long serialVersionUID = 1L;

  public BaException(String message) {
    super(message);
  }

  public BaException(String message, Throwable cause) {
    super(message, cause);
  }
}

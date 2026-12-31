package io.github.matucup.cpm.io;

/** Kesalahan yang pesannya layak ditampilkan langsung kepada pengguna. */
public class ScheduleException extends Exception {
  private static final long serialVersionUID = 1L;

  public ScheduleException(String message) {
    super(message);
  }

  public ScheduleException(String message, Throwable cause) {
    super(message, cause);
  }
}

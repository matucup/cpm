package io.github.matucup.ba.read;

import java.util.ArrayList;
import java.util.List;

/** Tombol batal: menghentikan pekerjaan panjang dari thread lain. */
public final class Cancel {
  /** Dilempar begitu pekerjaan dibatalkan pengguna. */
  public static final class Cancelled extends RuntimeException {
    private static final long serialVersionUID = 1L;

    Cancelled() {
      super("Dibatalkan.");
    }
  }

  private final List<Runnable> listeners = new ArrayList<>();
  private boolean cancelled;

  public void cancel() {
    List<Runnable> all;
    synchronized (this) {
      cancelled = true;
      all = new ArrayList<>(listeners);
    }
    all.forEach(Runnable::run);
  }

  public synchronized boolean cancelled() {
    return cancelled;
  }

  public void check() {
    if (cancelled()) throw new Cancelled();
  }

  /** Mendaftarkan tindakan yang dijalankan saat dibatalkan, misalnya memutus sambungan ke model. */
  void on(Runnable action) {
    synchronized (this) {
      listeners.add(action);
      if (!cancelled) return;
    }
    action.run();
  }

  synchronized void off(Runnable action) {
    listeners.remove(action);
  }
}

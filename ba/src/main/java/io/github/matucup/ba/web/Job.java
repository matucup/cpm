package io.github.matucup.ba.web;

import io.github.matucup.ba.agent.Document;
import io.github.matucup.ba.agent.Listener;
import io.github.matucup.ba.read.Cancel;
import io.github.matucup.ba.report.Report;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Satu dokumen yang sedang atau sudah diperiksa, beserta kemajuannya. */
final class Job implements Listener {
  enum State { QUEUED, RUNNING, DONE, STOPPED, FAILED }

  /**
   * Keadaan saat ini untuk ditampilkan browser.
   *
   * @param version bertambah setiap kali hasilnya berubah
   * @param report hasil sementara atau akhir; null bila browser sudah punya versi ini
   */
  record View(String id, State state, String error, List<String> steps, int done, int total, long seconds, int version,
      Report report) {}

  final String id = UUID.randomUUID().toString();
  final Document document;
  final Cancel cancel = new Cancel();
  private final List<String> steps = new ArrayList<>();
  private State state = State.QUEUED;
  private String error = "";
  private int done;
  private int total;
  private long reading;
  private long finished;
  private int version = 1;

  Job(Document document) {
    this.document = document;
  }

  synchronized void begin() {
    state = State.RUNNING;
  }

  synchronized void end(State result, String message) {
    state = result;
    error = message;
    finished = System.nanoTime();
    version++;
  }

  synchronized boolean active() {
    return state == State.QUEUED || state == State.RUNNING;
  }

  @Override public synchronized void step(String message) {
    steps.add(message);
  }

  @Override public synchronized void progress(int done, int total) {
    if (reading == 0) reading = System.nanoTime();
    this.done = done;
    this.total = total;
  }

  @Override public synchronized void changed() {
    version++;
  }

  /** @param known versi yang sudah dimiliki browser */
  View view(int known) {
    int now;
    synchronized (this) {
      now = version;
    }
    // Laporan disusun di luar kunci, supaya pembacaan tidak ikut menunggu.
    Report report = now == known ? null : Report.of(document);
    synchronized (this) {
      long until = finished == 0 ? System.nanoTime() : finished;
      long seconds = reading == 0 ? 0 : (until - reading) / 1_000_000_000L;
      return new View(id, state, error, List.copyOf(steps), done, total, seconds, now, report);
    }
  }
}

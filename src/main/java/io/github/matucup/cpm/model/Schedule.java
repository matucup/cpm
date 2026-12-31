package io.github.matucup.cpm.model;

import static io.github.matucup.cpm.model.Times.NONE;

import java.util.ArrayList;
import java.util.List;

/** Jadwal lengkap dalam bentuk yang tidak bergantung pada pustaka pembaca file. */
public final class Schedule {
  public String fileName = "";
  public String title = "";
  /** Contoh: "MPP (Microsoft Project 16.0)". */
  public String source = "";
  public long start = NONE;
  public long finish = NONE;
  public long statusDate = NONE;
  public long lastSaved = NONE;
  public WorkCalendar calendar = WorkCalendar.ALWAYS;
  public long daySeconds = 8 * 3600L;
  public boolean fromFinish;
  /** Opsi "Tasks will always honor their constraint dates". */
  public boolean honorConstraints = true;
  /** Opsi "Split in-progress tasks": sisa pekerjaan tetap mengikuti predecessor. */
  public boolean splitInProgress = true;
  public boolean multipleCriticalPaths;
  public double criticalSlackLimitDays;

  public final List<Task> tasks = new ArrayList<>();
  public final List<Link> links = new ArrayList<>();
  public final List<String> notes = new ArrayList<>();

  public void add(Task t) {
    t.index = tasks.size();
    tasks.add(t);
  }

  public Link link(Task pred, Task succ, LinkType type, long lag, boolean elapsed, double percent) {
    Link l = new Link(pred, succ, type, lag, elapsed, percent);
    links.add(l);
    pred.succs.add(l);
    succ.preds.add(l);
    return l;
  }

  public Task byUid(int uid) {
    for (Task t : tasks) {
      if (t.uid == uid) return t;
    }
    return null;
  }

  /** Konversi detik kerja ke hari kerja proyek. */
  public double days(long seconds) {
    return seconds / (double) daySeconds;
  }
}

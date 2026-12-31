package io.github.matucup.cpm.model;

import static io.github.matucup.cpm.model.Times.NONE;

import java.util.ArrayList;
import java.util.List;

/** Satu baris jadwal. Diisi oleh pembaca file, lalu diperlakukan sebagai data baca-saja. */
public final class Task {
  /** Posisi di {@link Schedule#tasks}; dipakai mesin sebagai indeks larik. */
  public int index;
  public int uid;
  public int id;
  public String wbs = "";
  public String name = "";
  public int level;
  public Task parent;
  public final List<Task> children = new ArrayList<>();

  public boolean summary;
  /** Titik waktu berdurasi nol. Task berdurasi yang hanya diberi tanda milestone tidak termasuk. */
  public boolean milestone;
  public boolean active = true;
  public boolean manual;
  public boolean external;
  /** Level of Effort, dikecualikan dari metrik DCMA. */
  public boolean loe;
  public boolean estimated;

  public long start = NONE;
  public long finish = NONE;
  public long actualStart = NONE;
  public long actualFinish = NONE;
  public long stop = NONE;
  public long resume = NONE;
  public long earlyStart = NONE;

  /** Durasi dalam detik kerja (atau detik kalender bila {@link #elapsed}). */
  public long duration;
  public long actualDuration;
  public long remainingDuration;
  public boolean elapsed;
  public double percentComplete;

  public Constraint constraint = Constraint.ASAP;
  public long constraintDate = NONE;
  public long deadline = NONE;
  /** Penundaan hasil resource leveling, dalam detik kalender. */
  public long levelingDelay;

  public long baselineStart = NONE;
  public long baselineFinish = NONE;
  /** Durasi baseline dalam detik kerja, atau NONE. */
  public long baselineDuration = NONE;

  /** Total slack versi MS Project dalam hari kerja, atau null bila tidak tersedia. */
  public Double totalSlackDays;
  /** Flag Critical versi MS Project. */
  public boolean critical;

  public List<String> resources = List.of();
  public double workHours;
  public double cost;

  /** Kalender untuk durasi: kalender task dan/atau resource. */
  public WorkCalendar calendar = WorkCalendar.ALWAYS;
  /** Kalender untuk lag: kalender task atau proyek, tanpa kalender resource. */
  public WorkCalendar lagCalendar = WorkCalendar.ALWAYS;

  public final List<Link> preds = new ArrayList<>();
  public final List<Link> succs = new ArrayList<>();

  public boolean isStarted() {
    return Times.has(actualStart);
  }

  public boolean isComplete() {
    return Times.has(actualFinish) || percentComplete >= 100;
  }

  public boolean isInProgress() {
    return isStarted() && !isComplete();
  }

  /** Task yang ikut membentuk jaringan logika. */
  public boolean inNetwork() {
    return !summary && active && Times.has(start) && Times.has(finish);
  }

  public boolean hasResourceOrCost() {
    return !resources.isEmpty() || workHours > 0 || cost > 0;
  }

  public boolean isDescendantOf(Task other) {
    for (Task p = parent; p != null; p = p.parent) {
      if (p == other) return true;
    }
    return false;
  }

  @Override public String toString() {
    return id + " " + name;
  }
}

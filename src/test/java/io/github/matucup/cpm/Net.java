package io.github.matucup.cpm;

import io.github.matucup.cpm.model.Constraint;
import io.github.matucup.cpm.model.Link;
import io.github.matucup.cpm.model.LinkType;
import io.github.matucup.cpm.model.Schedule;
import io.github.matucup.cpm.model.Task;
import io.github.matucup.cpm.model.Times;
import io.github.matucup.cpm.model.WorkCalendar;
import java.time.LocalDate;

/**
 * Pembuat jaringan kecil untuk pengujian. Tanggal ditulis sebagai nomor hari kerja sejak awal proyek
 * (0 = Senin 5 Januari 2026), sehingga hasil yang diharapkan mudah dihitung dengan tangan.
 */
public final class Net {
  public static final long HOUR = 3600;
  public static final LocalDate MONDAY = LocalDate.of(2026, 1, 5);
  public final WorkCalendar standard =
      WorkCalendar.weekly("Standard", 5, MONDAY.minusDays(30), MONDAY.plusYears(2));
  public final WorkCalendar everyDay =
      WorkCalendar.weekly("7 Hari", 7, MONDAY.minusDays(30), MONDAY.plusYears(2));
  public final Schedule schedule = new Schedule();

  public Net() {
    schedule.fileName = "uji.mpp";
    schedule.title = "Uji";
    schedule.start = start(0);
    schedule.calendar = standard;
    schedule.statusDate = start(0);
  }

  /** Pukul 08.00 pada hari kerja ke-n. */
  public long start(int n) {
    return Times.of(day(n)) + 8 * HOUR;
  }

  /** Pukul 17.00 pada hari kerja ke-n. */
  public long end(int n) {
    return Times.of(day(n)) + 17 * HOUR;
  }

  public static LocalDate day(int n) {
    return MONDAY.plusDays(n / 5 * 7L + n % 5);
  }

  /** Task otomatis yang di file tampil mulai hari kerja ke-{@code from}. */
  public Task task(String name, int from, int days) {
    Task t = new Task();
    t.uid = t.id = schedule.tasks.size() + 1;
    t.name = name;
    t.calendar = t.lagCalendar = standard;
    t.duration = t.remainingDuration = days * 8 * HOUR;
    t.milestone = days == 0;
    t.start = days == 0 ? end(from) : start(from);
    t.finish = days == 0 ? end(from) : end(from + days - 1);
    schedule.add(t);
    schedule.finish = Math.max(schedule.finish, t.finish);
    return t;
  }

  /** Milestone pada akhir hari kerja ke-n. */
  public Task milestone(String name, int n) {
    return task(name, n, 0);
  }

  public Task summary(String name, Task... children) {
    Task s = new Task();
    s.uid = s.id = schedule.tasks.size() + 1;
    s.name = name;
    s.summary = true;
    s.calendar = s.lagCalendar = standard;
    schedule.add(s);
    for (Task c : children) {
      c.parent = s;
      s.children.add(c);
      s.start = Times.has(s.start) ? Math.min(s.start, c.start) : c.start;
      s.finish = Math.max(s.finish, c.finish);
    }
    return s;
  }

  public Link link(Task pred, Task succ) {
    return link(pred, succ, LinkType.FS, 0);
  }

  public Link link(Task pred, Task succ, LinkType type, int lagDays) {
    return schedule.link(pred, succ, type, lagDays * 8 * HOUR, false, Double.NaN);
  }

  public void constrain(Task t, Constraint c, long date) {
    t.constraint = c;
    t.constraintDate = date;
  }

  /** Tandai selesai sesuai tanggalnya. */
  public void complete(Task t) {
    t.actualStart = t.start;
    t.actualFinish = t.finish;
    t.percentComplete = 100;
    t.actualDuration = t.duration;
    t.remainingDuration = 0;
  }

  /** Tandai berjalan: sisa pekerjaan dilanjutkan pada hari kerja ke-{@code resume}. */
  public void running(Task t, double percent, int resume) {
    t.actualStart = t.start;
    t.percentComplete = percent;
    t.actualDuration = Math.round(t.duration * percent / 100);
    t.remainingDuration = t.duration - t.actualDuration;
    t.resume = start(resume);
  }

  public void baseline(Task t, int from, int days) {
    t.baselineStart = start(from);
    t.baselineFinish = days == 0 ? end(from) : end(from + days - 1);
    t.baselineDuration = days * 8 * HOUR;
  }

  public void slack(Task t, double days) {
    t.totalSlackDays = days;
    t.critical = days <= 0;
  }
}

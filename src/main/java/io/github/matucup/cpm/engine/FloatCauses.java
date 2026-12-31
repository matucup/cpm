package io.github.matucup.cpm.engine;

import io.github.matucup.cpm.model.Constraint;
import io.github.matucup.cpm.model.Schedule;
import io.github.matucup.cpm.model.Task;
import io.github.matucup.cpm.model.Times;
import java.util.Arrays;
import java.util.List;

/**
 * Menelusuri asal Total Slack: untuk setiap task dicari tanggal batas (deadline, constraint, atau akhir
 * proyek) yang paling menekan lewat rangkaian successor-nya.
 */
public final class FloatCauses {
  public enum Kind { PROJECT_FINISH, DEADLINE, CONSTRAINT }

  /** Batas tanggal yang menentukan float sebuah task. */
  public record Cause(Kind kind, Task task, long date) {}

  private final Engine engine;
  private final double[] slack;
  private final Cause[] cause;

  public FloatCauses(Engine engine) {
    this.engine = engine;
    int n = engine.schedule().tasks.size();
    this.slack = new double[n];
    this.cause = new Cause[n];
    Arrays.fill(slack, Double.POSITIVE_INFINITY);
    propagate();
  }

  private void propagate() {
    Schedule s = engine.schedule();
    List<Task> tasks = s.tasks;
    long end = tasks.stream().filter(Task::inNetwork).mapToLong(engine.file()::finish).max().orElse(0);
    Cause finish = new Cause(Kind.PROJECT_FINISH, null, end);
    int[] order = engine.order();
    for (int k = order.length - 1; k >= 0; k--) {
      Task t = tasks.get(order[k]);
      if (t.isComplete()) continue;
      limit(t, end, false, finish);
      for (Task owner = t; owner != null; owner = owner.parent) ownLimits(t, owner);
      Edge[] edges = engine.edges(t);
      for (int i = 0; i < edges.length; i++) {
        Edge e = edges[i];
        if (!e.live) continue;
        double linkFloat = engine.file().slack(t, i) / (double) t.calendar.typicalDaySeconds();
        for (Task p : Engine.sources(e.link.pred)) {
          double through = slack[t.index] + linkFloat + engine.file().behindSummary(p, e.link);
          if (Engine.canDrive(p, e.link) && through < slack[p.index]) {
            slack[p.index] = through;
            cause[p.index] = cause[t.index];
          }
        }
      }
    }
  }

  private void ownLimits(Task t, Task owner) {
    if (Times.has(owner.deadline)) {
      limit(t, owner.deadline, false, new Cause(Kind.DEADLINE, owner, owner.deadline));
    }
    Constraint c = owner.constraint;
    if (!c.hard || !Times.has(owner.constraintDate)) return;
    boolean onStart = c == Constraint.MSO || c == Constraint.SNLT;
    if (onStart && (owner != t || t.isStarted())) return;
    limit(t, owner.constraintDate, onStart, new Cause(Kind.CONSTRAINT, owner, owner.constraintDate));
  }

  private void limit(Task t, long date, boolean onStart, Cause source) {
    long from = onStart ? engine.file().start(t) : engine.file().finish(t);
    double days = engine.schedule().days(engine.schedule().calendar.work(from, date));
    if (days < slack[t.index]) {
      slack[t.index] = days;
      cause[t.index] = source;
    }
  }

  /** Total slack hasil penelusuran dalam hari kerja. */
  public double slack(Task t) {
    return slack[t.index];
  }

  public Cause cause(Task t) {
    return cause[t.index];
  }
}

package io.github.matucup.cpm.engine;

import io.github.matucup.cpm.model.LinkType;
import io.github.matucup.cpm.model.Schedule;
import io.github.matucup.cpm.model.Task;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Critical Path Test (DCMA #12): sebuah task diperpanjang 600 hari lalu dilihat apakah tanggal selesai
 * target bergeser sebanding. Bila tidak, dicari di mana penundaan itu berhenti merambat. Uji ini memakai
 * jadwal apa adanya, lengkap dengan hard constraint dan task manualnya.
 */
public final class DelayTest {
  public static final int DELAY_DAYS = 600;
  /** Sebanding berarti sedikitnya 95%, memberi ruang untuk perbedaan kalender. */
  private static final double PROPORTIONAL = 0.95;

  public enum Stop {
    NO_SUCCESSOR, HARD_CONSTRAINT, MANUAL, ALREADY_STARTED, EXTERNAL, START_LINK_ONLY, INACTIVE_LINK
  }

  /** Titik berhentinya penundaan: {@code at} adalah task yang tidak ikut bergeser. */
  public record Blocker(Task from, Task at, Stop reason) {}

  public record Outcome(Task task, double taskShiftDays, double targetShiftDays, boolean passed,
      List<Blocker> blockers) {}

  private final Engine engine;
  private final Schedule schedule;
  private final Task target;

  public DelayTest(Engine engine, Task target) {
    this.engine = engine;
    this.schedule = engine.schedule();
    this.target = target;
  }

  public Outcome run(Task task) {
    long[] after = engine.simulate(task, DELAY_DAYS * schedule.daySeconds, false).finish();
    double taskShift = after[task.index] - engine.file().finish(task);
    double targetShift = after[target.index] - engine.file().finish(target);
    boolean passed = taskShift > 0 && targetShift >= PROPORTIONAL * taskShift;
    double toDays = schedule.days(schedule.calendar.work(engine.file().finish(task), after[task.index]))
        / Math.max(1, taskShift);
    return new Outcome(task, taskShift * toDays, targetShift * toDays, passed,
        passed ? List.of() : findBlockers(task, after, taskShift));
  }

  private List<Blocker> findBlockers(Task origin, long[] after, double taskShift) {
    Map<Task, Blocker> found = new LinkedHashMap<>();
    Set<Task> seen = new HashSet<>(Set.of(origin));
    ArrayDeque<Task> queue = new ArrayDeque<>(List.of(origin));
    while (!queue.isEmpty()) {
      Task t = queue.poll();
      List<Engine.Outgoing> next = engine.outgoing(t);
      if (next.isEmpty() && t != target) {
        found.putIfAbsent(t, new Blocker(t, t, Stop.NO_SUCCESSOR));
      }
      for (Engine.Outgoing o : next) {
        Task s = o.succ();
        if (after[s.index] - engine.file().finish(s) >= 0.5 * taskShift) {
          if (seen.add(s)) queue.add(s);
        } else {
          found.putIfAbsent(s, new Blocker(t, s, reason(t, s, o.edge(), t == origin)));
        }
      }
    }
    return new ArrayList<>(found.values());
  }

  private static Stop reason(Task from, Task at, Edge edge, boolean origin) {
    if (at.isStarted() || at.isComplete()) return Stop.ALREADY_STARTED;
    if (at.external) return Stop.EXTERNAL;
    if (at.manual) return Stop.MANUAL;
    if (at.constraint.hard) return Stop.HARD_CONSTRAINT;
    LinkType type = edge.link.type;
    if (!type.fromFinish() && (origin || from.isStarted())) return Stop.START_LINK_ONLY;
    return Stop.INACTIVE_LINK;
  }

  /**
   * Berapa hari kerja target maju bila durasi (sisa) task ini dihilangkan sama sekali, dihitung pada
   * jadwal menurut logika. Inilah batas manfaat dari mempercepat task tersebut.
   */
  public double maxAcceleration(Task task) {
    long span = engine.span(task);
    if (span == 0) return 0;
    long[] after = engine.simulate(task, -span, true).finish();
    return Math.max(0, schedule.days(schedule.calendar.work(after[target.index], engine.logic().finish(target))));
  }
}

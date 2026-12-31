package io.github.matucup.cpm.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.matucup.cpm.Net;
import io.github.matucup.cpm.model.Constraint;
import io.github.matucup.cpm.model.LinkType;
import io.github.matucup.cpm.model.Task;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Jaringan kecil dengan jawaban yang dihitung tangan. */
class CriticalPathTest {
  private final Net net = new Net();
  private Engine engine;

  private CriticalPath trace() {
    engine = new Engine(net.schedule);
    for (Task t : net.schedule.tasks) {
      if (t.inNetwork() && !t.manual && !t.constraint.hard) {
        assertTrue(engine.isMatched(t) || engine.isAlapShifted(t), t + " tidak cocok dengan tanggal di file");
      }
    }
    return new CriticalPath(engine, CriticalPath.projectCompletion(engine));
  }

  @Test void followsTheLongestBranch() {
    Task a = net.task("A", 0, 5);
    Task b = net.task("B", 5, 3);
    Task d = net.task("D", 5, 4);
    Task c = net.task("C", 9, 2);
    net.link(a, b);
    net.link(a, d);
    net.link(b, c);
    net.link(d, c);
    CriticalPath path = trace();
    assertEquals(List.of(a, d, c), path.path());
    assertEquals(1, path.pathFloat(b), 1e-9);
    assertEquals(List.of(b), path.nearCritical(10));
    assertTrue(path.isContinuous(net.start(0)));
    DelayTest test = new DelayTest(engine, c);
    assertEquals(5, test.maxAcceleration(a), 1e-9);
    assertEquals(1, test.maxAcceleration(d), 1e-9, "dibatasi cabang B");
    assertEquals(0, test.maxAcceleration(b), 1e-9);
  }

  @Test void hardConstraintCannotHideTheRealFinish() {
    Task a = net.task("A", 0, 10);
    Task b = net.task("B", 4, 5);
    Task end = net.milestone("Selesai", 8);
    net.constrain(b, Constraint.MSO, net.start(4));
    net.link(a, b);
    net.link(b, end);
    CriticalPath path = trace();
    assertEquals(end, path.target());
    assertEquals(List.of(a, b, end), path.path());
    assertEquals(net.end(8), engine.file().finish(end));
    assertEquals(net.end(14), engine.logic().finish(end), "B baru bisa mulai hari ke-10");
    assertEquals(6, engine.file().violationDays(b), 1e-9);

    DelayTest.Outcome o = new DelayTest(engine, end).run(a);
    assertFalse(o.passed());
    assertEquals(0, o.targetShiftDays(), 1e-9);
    assertEquals(DelayTest.Stop.HARD_CONSTRAINT, o.blockers().get(0).reason());
    assertEquals(b, o.blockers().get(0).at());
  }

  @Test void manualTaskIsReleasedToo() {
    Task a = net.task("A", 0, 10);
    Task m = net.task("Manual", 5, 5);
    Task end = net.milestone("Selesai", 9);
    m.manual = true;
    net.link(a, m);
    net.link(m, end);
    CriticalPath path = trace();
    assertEquals(net.end(14), engine.logic().finish(end));
    assertEquals(List.of(a, m, end), path.path());
    assertEquals(DelayTest.Stop.MANUAL, new DelayTest(engine, end).run(a).blockers().get(0).reason());
  }

  @Test void dateConstraintBreaksThePath() {
    Task a = net.task("A", 0, 3);
    Task b = net.task("B", 20, 5);
    Task end = net.milestone("Selesai", 24);
    net.constrain(b, Constraint.SNET, net.start(20));
    net.link(a, b);
    net.link(b, end);
    CriticalPath path = trace();
    assertEquals(List.of(b, end), path.path());
    assertEquals(17, path.pathFloat(a), 1e-9);
    assertEquals(List.of(b), path.origins());
    assertEquals(Driver.Kind.CONSTRAINT, path.originKind(b));
    assertFalse(path.isContinuous(net.start(0)));
    assertTrue(path.isContinuous(net.start(19)), "satu hari sebelum mulai masih wajar");
  }

  @Test void constraintAtProjectStartIsHarmless() {
    Task a = net.task("A", 0, 3);
    Task b = net.task("B", 3, 2);
    net.constrain(a, Constraint.SNET, net.start(0));
    net.link(a, b);
    CriticalPath path = trace();
    assertEquals(Driver.Kind.PROJECT_START, path.originKind(a));
    assertTrue(path.isContinuous(net.start(0)));
  }

  @Test void asLateAsPossibleIsNotCritical() {
    Task a = net.task("A", 0, 10);
    Task x = net.task("ALAP", 8, 2);
    Task end = net.milestone("Selesai", 9);
    x.constraint = Constraint.ALAP;
    net.link(a, end);
    net.link(x, end);
    CriticalPath path = trace();
    assertEquals(List.of(a, end), path.path());
    assertTrue(engine.isAlapShifted(x));
    assertEquals(8, path.pathFloat(x), 1e-9);
    assertEquals(net.start(0), engine.logic().start(x));
  }

  @Test void everyLinkTypeCanDrive() {
    Task a = net.task("A", 0, 10);
    Task ss = net.task("SS+2", 2, 5);
    Task ff = net.task("FF", 7, 3);
    Task sf = net.task("SF+4", 1, 3);
    Task lead = net.task("FS-3", 7, 6);
    net.link(a, ss, LinkType.SS, 2);
    net.link(a, ff, LinkType.FF, 0);
    net.link(a, sf, LinkType.SF, 4);
    net.link(a, lead, LinkType.FS, -3);
    trace();
    for (Task t : List.of(ss, ff, sf, lead)) {
      assertEquals(Driver.Kind.LINK, engine.logic().drivers(t).get(0).kind(), t.name);
    }
  }

  @Test void finishLinksNeverPushAStartBeforeTheProject() {
    Task a = net.task("A", 0, 2);
    Task b = net.task("B", 0, 5);
    net.link(a, b, LinkType.FF, 0);
    trace();
    // B diperpanjang 3 hari: start tetap di awal proyek, jadi finish-nya yang mundur.
    long[] finish = engine.simulate(b, 3 * 8 * Net.HOUR, false).finish();
    assertEquals(net.end(7), finish[b.index]);
  }

  @Test void percentageLagFollowsTheNewDuration() {
    Task a = net.task("A", 0, 10);
    Task b = net.task("B", 5, 5);
    net.schedule.link(a, b, LinkType.FS, 0, false, -50);
    trace();
    // A menjadi 20 hari, sehingga lead 50% menjadi 10 hari dan B mulai hari ke-10.
    long[] start = engine.simulate(a, 10 * 8 * Net.HOUR, false).start();
    assertEquals(net.start(10), start[b.index]);
  }

  @Test void linksOnSummaryTasksReachTheRightChildren() {
    Task s1 = net.task("S1", 0, 3);
    Task s2 = net.task("S2", 0, 5);
    Task q1 = net.task("Q1", 5, 2);
    Task q2 = net.task("Q2", 5, 6);
    Task end = net.milestone("Selesai", 10);
    Task s = net.summary("S", s1, s2);
    Task q = net.summary("Q", q1, q2);
    net.link(s, q);
    net.link(q, end);
    CriticalPath path = trace();
    assertEquals(List.of(s2, q2, end), path.path());
    assertEquals(2, path.pathFloat(s1), 1e-9);
    assertEquals(4, path.pathFloat(q1), 1e-9);
  }

  @Test void remainingWorkDrivesARunningTask() {
    Task a = net.task("A", 0, 12);
    Task b = net.task("B", 12, 2);
    net.link(a, b);
    // Sepuluh hari kerja, 40% selesai, sisanya 6 hari dilanjutkan pada hari ke-6.
    a.duration = 10 * 8 * Net.HOUR;
    net.running(a, 40, 6);
    CriticalPath path = trace();
    assertEquals(List.of(a, b), path.path());
    assertEquals(Driver.Kind.IN_PROGRESS, path.originKind(a));
    assertEquals(6, new DelayTest(engine, b).maxAcceleration(a), 1e-9, "hanya sisa pekerjaan yang bisa dipercepat");
  }

  @Test void outOfSequenceProgressReleasesTheLink() {
    Task a = net.task("A", 0, 10);
    Task b = net.task("B", 2, 12);
    net.link(a, b);
    net.running(b, 25, 5);
    CriticalPath path = trace();
    assertEquals(List.of(b), path.path());
    assertTrue(Double.isInfinite(path.pathFloat(a)));
  }

  @Test void completedWorkReleasesThePath() {
    Task a = net.task("A", 0, 5);
    Task b = net.task("B", 5, 5);
    net.link(a, b);
    net.complete(a);
    CriticalPath path = trace();
    assertEquals(List.of(b), path.path());
    assertTrue(path.isSoundOrigin(b));
  }

  @Test void levelingDelayStaysOnThePath() {
    Task a = net.task("A", 0, 1);
    Task b = net.task("B", 5, 2);
    // Senin 17.00 ditambah 4 hari kalender = Jumat 17.00, jadi mulai Senin berikutnya.
    b.levelingDelay = 4 * 86_400L;
    net.link(a, b);
    assertEquals(List.of(a, b), trace().path());
    assertTrue(engine.logic().drivers(b).stream().anyMatch(d -> d.kind() == Driver.Kind.LEVELING));
  }

  @Test void drivingLinkCrossesCalendars() {
    Task a = net.task("A", 0, 6);
    a.calendar = a.lagCalendar = net.everyDay;
    a.finish = net.end(4) + 86_400;
    Task b = net.task("B", 5, 2);
    net.link(a, b);
    net.slack(a, 1);
    assertEquals(List.of(a, b), trace().path(), "A selesai Sabtu dan menentukan B mulai Senin");
  }

  @Test void unlinkedTasksNeverReachTheTarget() {
    Task a = net.task("A", 0, 5);
    Task end = net.milestone("Selesai", 4);
    Task loose = net.task("Lepas", 0, 2);
    net.link(a, end);
    CriticalPath path = trace();
    assertEquals(end, path.target());
    assertTrue(Double.isInfinite(path.pathFloat(loose)));
    assertEquals(DelayTest.Stop.NO_SUCCESSOR, new DelayTest(engine, end).run(loose).blockers().get(0).reason());
  }

  @Test void loopsDoNotHangTheEngine() {
    Task a = net.task("A", 0, 2);
    Task b = net.task("B", 2, 2);
    net.link(a, b);
    net.link(b, a);
    Engine e = new Engine(net.schedule);
    assertEquals(1, e.cyclicTasks().size());
    assertEquals(2, new CriticalPath(e, b).path().size());
  }

  @Test void delayTestPassesOnAnUnbrokenChain() {
    Task a = net.task("A", 0, 5);
    Task b = net.task("B", 5, 5);
    net.link(a, b);
    trace();
    DelayTest.Outcome o = new DelayTest(engine, b).run(a);
    assertTrue(o.passed());
    assertEquals(600, o.targetShiftDays(), 1e-6);
  }

  @Test void negativeFloatIsTracedToItsDeadline() {
    Task a = net.task("A", 0, 10);
    Task b = net.task("B", 10, 5);
    b.deadline = net.end(11);
    net.link(a, b);
    trace();
    FloatCauses floats = new FloatCauses(engine);
    assertEquals(-3, floats.slack(a), 1e-9);
    assertEquals(b, floats.cause(a).task());
    assertEquals(FloatCauses.Kind.DEADLINE, floats.cause(a).kind());
  }
}

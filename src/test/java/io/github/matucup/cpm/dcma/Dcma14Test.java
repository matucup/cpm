package io.github.matucup.cpm.dcma;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.matucup.cpm.Net;
import io.github.matucup.cpm.dcma.Check.Status;
import io.github.matucup.cpm.engine.CriticalPath;
import io.github.matucup.cpm.engine.Engine;
import io.github.matucup.cpm.engine.FloatCauses;
import io.github.matucup.cpm.model.Constraint;
import io.github.matucup.cpm.model.LinkType;
import io.github.matucup.cpm.model.Task;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Setiap metrik diuji pada batasnya: tepat lulus dan mulai gagal. */
class Dcma14Test {
  private final Net net = new Net();

  private Check check(int number) {
    Engine engine = new Engine(net.schedule);
    CriticalPath path = new CriticalPath(engine, CriticalPath.projectCompletion(engine));
    return new Dcma14(engine, path, new FloatCauses(engine), net.schedule.statusDate).evaluate().get(number - 1);
  }

  /** Rantai FS sepanjang n task, masing-masing satu hari, ditutup milestone. */
  private List<Task> chain(int n) {
    List<Task> out = new ArrayList<>();
    for (int i = 0; i < n; i++) {
      Task t = net.task("T" + i, i, 1);
      if (i > 0) net.link(out.get(i - 1), t);
      out.add(t);
    }
    net.link(out.get(n - 1), net.milestone("Selesai", n - 1));
    return out;
  }

  private void assertCheck(int number, Status status, Integer count, Integer total) {
    Check c = check(number);
    assertEquals(status, c.status(), c.result());
    assertEquals(count, c.count());
    assertEquals(total, c.total());
  }

  @Test void logicAllowsOneStartAndOneFinish() {
    chain(20);
    assertCheck(1, Status.PASS, 0, 20);
  }

  @Test void logicFailsAboveFivePercent() {
    chain(19);
    net.task("Lepas", 3, 1);
    assertCheck(1, Status.PASS, 1, 20);
    net.task("Lepas juga", 3, 1);
    Check c = check(1);
    assertEquals(Status.FAIL, c.status());
    assertEquals(1, c.toFix());
    assertTrue(c.findings().get(0).fix().contains("Kandidat predecessor: ID 3 \"T2\""), c.findings().get(0).fix());
    assertTrue(c.findings().get(0).fix().contains("Kandidat successor: ID 5 \"T4\""), c.findings().get(0).fix());
  }

  @Test void suggestedLinksNeverCreateALoop() {
    Task a = net.task("A", 0, 2);
    Task b = net.task("B", 2, 2);
    Task c = net.task("C", 4, 2);
    net.link(a, b);
    net.link(b, c);
    // D menunggu A, lalu diikuti B; tetapi tidak punya predecessor. Usulan tidak boleh menunjuk penerusnya.
    Task d = net.task("D", 1, 1);
    net.link(d, b);
    String fix = check(1).findings().get(0).fix();
    assertFalse(fix.contains("\"B\"") || fix.contains("\"C\""), fix);
  }

  @Test void summariesMilestonesLoeAndInactiveAreNotCounted() {
    chain(5);
    net.task("LOE", 0, 5).loe = true;
    net.task("Nonaktif", 0, 5).active = false;
    net.summary("Ringkasan", net.task("Milik proyek lain", 0, 5));
    net.schedule.tasks.get(net.schedule.tasks.size() - 2).external = true;
    assertCheck(1, Status.PASS, 0, 5);
  }

  @Test void completedTasksLeaveTheIncompletePopulation() {
    List<Task> tasks = chain(4);
    net.complete(tasks.get(0));
    assertCheck(1, Status.PASS, 0, 3);
  }

  @Test void anyLeadFails() {
    Task a = net.task("A", 0, 10);
    Task b = net.task("B", 7, 5);
    net.link(a, b, LinkType.FS, -3);
    Check c = check(2);
    assertEquals(Status.FAIL, c.status());
    assertEquals("FS-3d dari ID 1 \"A\"", c.findings().get(0).issue());
    assertTrue(c.findings().get(0).fix().contains("hari ke-7"), c.findings().get(0).fix());
  }

  @Test void lagsAndLinkTypesAreCountedPerLink() {
    List<Task> tasks = chain(9);
    Task x = net.task("X", 3, 1);
    net.link(tasks.get(0), x, LinkType.SS, 3);
    // Sembilan link rantai (termasuk ke milestone) ditambah satu SS dengan lag.
    assertCheck(3, Status.FAIL, 1, 10);
    assertCheck(4, Status.PASS, 9, 10);
    net.link(tasks.get(2), x, LinkType.FF, 0);
    assertCheck(4, Status.FAIL, 9, 11);
    assertEquals(1, check(4).toFix());
  }

  @Test void onlyTheFourHardConstraintsCount() {
    List<Task> tasks = chain(8);
    Constraint[] all = {Constraint.MSO, Constraint.MFO, Constraint.SNLT, Constraint.FNLT, Constraint.SNET,
        Constraint.FNET, Constraint.ALAP, Constraint.ASAP};
    for (int i = 0; i < all.length; i++) {
      tasks.get(i).constraint = all[i];
      if (i < 6) tasks.get(i).constraintDate = i % 2 == 0 ? net.start(i) : net.end(i);
    }
    assertCheck(5, Status.FAIL, 4, 8);
  }

  @Test void floatLimitsAreExclusive() {
    List<Task> tasks = chain(3);
    net.slack(tasks.get(0), 44);
    net.slack(tasks.get(1), 44.1);
    net.slack(tasks.get(2), 0);
    assertCheck(6, Status.FAIL, 1, 3);
    assertCheck(7, Status.PASS, 0, 3);
    net.slack(tasks.get(2), -1);
    assertCheck(7, Status.FAIL, 1, 3);
  }

  @Test void highDurationPrefersTheBaseline() {
    Task a = net.task("A", 0, 45);
    Task b = net.task("B", 45, 44);
    net.link(a, b);
    assertCheck(8, Status.FAIL, 1, 2);
    net.baseline(a, 0, 30);
    assertCheck(8, Status.PASS, 0, 2);
  }

  @Test void datesAreComparedWithTheStatusDay() {
    Task done = net.task("Selesai", 0, 2);
    Task late = net.task("Terlambat", 2, 2);
    Task today = net.task("Hari ini", 5, 2);
    Task future = net.task("Realisasi besok", 6, 1);
    net.complete(done);
    net.complete(future);
    net.schedule.statusDate = net.end(5);
    Check c = check(9);
    assertEquals(2, c.count(), c.result());
    assertEquals(List.of("Terlambat", "Realisasi besok"),
        c.findings().stream().map(Check.Finding::task).toList());
    assertTrue(late.start < today.start);
  }

  @Test void resourcesAreOptionalButMustBeComplete() {
    List<Task> tasks = chain(3);
    assertEquals(Status.NA, check(10).status());
    tasks.get(0).resources = List.of("Tim A");
    tasks.get(1).cost = 100;
    assertCheck(10, Status.FAIL, 1, 3);
  }

  @Test void missedTasksIncludeThoseFinishedLate() {
    Task onTime = net.task("Tepat", 0, 2);
    Task finishedLate = net.task("Selesai terlambat", 0, 4);
    Task notDone = net.task("Belum", 0, 9);
    Task notDue = net.task("Belum waktunya", 0, 12);
    net.baseline(onTime, 0, 2);
    net.baseline(finishedLate, 0, 3);
    net.baseline(notDone, 0, 5);
    net.baseline(notDue, 0, 10);
    net.complete(onTime);
    net.complete(finishedLate);
    net.schedule.statusDate = net.end(4);
    assertCheck(11, Status.FAIL, 2, 3);
    // BEI hanya melihat selesai atau belum: 2 dari 3.
    Check bei = check(14);
    assertEquals("0,67", bei.value());
    assertEquals(1, bei.toFix());
  }

  @Test void earlyCompletionRaisesBei() {
    Task a = net.task("A", 0, 2);
    Task b = net.task("B", 0, 2);
    net.baseline(a, 0, 2);
    net.baseline(b, 0, 9);
    net.complete(a);
    net.complete(b);
    net.task("Sisa", 5, 1);
    net.schedule.statusDate = net.end(3);
    assertEquals("2,00", check(14).value());
  }

  @Test void baselineMetricsNeedABaseline() {
    chain(3);
    for (int n : new int[] {11, 13, 14}) {
      assertEquals(Status.NA, check(n).status());
      assertTrue(check(n).result().contains("baseline"));
    }
  }

  @Test void cpliUsesRemainingLengthAndFloatToBaseline() {
    Task a = net.task("A", 0, 100);
    Task end = net.milestone("Selesai", 99);
    net.link(a, end);
    net.baseline(end, 94, 0);
    // (100 - 5) / 100 = 0,95: tepat di batas.
    assertEquals("0,95", check(13).value());
    assertEquals(Status.PASS, check(13).status());
    net.baseline(end, 93, 0);
    assertEquals(Status.FAIL, check(13).status());
  }

  @Test void cpliAdmitsWhenTheFinishIsForced() {
    Task a = net.task("A", 0, 20);
    Task b = net.task("B", 10, 5);
    net.constrain(b, Constraint.MSO, net.start(10));
    net.link(a, b);
    net.baseline(b, 10, 5);
    Check c = check(13);
    assertEquals(Status.PASS, c.status());
    assertTrue(c.result().contains("CPLI sebenarnya 0,60"), c.result());
  }

  @Test void criticalPathTestStartsFromTheEarliestCriticalTask() {
    List<Task> tasks = chain(4);
    tasks.forEach(t -> net.slack(t, 0));
    Check c = check(12);
    assertEquals(Status.PASS, c.status());
    assertEquals(4, c.count());
    Task loose = net.task("Buntu", 0, 1);
    loose.id = 0;
    net.slack(loose, 0);
    loose.start -= Net.HOUR;
    assertEquals(4, check(12).count(), "task buntu tidak meneruskan penundaan");
    assertEquals(5, check(12).total());
  }

  @Test void finishedProjectsAreNotAssessed() {
    chain(3).forEach(net::complete);
    net.schedule.tasks.get(3).percentComplete = 100;
    for (int n : new int[] {1, 5, 6, 7, 8, 12, 13}) assertEquals(Status.NA, check(n).status(), "metrik " + n);
  }
}

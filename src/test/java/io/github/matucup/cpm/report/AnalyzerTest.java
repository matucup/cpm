package io.github.matucup.cpm.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.matucup.cpm.Net;
import io.github.matucup.cpm.dcma.Options;
import io.github.matucup.cpm.io.ScheduleException;
import io.github.matucup.cpm.model.Constraint;
import io.github.matucup.cpm.model.LinkType;
import io.github.matucup.cpm.model.Task;
import io.github.matucup.cpm.model.Times;
import java.util.List;
import org.junit.jupiter.api.Test;

class AnalyzerTest {
  private final Net net = new Net();

  private Report run() throws ScheduleException {
    return Analyzer.run(net.schedule, Options.DEFAULT);
  }

  private static List<String> details(Report r, String key) {
    return r.extras().stream().filter(e -> e.key().equals(key)).flatMap(e -> e.items().stream())
        .map(i -> i.task() + ": " + i.detail()).toList();
  }

  @Test void aScheduleThatWasNotRecalculatedIsReported() throws Exception {
    Task a = net.task("A", 0, 10);
    Task early = net.task("Terlalu awal", 5, 2);
    Task late = net.task("Terlalu lambat", 14, 2);
    net.link(a, early);
    net.link(a, late);
    assertEquals(List.of("Terlalu awal: Mulai 12 Jan 2026, 5 hari sebelum tuntutan logikanya",
        "Terlalu lambat: Mulai 23 Jan 2026, 4 hari setelah tuntutan logikanya"), details(run(), "unexplained"));
    assertEquals(new Report.Accuracy(1, 3), run().path().accuracy());
  }

  @Test void agreementWithMicrosoftProjectIsSaidPlainly() throws Exception {
    Task a = net.task("A", 0, 5);
    Task b = net.task("B", 5, 5);
    net.link(a, b);
    net.slack(a, 0);
    net.slack(b, 0);
    Report.Path p = run().path();
    assertTrue(p.falseCritical().isEmpty() && p.hidden().isEmpty());
    assertTrue(p.headline().endsWith("Sama persis dengan yang ditandai kritis oleh MS Project."), p.headline());
    assertEquals(0, p.hiddenDays());
  }

  @Test void missingSlackIsNotReadAsNotCritical() throws Exception {
    net.link(net.task("A", 0, 5), net.task("B", 5, 5));
    Report.Path p = run().path();
    assertTrue(p.hidden().isEmpty());
    assertTrue(p.headline().contains("tidak menyimpan slack"), p.headline());
  }

  @Test void aBrokenPathShowsTheNearestChain() throws Exception {
    Task a = net.task("A", 0, 3);
    Task b = net.task("B", 3, 4);
    Task c = net.task("C", 20, 5);
    net.constrain(c, Constraint.SNET, net.start(20));
    net.link(a, b);
    net.link(b, c);
    Report.Path p = run().path();
    assertFalse(p.continuous());
    assertEquals(List.of("A", "B"), p.bridge().stream().map(Report.Row::task).toList());
    assertEquals(13, p.bridge().get(1).room(), "jarak B ke titik putus");
    assertTrue(p.insights().get(0).contains("Selama 20 hari sebelum itu"), p.insights().get(0));
    assertEquals("Sambungkan critical path yang terputus", run().actions().get(0).title());
  }

  @Test void statusDateFallsBackToTheLastSave() throws Exception {
    net.task("A", 0, 5);
    net.schedule.statusDate = Times.NONE;
    net.schedule.lastSaved = net.start(3);
    Report r = run();
    assertEquals("saved", r.project().statusSource());
    assertEquals(Net.day(3).toString(), r.project().statusDate());
    assertTrue(r.notes().get(0).contains("tanggal file terakhir disimpan"));
    assertTrue(r.notes().get(1).contains("Belum ada progres"));
  }

  @Test void extrasExplainWeakLogic() throws Exception {
    Task a = net.task("A", 0, 10);
    Task b = net.task("B", 2, 8);
    Task c = net.task("C", 3, 9);
    net.link(a, b, LinkType.SS, 2);
    net.link(a, c);
    net.running(c, 10, 4);
    Report r = run();
    assertEquals(List.of("C: Menunggu ID 1 \"A\" yang baru 0%"), details(r, "sequence"));
    assertTrue(details(r, "unconnected").stream().anyMatch(d -> d.startsWith("B: Tidak punya successor")));
  }

  @Test void unknownTargetIsRejected() {
    net.task("A", 0, 5);
    assertThrows(ScheduleException.class, () -> Analyzer.run(net.schedule, new Options(null, 999, 10)));
  }
}

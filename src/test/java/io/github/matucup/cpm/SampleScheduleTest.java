package io.github.matucup.cpm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.matucup.cpm.dcma.Check;
import io.github.matucup.cpm.dcma.Check.Status;
import io.github.matucup.cpm.dcma.Options;
import io.github.matucup.cpm.io.ScheduleReader;
import io.github.matucup.cpm.model.Schedule;
import io.github.matucup.cpm.report.Analyzer;
import io.github.matucup.cpm.report.Report;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Jadwal contoh punya cacat yang ditanam; setiap cacat harus ditemukan, tidak lebih dan tidak kurang. */
class SampleScheduleTest {
  private static Report report(Options options) throws Exception {
    Schedule s = ScheduleReader.read(SampleSchedule.xml(), "contoh.xml");
    return Analyzer.run(s, options);
  }

  @Test void bundledFileIsUpToDate() throws Exception {
    if (Boolean.getBoolean("tulis.contoh")) SampleSchedule.write();
    assertEquals(new String(SampleSchedule.xml(), StandardCharsets.UTF_8),
        Files.readString(SampleSchedule.RESOURCE), "Jalankan mvn test -Dtest=SampleScheduleTest -Dtulis.contoh=true");
  }

  private static List<Integer> ids(Report r, int metric) {
    return r.checks().get(metric - 1).findings().stream().filter(Check.Finding::counted)
        .map(Check.Finding::id).sorted().toList();
  }

  @Test void findsEveryPlantedDefect() throws Exception {
    Report r = report(Options.DEFAULT);
    assertEquals("file", r.project().statusSource());
    assertEquals(List.of(21, 28, 29, 49), ids(r, 1), "logika hilang");
    assertEquals(List.of(26), ids(r, 2), "lead");
    assertEquals(List.of(27, 36), ids(r, 3), "lag");
    assertEquals(List.of(36), ids(r, 4), "selain FS");
    assertEquals(List.of(41), ids(r, 5), "hard constraint");
    assertEquals(List.of(14, 18), ids(r, 8), "durasi panjang");
    assertEquals(List.of(49), ids(r, 10), "tanpa resource");
    assertEquals(Status.FAIL, r.checks().get(11).status(), "uji 600 hari ditahan Must Start On");
    assertEquals("0,69", r.checks().get(13).value(), "11 dari 16");
    assertTrue(r.checks().get(6).advice().get(0).contains("Deadline 22 Jan 2027 pada ID 43"));
  }

  @Test void missingLinkIsRecovered() throws Exception {
    Check.Finding f = report(Options.DEFAULT).checks().get(0).findings().get(0);
    assertEquals(21, f.id());
    assertTrue(f.fix().contains("ID 35 \"Instalasi panel proteksi dan kontrol\""),
        "link yang dihapus dari contoh harus diusulkan kembali: " + f.fix());
  }

  @Test void showsTheRealCriticalPathBehindTheConstraint() throws Exception {
    Report.Path p = report(Options.DEFAULT).path();
    assertEquals(46, p.target().id());
    assertEquals(List.of(18, 19, 33, 34, 39, 40, 41, 42, 44, 43, 45, 46), p.rows().stream().map(Report.Row::id).toList());
    assertEquals("2027-02-19", p.target().finish());
    assertEquals("2027-05-05", p.logicFinish());
    assertEquals(53, p.hiddenDays());
    assertTrue(p.continuous());
    assertTrue(p.falseCritical().stream().anyMatch(m -> m.id() == 36 && m.reason().startsWith("As Late As Possible")));
    assertEquals(List.of(44, 45, 46), p.hidden().stream().map(Report.Mismatch::id).toList());
  }

  @Test void targetCanBeAnyMilestone() throws Exception {
    Schedule s = ScheduleReader.read(SampleSchedule.xml(), "contoh.xml");
    int energize = s.tasks.stream().filter(t -> t.id == 43).findFirst().orElseThrow().uid;
    Report.Path p = Analyzer.run(s, new Options(null, energize, 10)).path();
    assertEquals(43, p.target().id());
    assertTrue(p.rows().stream().noneMatch(row -> row.id() == 44 || row.id() == 45));
  }

  @Test void typingTheSameStatusDateChangesNothing() throws Exception {
    Report typed = report(new Options(SampleSchedule.STATUS, null, 10));
    assertEquals(report(Options.DEFAULT).checks(), typed.checks());
  }

  @Test void statusDateCanBeOverridden() throws Exception {
    Report r = report(new Options(Net.MONDAY, null, 10));
    assertEquals("override", r.project().statusSource());
    assertEquals(Status.NA, r.checks().get(13).status(), "belum ada yang jatuh tempo");
  }
}

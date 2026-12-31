package io.github.matucup.cpm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.matucup.cpm.dcma.Options;
import io.github.matucup.cpm.engine.CriticalPath;
import io.github.matucup.cpm.engine.Engine;
import io.github.matucup.cpm.engine.FloatCauses;
import io.github.matucup.cpm.io.ScheduleException;
import io.github.matucup.cpm.io.ScheduleReader;
import io.github.matucup.cpm.model.LinkType;
import io.github.matucup.cpm.model.Schedule;
import io.github.matucup.cpm.model.Task;
import io.github.matucup.cpm.model.Times;
import io.github.matucup.cpm.report.Analyzer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mpxj.Duration;
import org.mpxj.ProjectFile;
import org.mpxj.TaskType;
import org.mpxj.TimeUnit;
import org.mpxj.cpm.MicrosoftScheduler;
import org.mpxj.mpp.MPPReader;

/**
 * Membandingkan mesin CPM dengan ratusan file .mpp yang benar-benar disimpan Microsoft Project 98 sampai
 * 2019. Tanggal di file itu adalah kunci jawabannya.
 *
 * <p>File diambil dari repositori publik oleh {@code scripts/ambil-korpus.sh}; tidak disimpan di repo ini.
 */
@EnabledIfEnvironmentVariable(named = "MPP_CORPUS", matches = ".+")
class MppCorpusTest {
  /** Rusak, kosong, atau terkunci password sejak dari sumbernya. */
  private static final List<String> UNREADABLE = List.of("/Cyclic structure.mpp", "/PasswordProtected.mpp",
      "/bothpassword9.mpp", "/readpassword9.mpp", "/password-protected-mpp9.mpp", "/headertest8.mpp",
      "/HandleExceptions/project.mpp");

  private record Sample(String name, byte[] data, Schedule schedule, Engine engine) {}

  private static final List<Sample> SAMPLES = new ArrayList<>();
  private static final List<String> REJECTED = new ArrayList<>();

  @BeforeAll static void load() throws IOException {
    Set<String> seen = new HashSet<>();
    try (Stream<Path> files = Files.walk(Path.of(System.getenv("MPP_CORPUS")))) {
      for (Path p : files.filter(f -> f.toString().toLowerCase().endsWith(".mpp"))
          .sorted(Comparator.comparing(Path::toString)).toList()) {
        byte[] data = Files.readAllBytes(p);
        if (data.length == 0 || !seen.add(data.length + ":" + Arrays.hashCode(data))) continue;
        String name = p.getFileName().toString();
        try {
          Schedule s = ScheduleReader.read(data, name);
          SAMPLES.add(new Sample(name, data, s, new Engine(s)));
        } catch (ScheduleException e) {
          REJECTED.add(p.toString().replace('\\', '/'));
        }
      }
    }
  }

  private static Sample sample(String name) {
    return SAMPLES.stream().filter(s -> s.name.equals(name)).findFirst().orElseThrow();
  }

  @Test void readsTheWholeCorpus() {
    assertTrue(SAMPLES.size() > 700, "hanya " + SAMPLES.size() + " file terbaca");
    assertEquals(List.of(), REJECTED.stream().filter(n -> UNREADABLE.stream().noneMatch(n::endsWith)).toList());
  }

  @Test void recalculatedStartsMatchMicrosoftProject() {
    int compared = 0;
    List<String> wrong = new ArrayList<>();
    for (Sample s : SAMPLES) {
      for (Task t : s.schedule.tasks) {
        if (!t.inNetwork() || t.preds.isEmpty() || t.manual || t.external || t.isComplete()) continue;
        compared++;
        if (!s.engine.isMatched(t)) wrong.add(s.name + ": " + t);
      }
    }
    System.out.println("Tanggal mulai yang dibandingkan dengan MS Project: " + compared + ", berbeda: " + wrong.size());
    assertTrue(compared > 1000, "hanya " + compared);
    assertEquals(List.of(), wrong);
  }

  @Test void totalSlackMatchesMicrosoftProject() {
    int compared = 0;
    int same = 0;
    for (Sample s : SAMPLES) {
      FloatCauses floats = new FloatCauses(s.engine);
      for (Task t : s.schedule.tasks) {
        if (!t.inNetwork() || t.preds.isEmpty() && t.succs.isEmpty() || t.isStarted() || t.manual
            || t.totalSlackDays == null) {
          continue;
        }
        compared++;
        if (Math.abs(t.totalSlackDays - floats.slack(t)) < 0.02) same++;
      }
    }
    System.out.println("Total slack yang sama dengan MS Project: " + same + " dari " + compared);
    assertTrue(same >= 0.97 * compared, same + " dari " + compared);
  }

  /** Jadwal bersih: jalur hasil penelusuran harus sama persis dengan flag Critical. */
  @Test void cleanSchedulesAgreeWithTheCriticalFlag() {
    for (String name : List.of("Residential Construction.mpp", "Software Development Plan.mpp", "CustomerFeedback.mpp",
        "NewProductDev.mpp", "ExtractEmbeddedObjects.mpp")) {
      Sample s = sample(name);
      CriticalPath path = new CriticalPath(s.engine, CriticalPath.projectCompletion(s.engine));
      List<Task> flagged = s.schedule.tasks.stream()
          .filter(t -> t.inNetwork() && !t.isComplete() && t.critical).toList();
      assertTrue(flagged.size() > 15, name);
      assertEquals(new HashSet<>(flagged), new HashSet<>(path.path()), name);
    }
  }

  @Test void danglingTasksAreNotMistakenForTheCriticalPath() throws Exception {
    var path = Analyzer.run(sample("Homemoveplan.mpp").schedule, Options.DEFAULT).path();
    assertEquals(171, path.target().id());
    assertEquals(33, path.rows().size());
    assertEquals(List.of(167, 168, 169), path.falseCritical().stream().map(m -> m.id()).toList());
  }

  /**
   * Simulasi penundaan dibandingkan dengan penjadwal milik MPXJ, implementasi yang sepenuhnya terpisah.
   *
   * <p>Successor link SF dikecualikan. Bila durasinya bertambah, mulainya terdorong ke sebelum awal proyek:
   * MPXJ membiarkannya, mesin ini menahannya di awal proyek, dan tidak ada file MS Project yang memuat kasus
   * itu untuk memastikan mana yang benar.
   */
  @Test void simulatedDelaysMatchAnIndependentScheduler() throws Exception {
    Random random = new Random(7);
    int compared = 0;
    List<String> different = new ArrayList<>();
    for (Sample s : SAMPLES) {
      if (s.schedule.links.size() < 4 || !isComparable(s)) continue;
      List<Task> tasks = s.schedule.tasks.stream().filter(t -> t.inNetwork() && !t.milestone).toList();
      for (int i = 0; i < Math.min(6, tasks.size()); i++) {
        Task t = tasks.get(random.nextInt(tasks.size()));
        int days = i % 2 == 0 ? 600 : 1 + random.nextInt(30);
        ProjectFile other = reschedule(s, t.uid, days);
        long[] mine = s.engine.simulate(t, days * s.schedule.daySeconds, false).finish();
        for (Task q : s.schedule.tasks) {
          if (!q.inNetwork() || q.preds.stream().anyMatch(l -> l.type == LinkType.SF)) continue;
          compared++;
          long theirs = Times.of(other.getTaskByUniqueID(q.uid).getEarlyFinish());
          if (Math.abs(s.schedule.calendar.work(mine[q.index], theirs)) > 600) {
            different.add(s.name + ": " + t + " +" + days + " hari menggeser " + q + " ke " + Times.iso(mine[q.index])
                + ", menurut MPXJ " + Times.iso(theirs));
          }
        }
      }
    }
    System.out.println("Tanggal hasil simulasi yang dibandingkan dengan penjadwal MPXJ: " + compared + ", berbeda: "
        + different.size());
    assertTrue(compared > 3000, "hanya " + compared);
    assertEquals(List.of(), different);
  }

  /** Hanya jadwal yang bisa direproduksi penjadwal MPXJ sebelum diubah. */
  private static boolean isComparable(Sample s) throws Exception {
    for (Task t : s.schedule.tasks) {
      if (t.inNetwork() && (t.isStarted() || t.manual || t.external || t.elapsed || t.levelingDelay > 0)) return false;
    }
    ProjectFile same = reschedule(s, null, 0);
    return s.schedule.tasks.stream().filter(Task::inNetwork).allMatch(t -> Math.abs(s.schedule.calendar.work(t.finish,
        Times.of(same.getTaskByUniqueID(t.uid).getEarlyFinish()))) <= 600);
  }

  private static ProjectFile reschedule(Sample s, Integer uid, int extraDays) throws Exception {
    ProjectFile f = new MPPReader().read(new ByteArrayInputStream(s.data));
    f.getTasks().forEach(t -> t.setType(TaskType.FIXED_DURATION));
    if (uid != null) {
      var t = f.getTaskByUniqueID(uid);
      double days = t.getDuration().convertUnits(TimeUnit.DAYS, f.getProjectProperties()).getDuration() + extraDays;
      t.setDuration(Duration.getInstance(days, TimeUnit.DAYS));
      t.setRemainingDuration(Duration.getInstance(days, TimeUnit.DAYS));
    }
    new MicrosoftScheduler().schedule(f, f.getProjectProperties().getStartDate());
    return f;
  }

  @Test void everyFileCanBeEvaluated() throws Exception {
    for (Sample s : SAMPLES) {
      assertEquals(14, Analyzer.run(s.schedule, Options.DEFAULT).checks().size(), s.name);
    }
  }
}

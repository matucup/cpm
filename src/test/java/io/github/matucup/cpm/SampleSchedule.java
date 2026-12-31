package io.github.matucup.cpm;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import org.mpxj.ConstraintType;
import org.mpxj.Duration;
import org.mpxj.ProjectCalendar;
import org.mpxj.ProjectFile;
import org.mpxj.ProjectProperties;
import org.mpxj.Relation;
import org.mpxj.RelationType;
import org.mpxj.Resource;
import org.mpxj.ResourceAssignment;
import org.mpxj.Task;
import org.mpxj.TaskMode;
import org.mpxj.TaskType;
import org.mpxj.TimeUnit;
import org.mpxj.cpm.CpmException;
import org.mpxj.cpm.MicrosoftScheduler;
import org.mpxj.mspdi.MSPDIWriter;

/**
 * Pembuat jadwal contoh: pembangunan gardu induk 150 kV (fiktif) dengan cacat yang sengaja ditanam.
 *
 * <p>Tanggalnya dihitung oleh penjadwal milik MPXJ, bukan oleh mesin aplikasi ini, sehingga pengujian
 * membandingkan dua implementasi yang berbeda. Untuk menulis ulang file contoh, jalankan
 * {@code mvn test -Dtest=SampleScheduleTest -Dtulis.contoh=true}.
 */
public final class SampleSchedule {
  public static final Path RESOURCE = Path.of("src/main/resources/contoh/gardu-induk-150kv.xml");
  static final LocalDate STATUS = LocalDate.of(2026, 7, 31);

  private final ProjectFile file = new ProjectFile();
  private final Map<Integer, Task> tasks = new LinkedHashMap<>();
  private final Map<String, Resource> resources = new LinkedHashMap<>();
  private Task summary;

  /** Jadwal contoh dalam bentuk MSPDI, sama seperti hasil Save As XML dari MS Project. */
  public static byte[] xml() {
    try {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      new MSPDIWriter().write(new SampleSchedule().build(), out);
      // Tanggal pembuatan file dibuang supaya hasilnya selalu sama.
      return out.toString(StandardCharsets.UTF_8).replaceAll("\\s*<(CurrentDate|GUID|LastSaved)>[^<]*</\\1>", "")
          .getBytes(StandardCharsets.UTF_8);
    } catch (IOException | CpmException e) {
      throw new IllegalStateException(e);
    }
  }

  static void write() throws IOException {
    Files.createDirectories(RESOURCE.getParent());
    Files.write(RESOURCE, xml());
  }

  private ProjectFile build() throws CpmException {
    ProjectProperties p = file.getProjectProperties();
    p.setProjectTitle("Pembangunan Gardu Induk 150 kV (contoh)");
    p.setStartDate(LocalDateTime.of(2026, 1, 5, 8, 0));
    p.setHonorConstraints(true);
    ProjectCalendar calendar = file.addDefaultBaseCalendar();
    file.setDefaultCalendar(calendar);
    for (LocalDate d : new LocalDate[] {LocalDate.of(2026, 5, 1), LocalDate.of(2026, 6, 1),
        LocalDate.of(2026, 8, 17), LocalDate.of(2026, 12, 25), LocalDate.of(2027, 1, 1)}) {
      calendar.addCalendarException(d);
    }

    plan();
    schedule();
    for (Task t : file.getTasks()) {
      // Task yang ditambahkan setelah kontrak tidak punya baseline.
      if (t.getName().startsWith("Tambah daya")) continue;
      t.setBaselineStart(t.getStart());
      t.setBaselineFinish(t.getFinish());
      t.setBaselineDuration(t.getDuration());
    }

    progress();
    defects();
    schedule();
    p.setStatusDate(STATUS.atTime(17, 0));
    return file;
  }

  // ---------------------------------------------------------------- rencana awal

  private void plan() {
    group("Persiapan");
    milestone(2, "Kontrak efektif");
    task(3, "Mobilisasi dan kantor lapangan", 15, "Sipil", "2");
    task(4, "Survei topografi dan penyelidikan tanah", 20, "Sipil", "3");
    task(5, "Perizinan bangunan", 60, "Manajemen", "2");
    group("Engineering");
    task(7, "Basic design", 20, "Engineering", "4");
    task(8, "Persetujuan basic design", 10, "Manajemen", "7");
    task(9, "Detail design sipil", 25, "Engineering", "8");
    task(10, "Detail design elektrikal", 30, "Engineering", "8");
    task(11, "Persetujuan gambar elektrikal", 10, "Manajemen", "10");
    group("Pengadaan");
    task(13, "PO trafo daya 60 MVA", 5, "Pengadaan", "8");
    task(14, "Fabrikasi trafo daya", 130, "Pengadaan", "13");
    task(15, "Factory acceptance test trafo", 5, "Elektrikal", "14");
    task(16, "Pengiriman trafo ke site", 25, "Pengadaan", "15");
    task(17, "PO switchgear 150 kV", 5, "Pengadaan", "11");
    task(18, "Fabrikasi switchgear 150 kV", 95, "Pengadaan", "17");
    task(19, "Pengiriman switchgear ke site", 15, "Pengadaan", "18");
    task(20, "Pengadaan kabel dan aksesori", 40, "Pengadaan", "11");
    task(21, "Pengadaan panel proteksi dan kontrol", 40, "Pengadaan", "11");
    group("Pekerjaan sipil");
    task(23, "Pembersihan dan pematangan lahan", 20, "Sipil", "3");
    task(24, "Pondasi trafo", 25, "Sipil", "9", "23", "5");
    task(25, "Struktur gedung kontrol", 40, "Sipil", "9", "5");
    task(26, "Finishing gedung kontrol", 30, "Sipil", "25");
    task(27, "Pondasi gantry dan peralatan", 30, "Sipil", "24");
    task(28, "Jalan dan drainase", 40, "Sipil", "24");
    task(29, "Pagar dan pos jaga", 20, "Sipil", "28");
    group("Instalasi");
    task(31, "Erection steel structure", 20, "Elektrikal", "27");
    task(32, "Instalasi trafo daya", 15, "Elektrikal", "16", "24");
    task(33, "Instalasi switchgear", 25, "Elektrikal", "19", "26", "31");
    task(34, "Penarikan kabel daya dan kontrol", 25, "Elektrikal", "33", "20");
    task(35, "Instalasi panel proteksi dan kontrol", 15, "Elektrikal", "26", "21");
    task(36, "Sistem pentanahan", 20, "Elektrikal", "27");
    group("Pengujian dan komisioning");
    task(38, "Site acceptance test trafo", 10, "Elektrikal", "32");
    task(39, "Site acceptance test switchgear", 10, "Elektrikal", "34", "36");
    task(40, "Uji proteksi dan SCADA", 15, "Elektrikal", "39", "35");
    task(41, "Komisioning sistem", 10, "Elektrikal", "40", "38");
    task(42, "Penerbitan sertifikat laik operasi", 10, "Manajemen", "41");
    milestone(43, "Energize", "42");
    task(44, "As-built drawing dan manual O&M", 20, "Engineering", "41");
    task(45, "Demobilisasi", 10, "Sipil", "43");
    milestone(46, "Serah terima pertama", "44", "45", "29");
    group("Manajemen");
    task(48, "Manajemen proyek (LOE)", 300, "Manajemen", "2");
    task(49, "Tambah daya pemakaian sendiri", 10, null, "26");
  }

  // ---------------------------------------------------------------- realisasi sampai status date

  private void progress() {
    done(2, "2026-01-05", "2026-01-05");
    done(3, "2026-01-05", "2026-01-23");
    done(4, "2026-01-26", "2026-02-20");
    done(5, "2026-01-05", "2026-04-10");
    done(7, "2026-02-23", "2026-03-20");
    done(8, "2026-03-23", "2026-04-17");
    done(9, "2026-04-20", "2026-05-22");
    done(10, "2026-04-20", "2026-06-05");
    done(11, "2026-06-08", "2026-06-26");
    done(13, "2026-04-20", "2026-04-24");
    done(17, "2026-06-29", "2026-07-03");
    done(23, "2026-01-26", "2026-02-20");
    running(14, "2026-04-27", 50);
    running(18, "2026-07-06", 20);
    running(24, "2026-06-02", 90);
    running(25, "2026-06-02", 60);
    running(48, "2026-01-06", 48);
  }

  // ---------------------------------------------------------------- cacat yang ditanam

  private void defects() {
    // Lag dan lead.
    relink(27, 24, RelationType.FINISH_START, 14);
    relink(26, 25, RelationType.FINISH_START, -10);
    relink(36, 27, RelationType.START_START, 5);
    // Logika hilang.
    unlink(35, 21);
    unlink(46, 29);
    unlink(28, 24);
    // Tanggal mulai diketik, sehingga muncul constraint lunak tanpa predecessor.
    constrain(28, ConstraintType.START_NO_EARLIER_THAN, "2026-07-20");
    // Hard constraint yang menyembunyikan keterlambatan komisioning.
    constrain(41, ConstraintType.MUST_START_ON, "2027-01-11");
    // Dijadwalkan selambat mungkin sehingga tampak kritis.
    constrain(36, ConstraintType.AS_LATE_AS_POSSIBLE, null);
    // Task manual.
    Task manual = tasks.get(42);
    manual.setTaskMode(TaskMode.MANUALLY_SCHEDULED);
    manual.setStart(LocalDateTime.of(2027, 1, 25, 8, 0));
    manual.setFinish(LocalDateTime.of(2027, 2, 5, 17, 0));
    // Batas kontrak.
    tasks.get(43).setDeadline(LocalDateTime.of(2027, 1, 22, 17, 0));
  }

  // ---------------------------------------------------------------- pembantu

  private void group(String name) {
    summary = file.addTask();
    summary.setName(name);
  }

  private Task milestone(int id, String name, String... preds) {
    return task(id, name, 0, null, preds);
  }

  private Task task(int id, String name, int days, String resource, String... preds) {
    Task t = summary.addTask();
    if (t.getID() != id) throw new IllegalStateException(name + " mendapat ID " + t.getID());
    t.setName(name);
    t.setType(TaskType.FIXED_DURATION);
    t.setTaskMode(TaskMode.AUTO_SCHEDULED);
    t.setConstraintType(ConstraintType.AS_SOON_AS_POSSIBLE);
    t.setDuration(days(days));
    t.setActualDuration(days(0));
    t.setRemainingDuration(days(days));
    t.setPercentageComplete(0);
    t.setMilestone(days == 0);
    if (resource != null) {
      Resource r = resources.computeIfAbsent(resource, n -> {
        Resource created = file.addResource();
        created.setName(n);
        return created;
      });
      ResourceAssignment a = t.addResourceAssignment(r);
      a.setUnits(100);
      a.setWork(Duration.getInstance(days * 8, TimeUnit.HOURS));
    }
    tasks.put(id, t);
    for (String p : preds) link(t, tasks.get(Integer.parseInt(p)), RelationType.FINISH_START, 0);
    return t;
  }

  private static void link(Task succ, Task pred, RelationType type, int lag) {
    succ.addPredecessor(new Relation.Builder().predecessorTask(pred).type(type).lag(days(lag)));
  }

  private void unlink(int succ, int pred) {
    Task s = tasks.get(succ);
    s.getPredecessors().stream().filter(r -> r.getPredecessorTask() == tasks.get(pred)).toList()
        .forEach(r -> file.getRelations().remove(r));
  }

  private void relink(int succ, int pred, RelationType type, int lag) {
    unlink(succ, pred);
    link(tasks.get(succ), tasks.get(pred), type, lag);
  }

  private void constrain(int id, ConstraintType type, String date) {
    tasks.get(id).setConstraintType(type);
    if (date != null) tasks.get(id).setConstraintDate(LocalDate.parse(date).atTime(8, 0));
  }

  private void done(int id, String start, String finish) {
    Task t = tasks.get(id);
    t.setActualStart(LocalDate.parse(start).atTime(8, 0));
    t.setActualFinish(LocalDate.parse(finish).atTime(t.getMilestone() ? 8 : 17, 0));
    Duration d = file.getDefaultCalendar().getWork(t.getActualStart(), t.getActualFinish(), TimeUnit.DAYS);
    t.setDuration(d);
    t.setActualDuration(d);
    t.setRemainingDuration(days(0));
    t.setPercentageComplete(100);
  }

  private void running(int id, String start, int percent) {
    Task t = tasks.get(id);
    double d = t.getDuration().getDuration();
    t.setActualStart(LocalDate.parse(start).atTime(8, 0));
    t.setPercentageComplete(percent);
    t.setActualDuration(Duration.getInstance(d * percent / 100, TimeUnit.DAYS));
    t.setRemainingDuration(Duration.getInstance(d - d * percent / 100, TimeUnit.DAYS));
    LocalDateTime stop = file.getDefaultCalendar().getDate(t.getActualStart(), t.getActualDuration());
    t.setStop(stop);
    t.setResume(file.getDefaultCalendar().getNextWorkStart(stop));
  }

  private void schedule() throws CpmException {
    new MicrosoftScheduler().schedule(file, LocalDateTime.of(2026, 1, 5, 8, 0));
  }

  private static Duration days(double d) {
    return Duration.getInstance(d, TimeUnit.DAYS);
  }
}

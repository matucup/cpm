package io.github.matucup.cpm.report;

import static io.github.matucup.cpm.dcma.Text.date;
import static io.github.matucup.cpm.dcma.Text.days;
import static io.github.matucup.cpm.dcma.Text.num;
import static io.github.matucup.cpm.dcma.Text.percent;
import static io.github.matucup.cpm.dcma.Text.ref;

import io.github.matucup.cpm.dcma.Check;
import io.github.matucup.cpm.dcma.Dcma14;
import io.github.matucup.cpm.dcma.Options;
import io.github.matucup.cpm.engine.CriticalPath;
import io.github.matucup.cpm.engine.DelayTest;
import io.github.matucup.cpm.engine.Driver;
import io.github.matucup.cpm.engine.Engine;
import io.github.matucup.cpm.engine.FloatCauses;
import io.github.matucup.cpm.io.ScheduleException;
import io.github.matucup.cpm.model.Constraint;
import io.github.matucup.cpm.model.Link;
import io.github.matucup.cpm.model.LinkType;
import io.github.matucup.cpm.model.Schedule;
import io.github.matucup.cpm.model.Task;
import io.github.matucup.cpm.model.Times;
import io.github.matucup.cpm.report.Report.Accuracy;
import io.github.matucup.cpm.report.Report.Extra;
import io.github.matucup.cpm.report.Report.Item;
import io.github.matucup.cpm.report.Report.Mismatch;
import io.github.matucup.cpm.report.Report.Row;
import io.github.matucup.cpm.report.Report.Target;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** Menjalankan seluruh evaluasi atas satu jadwal. */
public final class Analyzer {
  /** Batas simulasi percepatan supaya jadwal raksasa tetap cepat. */
  private static final int MAX_GAIN_ROWS = 400;

  private final Schedule schedule;
  private final Options options;
  private final Engine engine;
  /** Jadwal menurut logika, dasar critical path. */
  private final Engine.View logic;
  private final CriticalPath path;
  private final FloatCauses floats;
  private final Dcma14 dcma;
  private final Task target;
  private final List<String> notes = new ArrayList<>();
  private long status;
  private String statusSource;
  /** Awal sisa pekerjaan: status date, atau awal proyek bila belum ada progres sama sekali. */
  private long now;

  private Analyzer(Schedule schedule, Options options) throws ScheduleException {
    this.schedule = schedule;
    this.options = options;
    this.engine = new Engine(schedule);
    this.logic = engine.logic();
    this.target = chooseTarget();
    this.path = new CriticalPath(engine, target);
    this.floats = new FloatCauses(engine);
    resolveStatusDate();
    boolean running = schedule.tasks.stream().anyMatch(Task::isStarted);
    this.now = running ? Math.max(status, schedule.start) : schedule.start;
    this.dcma = new Dcma14(engine, path, floats, status);
    notes.addAll(schedule.notes);
  }

  public static Report run(Schedule schedule, Options options) throws ScheduleException {
    return new Analyzer(schedule, options).report();
  }

  private Task chooseTarget() throws ScheduleException {
    if (options.targetUid() == null) return CriticalPath.projectCompletion(engine);
    Task t = schedule.byUid(options.targetUid());
    if (t == null || !t.inNetwork()) {
      throw new ScheduleException("Task target tidak ditemukan di jadwal ini.");
    }
    return t;
  }

  private void resolveStatusDate() {
    if (options.statusDate() != null) {
      // Seperti di MS Project, status date berlaku sampai akhir hari itu.
      status = Times.of(options.statusDate()) + Times.DAY - 1;
      statusSource = "override";
    } else if (Times.has(schedule.statusDate)) {
      status = schedule.statusDate;
      statusSource = "file";
    } else if (Times.has(schedule.lastSaved)) {
      status = schedule.lastSaved;
      statusSource = "saved";
      notes.add("Status date tidak diisi di file, jadi dipakai tanggal file terakhir disimpan (" + date(status)
          + "). Metrik 9, 11, 13, dan 14 bergantung pada tanggal ini; ganti bila tidak sesuai.");
    } else {
      status = Times.of(LocalDate.now()) + Times.DAY - 1;
      statusSource = "today";
      notes.add("Status date tidak diisi di file, jadi dipakai tanggal hari ini. Metrik 9, 11, 13, dan 14 "
          + "bergantung pada tanggal ini; ganti bila tidak sesuai.");
    }
    if (!statusSource.equals("override") && !statusSource.equals("file") && status > schedule.start
        && schedule.tasks.stream().noneMatch(Task::isStarted)) {
      notes.add("Belum ada progres yang tercatat di file. Bila jadwal ini masih rencana, isi status date dengan tanggal "
          + "mulai proyek (" + date(schedule.start) + ").");
    }
    if (schedule.fromFinish) {
      notes.add("Proyek dijadwalkan mundur dari tanggal selesai (Schedule from: Project Finish Date). Hampir semua "
          + "task akan tampak kritis; ubah ke Project Start Date sebelum memakai hasil ini.");
    }
  }

  private Report report() {
    List<Check> checks = dcma.evaluate();
    List<Extra> extras = extras();
    Report.Path pathReport = pathReport();
    return new Report(LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString(), Version.VALUE, project(),
        checks, pathReport, extras, new ActionPlan(checks, pathReport, extras).build(), targets(), notes);
  }

  // ---------------------------------------------------------------- ringkasan proyek

  private Report.Project project() {
    List<Task> normal = schedule.tasks.stream().filter(Dcma14::isNormal).toList();
    double planned = normal.stream().mapToDouble(t -> t.duration).sum();
    double earned = normal.stream().mapToDouble(t -> t.duration * t.percentComplete / 100).sum();
    return new Report.Project(schedule.fileName, schedule.title, schedule.source, iso(schedule.start),
        iso(schedule.finish), iso(status), statusSource,
        planned == 0 ? 0 : 100 * earned / planned,
        dcma.openTasks().size(), count(normal, Task::isComplete), count(normal, Task::isInProgress),
        count(schedule.tasks, t -> t.milestone && t.active && !t.external), count(schedule.tasks, t -> t.summary),
        count(schedule.tasks, t -> t.loe), count(schedule.tasks, t -> !t.active && !t.summary),
        schedule.links.size(), schedule.daySeconds / 3600.0);
  }

  private static int count(List<Task> tasks, java.util.function.Predicate<Task> test) {
    return (int) tasks.stream().filter(test).count();
  }

  private static String iso(long t) {
    return Times.has(t) ? Times.toDate(t).toString() : null;
  }

  private Target target(Task t) {
    return t == null ? null : new Target(t.uid, t.id, t.name, iso(t.finish));
  }

  /** Pilihan titik selesai: milestone dan task tanpa successor yang belum selesai. */
  private List<Target> targets() {
    return schedule.tasks.stream()
        .filter(t -> t.inNetwork() && !t.external && !t.isComplete() && (t.milestone || t.succs.isEmpty() || t == target))
        .sorted(Comparator.<Task>comparingLong(t -> -t.finish).thenComparing(t -> !t.milestone)
            .thenComparingInt(t -> t.id))
        .limit(500).map(this::target).toList();
  }

  // ---------------------------------------------------------------- critical path

  private Report.Path pathReport() {
    List<Task> onPath = path.path();
    List<Task> flagged = schedule.tasks.stream()
        .filter(t -> t.inNetwork() && !t.isComplete() && t.critical).toList();
    boolean comparable = schedule.tasks.stream().anyMatch(t -> t.inNetwork() && t.totalSlackDays != null);
    List<Mismatch> falseCritical = flagged.stream().filter(t -> !path.isOnPath(t))
        .map(t -> mismatch(t, whyFalse(t))).toList();
    List<Mismatch> hidden = !comparable ? List.of() : onPath.stream().filter(t -> !t.critical)
        .map(t -> mismatch(t, whyHidden(t))).toList();

    DelayTest test = new DelayTest(engine, target);
    boolean withGain = onPath.size() <= MAX_GAIN_ROWS;
    List<Row> rows = onPath.stream()
        .map(t -> row(t, withGain && !t.milestone ? test.maxAcceleration(t) : null)).toList();
    Set<Integer> shown = new HashSet<>(rows.stream().map(Row::uid).toList());
    List<Report.Edge> edges = path.drivingLinks().stream()
        .filter(l -> shown.contains(l.pred.uid) && shown.contains(l.succ.uid))
        .map(l -> new Report.Edge(l.pred.uid, l.succ.uid, l.label(schedule.daySeconds))).toList();

    List<Task> near = path.nearCritical(options.nearCriticalDays());
    Accuracy accuracy = accuracy();
    boolean measured = target != null && Times.has(target.baselineFinish);
    return new Report.Path(target(target), measured ? iso(target.baselineFinish) : null,
        measured ? round(schedule.days(schedule.calendar.work(target.finish, target.baselineFinish))) : null,
        target == null ? null : iso(logic.finish(target)),
        measured ? round(schedule.days(schedule.calendar.work(logic.finish(target), target.baselineFinish))) : null,
        round(hiddenDays()), path.isContinuous(now), title(onPath, falseCritical, hidden, comparable),
        headline(onPath, flagged, falseCritical, hidden, comparable),
        insights(onPath, near, accuracy), rows, edges, near.stream().limit(500).map(t -> row(t, null)).toList(),
        bridge(), flagged.size(), falseCritical, hidden, options.nearCriticalDays(), accuracy);
  }

  private Row row(Task t, Double gain) {
    double span = t.elapsed ? schedule.days(schedule.calendar.work(t.start, t.finish)) : schedule.days(t.duration);
    String start = iso(logic.start(t));
    String finish = iso(logic.finish(t));
    return new Row(t.id, t.uid, t.name, group(t), start, finish,
        start.equals(iso(t.start)) ? null : iso(t.start), finish.equals(iso(t.finish)) ? null : iso(t.finish),
        forcedBy(t), round(span), t.percentComplete, t.milestone, t.critical, room(t), drivenBy(t),
        gain == null ? null : round(gain));
  }

  /** JSON tidak mengenal tak hingga; -1 berarti tidak tersambung. */
  private double room(Task t) {
    double f = path.pathFloat(t);
    return Double.isInfinite(f) ? -1 : round(f);
  }

  private static double round(double v) {
    return Math.round(v * 100) / 100.0;
  }

  private static String group(Task t) {
    return t.parent == null ? "" : t.parent.name;
  }

  private Mismatch mismatch(Task t, String reason) {
    return new Mismatch(t.id, t.uid, t.name, group(t), reason);
  }

  private String drivenBy(Task t) {
    List<String> parts = new ArrayList<>();
    int more = 0;
    for (Driver d : logic.drivers(t)) {
      if (parts.size() >= 3) {
        more++;
        continue;
      }
      parts.add(switch (d.kind()) {
        case LINK -> ref(d.link().pred) + " (" + d.link().label(schedule.daySeconds) + ")";
        case PROJECT_START -> "Awal proyek";
        case CONSTRAINT -> t.constraint.label + " " + date(t.constraintDate);
        case MANUAL -> "Tanggal manual";
        case IN_PROGRESS -> "Sedang berjalan";
        case COMPLETE -> "Sudah selesai";
        case EXTERNAL -> "Proyek lain";
        case LEVELING -> "Resource leveling +" + num(t.levelingDelay / (double) Times.DAY) + " hari kalender";
        case UNEXPLAINED -> "Tanggal di file tanpa sebab yang terbaca";
      });
    }
    if (more > 0) parts.add("dan " + more + " lainnya");
    return String.join("; ", parts);
  }

  private String forcedBy(Task t) {
    if (!isForced(t)) return null;
    return t.manual ? "Diketik manual " + date(t.start) : t.constraint.label + " " + date(t.constraintDate);
  }

  /** True bila tanggal di file dipaksa lebih awal daripada tuntutan predecessor. */
  private boolean isForced(Task t) {
    return !t.isStarted() && (t.manual || t.constraint.hard) && engine.file().violationDays(t) >= 0.1;
  }

  /** Keterlambatan target yang tertutup hard constraint dan task manual, dalam hari kerja. */
  private double hiddenDays() {
    if (target == null) return 0;
    double days = schedule.days(schedule.calendar.work(engine.file().finish(target), logic.finish(target)));
    return days < 0.5 ? 0 : days;
  }

  private String whyFalse(Task t) {
    if (engine.isAlapShifted(t)) {
      return t.constraint == Constraint.ALAP
          ? "As Late As Possible: dijadwalkan selambat mungkin sehingga float-nya nol, padahal bisa mulai "
              + date(logic.start(t)) + "."
          : "Terdorong oleh predecessor yang memakai As Late As Possible; tanpa itu bisa mulai "
              + date(logic.start(t)) + ".";
    }
    if (Double.isInfinite(path.pathFloat(t))) {
      return t.succs.isEmpty() ? "Tidak punya successor, jadi tidak tersambung ke " + ref(target) + "."
          : "Rangkaian successor-nya tidak sampai ke " + ref(target) + ".";
    }
    String room = "Masih ada ruang " + days(path.pathFloat(t)) + " sebelum menggeser " + ref(target);
    FloatCauses.Cause cause = floats.cause(t);
    if (cause != null && cause.task() != null) {
      String what = cause.kind() == FloatCauses.Kind.DEADLINE ? "Deadline" : cause.task().constraint.label;
      return "Kritis karena " + what + " " + date(cause.date()) + " pada " + ref(cause.task()) + ". " + room + ".";
    }
    if (schedule.criticalSlackLimitDays > 0 && t.totalSlackDays != null && t.totalSlackDays > 0) {
      return "MS Project diatur menandai kritis semua task dengan slack sampai "
          + days(schedule.criticalSlackLimitDays) + ". " + room + ".";
    }
    if (schedule.multipleCriticalPaths) {
      return "Opsi \"Calculate multiple critical paths\" aktif, jadi setiap ujung jaringan dianggap kritis. " + room + ".";
    }
    return room + ".";
  }

  private String whyHidden(Task t) {
    if (t.totalSlackDays == null) return "MS Project tidak menyimpan slack untuk task ini.";
    String slack = "MS Project menghitung slack " + days(t.totalSlackDays);
    if (t.manual) return "Task manual. " + slack + ".";
    if (target.finish < schedule.finish) {
      return slack + " terhadap task yang paling akhir selesai (" + date(schedule.finish) + "), bukan terhadap "
          + ref(target) + ".";
    }
    if (t.calendar != schedule.calendar) {
      return slack + " karena kalender task ini berbeda dari kalender proyek; rangkaian logikanya tetap menentukan target.";
    }
    return slack + ", tetapi rangkaian logikanya menentukan tanggal target.";
  }

  private String title(List<Task> onPath, List<Mismatch> falseCritical, List<Mismatch> hidden, boolean comparable) {
    if (onPath.isEmpty()) return "Tidak ada sisa pekerjaan di jadwal ini";
    if (hiddenDays() >= 1) {
      return "Akhir proyek tampil " + days(hiddenDays()) + " lebih cepat daripada tuntutan logikanya";
    }
    if (!path.isContinuous(now)) return "Critical path terputus: ada celah antara pekerjaan saat ini dan akhir proyek";
    if (!comparable) return "Critical path ditelusuri dari logika jadwal";
    if (falseCritical.isEmpty() && hidden.isEmpty()) return "Critical path utuh dan sama dengan MS Project";
    return "Critical path sebenarnya berbeda dari yang ditandai MS Project";
  }

  private String headline(List<Task> onPath, List<Task> flagged, List<Mismatch> falseCritical, List<Mismatch> hidden,
      boolean comparable) {
    if (target == null || onPath.isEmpty()) return "Tidak ada sisa pekerjaan, jadi tidak ada critical path.";
    String when = hiddenDays() > 0 ? date(logic.finish(target)) + " menurut logika, " + date(target.finish) + " di file"
        : date(target.finish);
    String base = onPath.size() + " task menentukan tanggal " + ref(target) + " (" + when + ").";
    if (!comparable) return base + " File ini tidak menyimpan slack, jadi tidak bisa dibandingkan dengan MS Project.";
    if (falseCritical.isEmpty() && hidden.isEmpty()) {
      return base + " Sama persis dengan yang ditandai kritis oleh MS Project.";
    }
    StringBuilder s = new StringBuilder(base).append(" MS Project menandai ").append(flagged.size()).append(" task kritis");
    if (!falseCritical.isEmpty()) {
      s.append("; ").append(falseCritical.size()).append(" di antaranya tidak menggerakkan tanggal itu");
    }
    if (!hidden.isEmpty()) {
      s.append(falseCritical.isEmpty() ? "; " : ", dan ").append(hidden.size())
          .append(" task penentu tidak ditandai");
    }
    return s.append('.').toString();
  }

  private List<String> insights(List<Task> onPath, List<Task> near, Accuracy accuracy) {
    List<String> out = new ArrayList<>();
    if (target == null || onPath.isEmpty()) return out;
    Task origin = path.origins().stream()
        .min(Comparator.comparing((Task t) -> !path.isSoundOrigin(t)).thenComparingLong(logic::start))
        .orElse(onPath.get(0));
    if (path.isContinuous(now)) {
      out.add("Jalurnya utuh, berawal dari " + ref(origin) + " (" + originText(origin) + ").");
    } else {
      double gap = schedule.days(schedule.calendar.work(now, logic.start(origin)));
      out.add("Jalurnya terputus di " + ref(origin) + ": tanggalnya ditentukan " + originText(origin)
          + ", bukan predecessor." + (gap >= 1 ? " Selama " + days(gap) + " sebelum itu, tidak ada pekerjaan yang "
              + "tercatat menentukan akhir proyek." : ""));
    }
    if (hiddenDays() > 0) {
      List<Task> forced = schedule.tasks.stream().filter(t -> t.inNetwork() && isForced(t))
          .sorted(Comparator.comparing((Task t) -> !path.isOnPath(t))
              .thenComparingDouble(t -> -engine.file().violationDays(t))).toList();
      out.add(0, "Tanggal selesai di file (" + date(target.finish) + ") lebih awal " + days(hiddenDays())
          + " daripada tuntutan logikanya (" + date(logic.finish(target)) + "), karena tanggalnya dipaksakan pada "
          + String.join(", ", forced.stream().limit(3).map(t -> ref(t) + " (" + (t.manual ? "task manual"
              : t.constraint.label) + ")").toList())
          + (forced.size() > 3 ? ", dan " + (forced.size() - 3) + " task lain" : "") + ".");
    }
    if (!near.isEmpty()) {
      out.add(near.size() + " task lain hanya punya ruang sampai " + days(options.nearCriticalDays())
          + "; terlambat sedikit saja, task itu ikut menjadi kritis.");
    }
    List<Task> waiting = schedule.tasks.stream()
        .filter(t -> t.inNetwork() && !t.isStarted() && !t.isComplete() && !t.external).toList();
    long byLogic = waiting.stream().filter(t -> engine.file().drivers(t).stream()
        .anyMatch(d -> d.kind() == Driver.Kind.LINK)).count();
    if (!waiting.isEmpty()) {
      out.add(percent(byLogic, waiting.size()) + " task yang belum mulai digerakkan predecessor; sisanya mengikuti "
          + "tanggal tetap atau awal proyek.");
    }
    if (accuracy.compared() > 0 && accuracy.matched() < accuracy.compared()) {
      out.add("Perhitungan ulang cocok dengan MS Project pada " + percent(accuracy.matched(), accuracy.compared())
          + " task. Sisanya memakai tanggal dari file; lihat \"Tanggal tanpa sebab\" di pemeriksaan tambahan.");
    }
    return out;
  }

  private String originText(Task t) {
    Driver.Kind kind = path.originKind(t);
    return switch (kind) {
      case LINK -> "dilepas predecessor yang sudah berjalan atau selesai";
      case PROJECT_START -> "awal proyek";
      case IN_PROGRESS -> "sedang berjalan";
      case CONSTRAINT -> t.constraint.label + " " + date(t.constraintDate);
      case MANUAL -> "tanggal yang diketik manual";
      case EXTERNAL -> "jadwal proyek lain";
      case LEVELING -> "resource leveling";
      case COMPLETE -> "sudah selesai";
      case UNEXPLAINED -> "tanggal di file tanpa sebab yang terbaca";
    };
  }

  /** Untuk jalur yang terputus: ikuti predecessor terdekat ke hulu, lengkap dengan jarak longgarnya. */
  private List<Row> bridge() {
    if (path.isContinuous(now) || path.origins().isEmpty()) return List.of();
    List<Row> out = new ArrayList<>();
    Set<Task> seen = new HashSet<>();
    Task t = path.origins().get(0);
    while (seen.add(t) && out.size() < 100) {
      Task current = t;
      Link tightest = null;
      double slack = Double.MAX_VALUE;
      for (Link l : current.preds) {
        Double s = logic.slackDays(l);
        if (s != null && s < slack && !l.pred.isComplete() && !l.pred.summary) {
          tightest = l;
          slack = s;
        }
      }
      if (tightest == null) break;
      t = tightest.pred;
      Row r = row(t, null);
      out.add(0, new Row(r.id(), r.uid(), r.task(), r.group(), r.start(), r.finish(), r.fileStart(), r.fileFinish(),
          r.forced(), r.days(), r.percent(), r.milestone(), r.flagged(), round(slack), r.drivenBy(), null));
    }
    return out;
  }

  private Accuracy accuracy() {
    List<Task> compared = schedule.tasks.stream()
        .filter(t -> t.inNetwork() && !t.manual && !t.external && !t.isComplete()).toList();
    return new Accuracy(count(compared, engine::isMatched), compared.size());
  }

  // ---------------------------------------------------------------- pemeriksaan tambahan

  private List<Extra> extras() {
    List<Task> open = schedule.tasks.stream()
        .filter(t -> t.active && !t.summary && !t.external && !t.isComplete()).toList();
    List<Extra> out = new ArrayList<>();
    add(out, "manual", "Task manual", open, t -> t.manual ? "Manually Scheduled" : null,
        "Tanggalnya diketik, jadi tidak bergeser ketika predecessor terlambat.",
        "Pilih task-nya, lalu Task > Auto Schedule.");
    add(out, "alap", "As Late As Possible", open, t -> t.constraint == Constraint.ALAP
            ? "Bisa mulai " + date(logic.start(t)) : null,
        "Dijadwalkan selambat mungkin sehingga float-nya habis dan tampak kritis.",
        "Ganti menjadi As Soon As Possible.");
    add(out, "unconnected", "Tidak tersambung ke akhir proyek", open,
        t -> t.inNetwork() && t != target && Double.isInfinite(path.pathFloat(t))
            ? t.succs.isEmpty() ? "Tidak punya successor" : "Rangkaian successor-nya berhenti sebelum akhir proyek" : null,
        "Berapa pun lamanya terlambat, tanggal selesai proyek tidak akan bergeser.",
        "Tambahkan link sampai ke milestone penutup.");
    add(out, "dangling", "Ujung menggantung", open, this::dangling,
        "Punya link, tetapi start atau finish-nya tidak terikat ke siapa pun.",
        "Lengkapi start dengan predecessor FS/SS dan finish dengan successor FS/FF.");
    add(out, "sequence", "Progres di luar urutan", open, this::outOfSequence,
        "Sudah berjalan padahal predecessor FS-nya belum selesai, jadi logikanya tidak lagi mengendalikan sisa pekerjaan.",
        "Perbaiki progresnya, atau ganti link supaya sesuai urutan kerja sebenarnya.");
    add(out, "softdate", "Ditahan tanggal, bukan predecessor", open, this::heldByDate,
        "Start/Finish No Earlier Than lebih menentukan daripada logikanya. Bila predecessor maju, task ini tidak ikut maju.",
        "Hapus constraint yang muncul karena tanggal diketik manual; pertahankan hanya yang punya alasan nyata.");
    add(out, "unexplained", "Tanggal tanpa sebab", open, this::unexplained,
        "Tanggal mulainya tidak sesuai dengan predecessor, dan tidak ada constraint atau leveling yang menjelaskannya. "
            + "Biasanya jadwal belum dihitung ulang, atau ada assignment delay.",
        "Buka di MS Project, tekan F9 (Calculate Project), simpan, lalu evaluasi ulang.");
    add(out, "nobaseline", "Tanpa baseline", anyBaseline() ? open : List.of(),
        t -> Times.has(t.baselineFinish) ? null : "Tidak ada Baseline Finish",
        "Task yang ditambahkan setelah baseline tidak ikut dinilai pada metrik 11 dan 14.",
        "Masukkan ke baseline lewat change control: Set Baseline > For Selected tasks.");
    add(out, "summarylogic", "Link di summary task",
        schedule.tasks.stream().filter(t -> t.summary && t.active).toList(),
        t -> t.preds.isEmpty() && t.succs.isEmpty() ? null
            : t.preds.size() + " predecessor, " + t.succs.size() + " successor",
        "Link di summary berlaku untuk semua anaknya, sehingga jalur kritis sulit dilacak.",
        "Pindahkan link ke task atau milestone di dalamnya.");
    add(out, "cyclic", "Logika melingkar", engine.cyclicTasks(), t -> "Bagian dari lingkaran logika",
        "Urutannya saling menunggu, biasanya karena link di summary.",
        "Lepas salah satu link di lingkaran tersebut.");
    return out;
  }

  private void add(List<Extra> out, String key, String title, List<Task> tasks, Function<Task, String> detail,
      String meaning, String fix) {
    List<Item> items = new ArrayList<>();
    for (Task t : tasks) {
      String d = detail.apply(t);
      if (d != null) items.add(new Item(t.id, t.uid, t.name, d));
    }
    if (!items.isEmpty()) out.add(new Extra(key, title, items.size(), meaning, fix, items));
  }

  private boolean anyBaseline() {
    return schedule.tasks.stream().anyMatch(t -> !t.summary && Times.has(t.baselineFinish));
  }

  private String unexplained(Task t) {
    if (!t.inNetwork() || t.manual || engine.isMatched(t)) return null;
    double days = schedule.days(engine.offset(t));
    return "Mulai " + date(t.start) + ", " + days(Math.abs(days)) + (days > 0 ? " setelah" : " sebelum")
        + " tuntutan logikanya";
  }

  private String dangling(Task t) {
    if (t.milestone) return null;
    boolean start = !t.isStarted() && !t.preds.isEmpty() && t.preds.stream().noneMatch(l -> l.type.toStart());
    boolean finish = !t.succs.isEmpty() && t.succs.stream().noneMatch(l -> l.type.fromFinish());
    if (start && finish) return "Start dan finish tidak terikat";
    if (start) return "Start tidak terikat (hanya punya predecessor FF/SF)";
    return finish ? "Finish tidak terikat (hanya punya successor SS/SF)" : null;
  }

  private String outOfSequence(Task t) {
    if (!t.isStarted()) return null;
    for (Link l : t.preds) {
      if (l.type == LinkType.FS && l.pred.active && !l.pred.summary && !l.pred.isComplete()) {
        return "Menunggu " + ref(l.pred) + " yang baru " + num(l.pred.percentComplete) + "%";
      }
    }
    return null;
  }

  private String heldByDate(Task t) {
    boolean soft = t.constraint == Constraint.SNET || t.constraint == Constraint.FNET;
    if (!soft || !t.inNetwork() || t.isStarted()) return null;
    List<Driver> drivers = engine.file().drivers(t);
    boolean held = drivers.stream().anyMatch(d -> d.kind() == Driver.Kind.CONSTRAINT)
        && drivers.stream().noneMatch(d -> d.kind() == Driver.Kind.LINK);
    return held ? t.constraint.label + " " + date(t.constraintDate) : null;
  }
}

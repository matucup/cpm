package io.github.matucup.cpm.dcma;

import static io.github.matucup.cpm.dcma.Text.date;
import static io.github.matucup.cpm.dcma.Text.days;
import static io.github.matucup.cpm.dcma.Text.index;
import static io.github.matucup.cpm.dcma.Text.num;
import static io.github.matucup.cpm.dcma.Text.percent;
import static io.github.matucup.cpm.dcma.Text.ref;

import io.github.matucup.cpm.dcma.Check.Finding;
import io.github.matucup.cpm.dcma.Check.Status;
import io.github.matucup.cpm.engine.CriticalPath;
import io.github.matucup.cpm.engine.DelayTest;
import io.github.matucup.cpm.engine.Engine;
import io.github.matucup.cpm.engine.FloatCauses;
import io.github.matucup.cpm.model.Link;
import io.github.matucup.cpm.model.LinkType;
import io.github.matucup.cpm.model.Schedule;
import io.github.matucup.cpm.model.Task;
import io.github.matucup.cpm.model.Times;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * DCMA 14-Point Schedule Assessment (DCMA-EA PAM 200.1).
 *
 * <p>Populasi: task aktif yang belum selesai, tanpa summary, milestone, dan Level of Effort. Metrik 11
 * dan 14 juga menghitung task yang sudah selesai.
 */
public final class Dcma14 {
  static final double MAX_DAYS = 44;
  /** Jumlah maksimum task kritis yang disimulasikan pada metrik 12. */
  private static final int MAX_TESTS = 200;

  private final Schedule schedule;
  private final Engine engine;
  private final CriticalPath path;
  private final FloatCauses floats;
  private final LinkAdvisor links;
  private final long status;
  private final Task target;

  private final List<Task> normal;
  private final List<Task> open;
  private final List<Task> openMilestones;
  private final List<Link> openLinks;

  public Dcma14(Engine engine, CriticalPath path, FloatCauses floats, long status) {
    this.engine = engine;
    this.schedule = engine.schedule();
    this.path = path;
    this.floats = floats;
    this.status = status;
    this.target = path.target();
    this.links = new LinkAdvisor(engine, path);
    this.normal = schedule.tasks.stream().filter(Dcma14::isNormal).toList();
    this.open = normal.stream().filter(t -> !t.isComplete()).toList();
    this.openMilestones = schedule.tasks.stream()
        .filter(t -> t.milestone && t.active && !t.external && !t.isComplete()).toList();
    this.openLinks = schedule.links.stream()
        .filter(l -> !l.succ.summary && l.succ.active && !l.succ.external && !l.succ.loe
            && !l.succ.isComplete() && l.pred.active)
        .toList();
  }

  /** Task yang dihitung DCMA: bukan summary, milestone, LOE, inactive, atau milik proyek lain. */
  public static boolean isNormal(Task t) {
    return !t.summary && !t.milestone && !t.loe && t.active && !t.external;
  }

  public List<Task> openTasks() {
    return open;
  }

  public List<Link> openLinks() {
    return openLinks;
  }

  public List<Check> evaluate() {
    return List.of(logic(), leads(), lags(), relationshipTypes(), hardConstraints(), highFloat(),
        negativeFloat(), highDuration(), invalidDates(), resources(), missedTasks(), criticalPathTest(),
        cpli(), bei());
  }

  // ---------------------------------------------------------------- 1. Logic

  private Check logic() {
    Task first = schedule.tasks.stream()
        .filter(t -> t.inNetwork() && !t.external && !hasPred(t))
        .min(Comparator.<Task>comparingLong(t -> t.start).thenComparing(t -> !t.milestone)
            .thenComparingInt(t -> t.id)).orElse(null);
    Function<Task, Finding> find = t -> {
      boolean pred = !hasPred(t) && t != first;
      boolean succ = !hasSucc(t) && t != target;
      if (!pred && !succ) return null;
      String issue = pred && succ ? "Tidak punya predecessor dan successor"
          : pred ? "Tidak punya predecessor" : "Tidak punya successor";
      if (!t.inNetwork()) return finding(t, issue, "Isi tanggal dan durasinya dulu, lalu hubungkan ke jaringan.");
      List<String> fix = new ArrayList<>();
      if (pred) fix.add(links.predecessorAdvice(t));
      if (succ) fix.add(links.successorAdvice(t));
      return finding(t, issue, String.join(" ", fix));
    };
    return ratio(1, "Logic", "Kelengkapan logika", 5, open, find,
        "Tanpa predecessor dan successor, keterlambatan sebuah task tidak merambat ke task lain, sehingga "
            + "tanggal selesai proyek tidak bisa dipercaya.",
        "tidak punya predecessor, successor, atau keduanya",
        List.of("Tampilkan kolom Predecessors dan Successors, lalu isi yang kosong.",
            "Hanya satu task awal dan satu titik selesai yang wajar tanpa pasangan.",
            "Kandidat di daftar dipilih dari kedekatan waktu dan WBS; pastikan urutannya benar di lapangan."));
  }

  private static boolean hasPred(Task t) {
    return t.preds.stream().anyMatch(l -> l.pred.active);
  }

  private static boolean hasSucc(Task t) {
    return t.succs.stream().anyMatch(l -> l.succ.active);
  }

  // ---------------------------------------------------------------- 2-4. Link

  private Check leads() {
    return linkRatio(2, "Leads", "Lead (lag negatif)", 0, Link::isLead, l -> {
      String label = l.label(schedule.daySeconds);
      double lead = Math.abs(l.lagSeconds()) / (double) (l.elapsed ? Times.DAY : schedule.daySeconds);
      if (l.type != LinkType.FS || l.pred.summary) {
        return "Tinjau urutan kerjanya, lalu ganti dengan FS tanpa lead.";
      }
      double pred = schedule.days(l.pred.duration);
      if (lead >= pred && pred > 0) {
        return "Lead lebih panjang daripada durasi predecessor (" + days(pred)
            + "), jadi urutannya mungkin terbalik. Periksa apakah link ini diperlukan.";
      }
      return "Pecah " + ref(l.pred) + " di titik " + ref(l.succ) + " boleh mulai (sekitar hari ke-"
          + num(pred - lead) + "), lalu hubungkan " + label.substring(0, 2) + " tanpa lead dari bagian pertama.";
    }, "Lead membuat pekerjaan berikutnya mulai sebelum predecessor selesai. Float menjadi menyesatkan dan "
        + "alasannya tidak terlihat.",
        "memakai lead", List.of("Lead tidak boleh ada sama sekali.",
            "Bila pekerjaan memang tumpang tindih, pecah predecessor menjadi dua task."));
  }

  private Check lags() {
    return linkRatio(3, "Lags", "Lag", 5, Link::isLag, l -> {
      String length = l.label(schedule.daySeconds).substring(3);
      return switch (l.type) {
        case FS -> "Ganti lag dengan task tersendiri sepanjang " + length + " di antara " + ref(l.pred) + " dan "
            + ref(l.succ) + ", beri nama sesuai alasannya (misalnya masa curing atau proses persetujuan).";
        case SS -> "Pecah " + ref(l.pred) + " setelah " + length + " pertama, lalu hubungkan FS dari bagian itu ke "
            + ref(l.succ) + ".";
        default -> "Pisahkan bagian akhir " + ref(l.succ) + " sepanjang " + length + " menjadi task sendiri, lalu "
            + "hubungkan FS dari " + ref(l.pred) + ".";
      };
    }, "Lag menyembunyikan waktu tunggu tanpa penanggung jawab, dan tidak bisa dipantau progresnya.",
        "memakai lag", List.of("Ganti lag dengan task bernama jelas supaya bisa dipantau dan ditugaskan.",
            "Dahulukan lag yang berada di critical path."));
  }

  private Check relationshipTypes() {
    List<Finding> found = new ArrayList<>();
    int fs = 0;
    for (Link l : openLinks) {
      if (l.type == LinkType.FS) {
        fs++;
        continue;
      }
      String fix = switch (l.type) {
        case SS -> "Bila " + ref(l.succ) + " sebenarnya menunggu sebagian hasil " + ref(l.pred)
            + ", pecah predecessor-nya lalu pakai FS.";
        case FF -> "Bila hanya bagian akhir yang bergantung, pisahkan bagian itu menjadi task sendiri lalu pakai FS.";
        default -> "SF hampir selalu keliru. Periksa apakah predecessor dan successor-nya tertukar.";
      };
      found.add(linkFinding(l, fix));
    }
    int total = openLinks.size();
    if (total == 0) {
      return na(4, "Relationship Types", "Jenis hubungan", "≥ 90% FS", FS_MEANING, "Tidak ada link untuk dinilai.");
    }
    boolean pass = fs >= 0.9 * total;
    return new Check(4, "Relationship Types", "Jenis hubungan", status(pass), percent(fs, total), "≥ 90% FS",
        fs, total, pass ? null : (int) Math.ceil(0.9 * total) - fs, FS_MEANING,
        fs + " dari " + total + " link bertipe Finish-to-Start; " + found.size() + " link memakai tipe lain.",
        List.of("FS paling mudah dipahami dan diverifikasi di lapangan.",
            "Task dengan link SS tanpa link dari finish-nya ujungnya menggantung: keterlambatannya tidak merambat."),
        sorted(found), 0);
  }

  private static final String FS_MEANING =
      "Finish-to-Start memberi urutan kerja yang jelas. Terlalu banyak SS, FF, atau SF membuat jalur kritis "
          + "sulit ditelusuri.";

  // ---------------------------------------------------------------- 5. Hard constraint

  private Check hardConstraints() {
    Function<Task, Finding> find = t -> {
      if (!t.constraint.hard) return null;
      double hidden = engine.file().violationDays(t);
      String issue = t.constraint.label + " " + date(t.constraintDate);
      if (hidden >= 0.1) issue += "; logika menuntut " + days(hidden) + " lebih lambat";
      String when = date(t.constraintDate);
      String fix = switch (t.constraint) {
        case MSO -> "Ganti menjadi Start No Earlier Than " + when
            + ". Bila tanggal itu kewajiban kontrak, catat sebagai Deadline.";
        case MFO, FNLT -> "Ganti menjadi As Soon As Possible, lalu isi Deadline " + when
            + " supaya keterlambatan tetap terpantau tanpa mengunci jadwal.";
        default -> "Ganti menjadi As Soon As Possible dan biarkan predecessor menentukan tanggal mulai.";
      };
      return finding(t, issue, fix);
    };
    return ratio(5, "Hard Constraints", "Constraint kaku", 5, open, find,
        "Must Start/Finish On dan Start/Finish No Later Than mengunci tanggal walaupun logikanya sudah tidak "
            + "terpenuhi. Keterlambatan jadi tersembunyi.",
        "dikunci hard constraint",
        List.of("Buka Task Information > Advanced, ganti Constraint type, dan pakai Deadline untuk tanggal kontrak.",
            "Mulai dari constraint yang menutupi keterlambatan (logika menuntut tanggal lebih lambat)."));
  }

  // ---------------------------------------------------------------- 6-7. Float

  private double slack(Task t) {
    return t.totalSlackDays != null ? t.totalSlackDays : t.inNetwork() ? floats.slack(t) : 0;
  }

  private Check highFloat() {
    Function<Task, Finding> find = t -> {
      double f = slack(t);
      if (f <= MAX_DAYS) return null;
      String fix;
      if (!hasSucc(t)) {
        fix = links.successorAdvice(t);
      } else if (Double.isInfinite(path.pathFloat(t)) && t != target) {
        fix = "Rangkaian successor-nya berhenti sebelum akhir proyek. Sambungkan ujungnya sampai ke " + ref(target) + ".";
      } else {
        Link next = t.succs.stream().filter(l -> l.succ.inNetwork())
            .min(Comparator.comparingLong(l -> l.succ.start)).orElse(null);
        fix = next == null ? "Periksa successor-nya." : "Successor terdekat " + ref(next.succ) + " baru mulai "
            + date(next.succ.start) + ". Periksa apakah ada pekerjaan lain yang membutuhkan task ini lebih awal.";
      }
      return finding(t, "Total float " + days(f), fix);
    };
    return ratio(6, "High Float", "Float berlebih", 5, sortedByFloat(true), find,
        "Float di atas 44 hari kerja biasanya bukan kelonggaran sungguhan, melainkan tanda successor yang hilang.",
        "punya total float di atas 44 hari",
        List.of("Periksa successor setiap task di daftar, mulai dari float terbesar.",
            "Bila float-nya memang nyata, catat alasannya di Notes."));
  }

  private Check negativeFloat() {
    Map<FloatCauses.Cause, double[]> causes = new LinkedHashMap<>();
    Function<Task, Finding> find = t -> {
      double f = slack(t);
      if (f > -0.05) return null;
      FloatCauses.Cause c = t.inNetwork() ? floats.cause(t) : null;
      String fix = "Percepat jalurnya sedikitnya " + days(-f) + " atau tinjau ulang tanggal batasnya.";
      if (c != null && c.task() != null) {
        double[] sum = causes.computeIfAbsent(c, k -> new double[2]);
        sum[0]++;
        sum[1] = Math.min(sum[1], f);
        fix = "Ditekan " + describe(c) + ". " + fix;
      }
      return finding(t, "Total float " + days(f), fix);
    };
    Check base = ratio(7, "Negative Float", "Float negatif", 0, sortedByFloat(false), find,
        "Float negatif berarti jadwal saat ini sudah pasti melewati sebuah tanggal batas.",
        "punya float negatif", List.of());
    if (base.status() != Status.FAIL) return base;
    List<String> advice = new ArrayList<>();
    causes.entrySet().stream().sorted(Comparator.comparingDouble(e -> e.getValue()[1])).limit(8)
        .forEach(e -> advice.add("Akar masalah: " + describe(e.getKey()) + " menekan "
            + (int) e.getValue()[0] + " task, terburuk " + days(e.getValue()[1]) + "."));
    advice.add("Benahi akar masalahnya, bukan task satu per satu: percepat jalurnya, sepakati tanggal baru, "
        + "atau koreksi tanggal batas yang keliru.");
    return withAdvice(base, advice);
  }

  private static String describe(FloatCauses.Cause c) {
    String what = c.kind() == FloatCauses.Kind.DEADLINE ? "Deadline" : c.task().constraint.label;
    return what + " " + date(c.date()) + " pada " + ref(c.task());
  }

  private List<Task> sortedByFloat(boolean largestFirst) {
    Comparator<Task> order = Comparator.comparingDouble(this::slack);
    return open.stream().sorted(largestFirst ? order.reversed() : order).toList();
  }

  // ---------------------------------------------------------------- 8. Durasi

  private double plannedDays(Task t) {
    if (Times.has(t.baselineDuration)) return schedule.days(t.baselineDuration);
    if (t.elapsed && t.inNetwork()) return schedule.days(schedule.calendar.work(t.start, t.finish));
    return schedule.days(t.duration);
  }

  private Check highDuration() {
    Function<Task, Finding> find = t -> {
      double d = plannedDays(t);
      if (d <= MAX_DAYS) return null;
      String source = Times.has(t.baselineDuration) ? "Durasi baseline " : "Durasi ";
      return finding(t, source + days(d), "Pecah menjadi sedikitnya " + (int) Math.ceil(d / MAX_DAYS)
          + " bagian yang terukur, misalnya per lokasi, segmen, atau hasil kerja bulanan.");
    };
    return ratio(8, "High Duration", "Durasi panjang", 5,
        open.stream().sorted(Comparator.comparingDouble(this::plannedDays).reversed()).toList(), find,
        "Task di atas 44 hari kerja sulit diukur progresnya; keterlambatan baru ketahuan ketika sudah terlambat.",
        "berdurasi di atas 44 hari",
        List.of("Pecah task panjang yang jadwalnya sudah dekat. Pekerjaan jauh ke depan boleh tetap garis besar.",
            "Pengadaan dengan waktu kirim panjang boleh dikecualikan bila dipantau lewat milestone antara."));
  }

  // ---------------------------------------------------------------- 9. Tanggal

  private Check invalidDates() {
    Function<Task, Finding> find = t -> {
      long today = day(status);
      if (Times.has(t.actualFinish) && day(t.actualFinish) > today) {
        return finding(t, "Actual finish " + date(t.actualFinish) + " melewati status date",
            "Koreksi tanggal aktualnya, atau majukan status date bila memang sudah selesai.");
      }
      if (Times.has(t.actualStart) && day(t.actualStart) > today) {
        return finding(t, "Actual start " + date(t.actualStart) + " melewati status date",
            "Koreksi tanggal aktualnya, atau majukan status date bila memang sudah mulai.");
      }
      if (t.isComplete() || !t.inNetwork()) return null;
      boolean lateStart = !t.isStarted() && day(t.start) < today;
      boolean lateFinish = day(t.finish) < today;
      if (!lateStart && !lateFinish) return null;
      String reschedule = " Bila belum, geser sisanya lewat Project > Update Project > Reschedule uncompleted work.";
      return lateStart
          ? finding(t, "Belum mulai, padahal rencana mulainya " + date(t.start),
              "Isi Actual Start bila sudah berjalan." + reschedule)
          : finding(t, "Belum selesai, padahal perkiraan selesainya " + date(t.finish),
              "Isi Actual Finish bila sudah selesai." + reschedule);
    };
    return ratio(9, "Invalid Dates", "Tanggal tidak sah", 0, normal, find,
        "Rencana tidak boleh berada di masa lalu dan realisasi tidak boleh berada di masa depan. Bila terjadi, "
            + "jadwal belum diperbarui dengan benar.",
        "bertanggal tidak sah terhadap status date " + date(status),
        List.of("Perbarui realisasi dulu, lalu jadwalkan ulang semua sisa pekerjaan ke setelah status date.",
            "Isi status date di Project > Project Information setiap kali jadwal diperbarui."));
  }

  private static long day(long t) {
    return Math.floorDiv(t, Times.DAY);
  }

  // ---------------------------------------------------------------- 10. Resource

  private Check resources() {
    String meaning = "Jadwal yang sudah memuat resource harus lengkap. Task tanpa resource atau biaya membuat beban "
        + "kerja dan anggaran terlihat lebih kecil dari kenyataan.";
    if (normal.stream().noneMatch(Task::hasResourceOrCost)) {
      return na(10, "Resources", "Resource dan biaya", "0%", meaning,
          "Jadwal ini tidak memuat resource maupun biaya. DCMA tidak mewajibkannya, jadi metrik ini tidak dinilai.");
    }
    return ratio(10, "Resources", "Resource dan biaya", 0, open,
        t -> t.hasResourceOrCost() ? null : finding(t, "Tanpa resource dan tanpa biaya",
            "Tetapkan resource di kolom Resource Names, atau isi Fixed Cost."),
        meaning, "belum punya resource atau biaya",
        List.of("Isi resource atau biaya untuk semua task berdurasi, atau lepaskan semuanya bila jadwal memang tidak "
            + "dipakai untuk memantau biaya."));
  }

  // ---------------------------------------------------------------- 11. Missed tasks

  private boolean isDue(Task t) {
    return Times.has(t.baselineFinish) && day(t.baselineFinish) <= day(status);
  }

  private static long actualOrForecastFinish(Task t) {
    return Times.has(t.actualFinish) ? t.actualFinish : t.finish;
  }

  private Check missedTasks() {
    String meaning = "Menunjukkan seberapa sering tanggal baseline meleset. Task yang sudah selesai tetapi terlambat "
        + "tetap dihitung.";
    List<Task> due = normal.stream().filter(t -> isDue(t) && Times.has(actualOrForecastFinish(t)))
        .sorted(Comparator.comparing(Task::isComplete).thenComparing(t -> !path.isOnPath(t))
            .thenComparingLong(t -> t.baselineFinish)).toList();
    if (due.isEmpty()) {
      return na(11, "Missed Tasks", "Task meleset dari baseline", "≤ 5%", meaning, noBaselineReason());
    }
    Function<Task, Finding> find = t -> {
      long end = actualOrForecastFinish(t);
      if (day(end) <= day(t.baselineFinish)) return null;
      double late = schedule.days(schedule.calendar.work(t.baselineFinish, end));
      if (t.isComplete()) {
        return finding(t, "Selesai " + date(end) + ", terlambat " + days(late) + " dari baseline",
            "Sudah selesai. Catat penyebabnya untuk bahan klaim atau perbaikan perkiraan.");
      }
      double room = path.pathFloat(t);
      String fix = path.isOnPath(t) ? "Berada di critical path: setiap hari keterlambatan menggeser akhir proyek."
          : Double.isInfinite(room) ? "Tidak tersambung ke akhir proyek, jadi dampaknya tidak terlihat. Lengkapi logikanya."
          : "Masih punya ruang " + days(room) + " sebelum menggeser akhir proyek.";
      return finding(t, "Baseline selesai " + date(t.baselineFinish) + ", perkiraan " + date(end) + " (terlambat "
          + days(late) + ")", fix);
    };
    return ratio(11, "Missed Tasks", "Task meleset dari baseline", 5, due, find, meaning,
        "yang seharusnya selesai per " + date(status) + " meleset dari baseline",
        List.of("Dahulukan task yang belum selesai dan berada di critical path.",
            "Bila keterlambatan sudah disepakati secara kontrak, perbarui baseline lewat change control."));
  }

  private String noBaselineReason() {
    boolean any = normal.stream().anyMatch(t -> Times.has(t.baselineFinish));
    return any ? "Belum ada task yang menurut baseline harus selesai per " + date(status) + "."
        : "Jadwal belum punya baseline. Simpan lewat Project > Set Baseline setelah jadwal disetujui.";
  }

  // ---------------------------------------------------------------- 12. Critical path test

  private Check criticalPathTest() {
    String meaning = "Satu task kritis diperpanjang 600 hari. Bila logikanya utuh, akhir proyek ikut bergeser sejauh "
        + "itu; bila tidak, critical path yang tampil di jadwal tidak benar-benar mengendalikan akhir proyek.";
    String threshold = "sebanding";
    List<Task> critical = open.stream().filter(t -> t.critical && t.inNetwork())
        .sorted(Comparator.comparingLong(engine.file()::start)).toList();
    boolean flagged = !critical.isEmpty();
    if (!flagged) {
      critical = path.path().stream().filter(Dcma14::isNormal).toList();
    }
    if (target == null || critical.isEmpty()) {
      return na(12, "Critical Path Test", "Uji critical path", threshold, meaning,
          "Tidak ada task kritis yang belum selesai untuk diuji.");
    }
    DelayTest test = new DelayTest(engine, target);
    List<Finding> found = new ArrayList<>();
    int tested = Math.min(critical.size(), MAX_TESTS);
    DelayTest.Outcome first = null;
    int failed = 0;
    for (Task t : critical.subList(0, tested)) {
      DelayTest.Outcome o = test.run(t);
      if (first == null) first = o;
      if (o.passed()) continue;
      failed++;
      found.add(finding(t, "Diperpanjang " + DelayTest.DELAY_DAYS + " hari, akhir proyek hanya bergeser "
          + days(o.targetShiftDays()), blockerAdvice(o)));
    }
    boolean pass = first.passed();
    String result = ref(first.task()) + " diperpanjang " + days(first.taskShiftDays()) + ", " + ref(target)
        + " bergeser " + days(first.targetShiftDays()) + ".";
    if (tested > 1) {
      result += " Dari " + tested + " task " + (flagged ? "yang ditandai kritis" : "di critical path") + ", "
          + (tested - failed) + " meneruskan penundaan ke akhir proyek.";
    }
    List<String> advice = failed == 0 ? List.of("Tidak ada yang perlu diperbaiki.")
        : List.of("Setiap temuan menunjukkan tempat penundaan berhenti merambat; perbaiki di titik itu.",
            "Penyebab paling umum: successor hilang, hard constraint, dan task manual.");
    return new Check(12, "Critical Path Test", "Uji critical path", status(pass),
        num(first.targetShiftDays()) + " / " + num(first.taskShiftDays()) + " hari", threshold, tested - failed,
        tested, null, meaning, result, advice, found, 0);
  }

  private String blockerAdvice(DelayTest.Outcome o) {
    if (o.blockers().isEmpty()) return "Penundaan terserap di sepanjang jalur. Periksa link dan constraint successor-nya.";
    DelayTest.Blocker b = o.blockers().get(0);
    String more = o.blockers().size() > 1 ? " Ada " + (o.blockers().size() - 1) + " titik lain." : "";
    return switch (b.reason()) {
      case NO_SUCCESSOR -> "Penundaan berhenti di " + ref(b.at()) + " karena tidak punya successor. "
          + links.successorAdvice(b.at());
      case HARD_CONSTRAINT -> "Penundaan ditahan " + b.at().constraint.label + " pada " + ref(b.at())
          + ". Ganti dengan constraint lunak dan Deadline.";
      case MANUAL -> "Penundaan berhenti di " + ref(b.at()) + " karena dijadwalkan manual. Ubah menjadi Auto Scheduled.";
      case ALREADY_STARTED -> "Penundaan berhenti di " + ref(b.at())
          + " yang sudah berjalan mendahului predecessor-nya. Perbaiki urutan progresnya.";
      case EXTERNAL -> "Penundaan berhenti di " + ref(b.at()) + ", task milik file proyek lain.";
      case START_LINK_ONLY -> "Hanya start-nya yang terhubung ke " + ref(b.at())
          + " (link SS/SF). Tambahkan link dari finish-nya.";
      case INACTIVE_LINK -> "Penundaan tidak diteruskan ke " + ref(b.at()) + ". Periksa jenis link dan constraint-nya.";
    } + more;
  }

  // ---------------------------------------------------------------- 13. CPLI

  private Check cpli() {
    String meaning = "Mengukur apakah sisa critical path masih cukup untuk mencapai tanggal baseline. Di bawah 1 "
        + "berarti harus bekerja lebih cepat daripada rencana.";
    String name = "Critical Path Length Index";
    if (target == null || target.isComplete()) {
      return na(13, name, "CPLI", "≥ 0,95", meaning, "Tidak ada sisa pekerjaan untuk dinilai.");
    }
    long due = target.baselineFinish;
    String source = "baseline";
    if (!Times.has(due) && Times.has(target.deadline)) {
      due = target.deadline;
      source = "Deadline";
    }
    if (!Times.has(due)) {
      due = normal.stream().mapToLong(t -> t.baselineFinish).max().orElse(Times.NONE);
      source = "baseline terakhir proyek";
    }
    if (!Times.has(due)) {
      return na(13, name, "CPLI", "≥ 0,95", meaning,
          "Jadwal belum punya baseline. Simpan lewat Project > Set Baseline setelah jadwal disetujui.");
    }
    long from = Math.max(status, schedule.start);
    double length = schedule.days(schedule.calendar.work(from, target.finish));
    if (length < 0.5) {
      return na(13, name, "CPLI", "≥ 0,95", meaning, ref(target) + " diperkirakan selesai " + date(target.finish)
          + ", sebelum status date. Perbarui jadwalnya dulu (lihat metrik 9).");
    }
    double room = schedule.days(schedule.calendar.work(target.finish, due));
    double value = (length + room) / length;
    boolean pass = value >= 0.95 - 1e-9;
    String result = ref(target) + ": critical path tersisa " + days(length) + ", total float terhadap " + source + " "
        + date(due) + " adalah " + days(room) + ". CPLI = (" + num(length) + (room < 0 ? " − " : " + ")
        + num(Math.abs(room)) + ") / " + num(length) + ".";
    long logicFinish = engine.logic().finish(target);
    if (schedule.calendar.work(target.finish, logicFinish) >= schedule.daySeconds) {
      double realLength = schedule.days(schedule.calendar.work(from, logicFinish));
      double realRoom = schedule.days(schedule.calendar.work(logicFinish, due));
      result += " Angka ini memakai tanggal di file yang dipaksakan. Menurut logikanya akhir proyek jatuh pada "
          + date(logicFinish) + ", sehingga CPLI sebenarnya " + index((realLength + realRoom) / realLength) + ".";
    }
    List<String> advice = new ArrayList<>();
    if (room < -0.05) {
      advice.add("Perlu memampatkan " + days(-room) + " di critical path untuk kembali ke tanggal baseline"
          + (pass ? "." : ", atau sedikitnya " + num(Math.ceil((-room - 0.05 * length) * 10) / 10)
              + " hari untuk mencapai 0,95."));
      advice.add("Kolom \"Maks. percepatan\" di critical path menunjukkan task mana yang paling besar manfaatnya "
          + "bila dipercepat.");
    } else {
      advice.add("Critical path masih cukup untuk mencapai tanggal baseline.");
    }
    return new Check(13, name, "CPLI", status(pass), index(value), "≥ 0,95", null, null, null, meaning, result,
        advice, List.of(), 0);
  }

  // ---------------------------------------------------------------- 14. BEI

  private Check bei() {
    String meaning = "Membandingkan jumlah task yang sudah selesai dengan yang seharusnya selesai menurut baseline.";
    String name = "Baseline Execution Index";
    List<Task> due = normal.stream().filter(this::isDue).toList();
    if (due.isEmpty()) {
      return na(14, name, "BEI", "≥ 0,95", meaning, noBaselineReason());
    }
    long done = normal.stream().filter(t -> t.isComplete()
        && (!Times.has(t.actualFinish) || day(t.actualFinish) <= day(status))).count();
    double value = done / (double) due.size();
    boolean pass = value >= 0.95 - 1e-9;
    int need = (int) Math.ceil(0.95 * due.size() - 1e-9) - (int) done;
    List<Finding> found = due.stream().filter(t -> !t.isComplete())
        .sorted(Comparator.comparing((Task t) -> !path.isOnPath(t)).thenComparingLong(t -> t.baselineFinish))
        .map(t -> finding(t, "Seharusnya selesai " + date(t.baselineFinish) + ", baru " + num(t.percentComplete) + "%",
            path.isOnPath(t) ? "Berada di critical path; selesaikan lebih dulu."
                : "Selesaikan atau perbarui progresnya.")).toList();
    return new Check(14, name, "BEI", status(pass), index(value), "≥ 0,95", (int) done, due.size(),
        pass ? null : need, meaning,
        done + " task selesai dari " + due.size() + " yang seharusnya selesai per " + date(status) + ".",
        pass ? List.of("Laju penyelesaian sesuai baseline.")
            : List.of("Selesaikan sedikitnya " + need + " task lagi untuk mencapai 0,95.",
                "Tutup dulu task yang tinggal sedikit lagi, dan pastikan yang sudah selesai diberi Actual Finish."),
        found, 0);
  }

  // ---------------------------------------------------------------- pembantu

  private Check ratio(int number, String name, String title, double maxPercent, List<Task> population,
      Function<Task, Finding> find, String meaning, String phrase, List<String> advice) {
    String threshold = maxPercent == 0 ? "0%" : "≤ " + num(maxPercent) + "%";
    if (population.isEmpty()) {
      return na(number, name, title, threshold, meaning, "Semua task sudah selesai.");
    }
    List<Finding> found = new ArrayList<>();
    for (Task t : population) {
      Finding f = find.apply(t);
      if (f != null) found.add(f);
    }
    int count = found.size();
    int total = population.size();
    boolean pass = count <= maxPercent / 100 * total + 1e-9;
    int outside = 0;
    if (number == 1 || number == 5 || number == 9) {
      for (Task m : openMilestones) {
        Finding f = find.apply(m);
        if (f == null) continue;
        outside++;
        found.add(new Finding(f.id(), f.uid(), f.task(), f.group(), f.issue() + " (milestone, tidak dihitung)",
            f.fix(), f.critical(), false));
      }
    }
    String result = count == 0 ? "Tidak ada temuan pada " + total + " task."
        : count + " dari " + total + " task " + phrase + ".";
    if (outside > 0) result += " Di luar hitungan resmi, ada " + outside + " milestone dengan masalah yang sama.";
    return new Check(number, name, title, status(pass), percent(count, total), threshold, count, total,
        pass ? null : count - (int) Math.floor(maxPercent / 100 * total + 1e-9), meaning, result, advice,
        number == 6 || number == 7 || number == 8 || number == 11 ? found : sorted(found), outside);
  }

  private Check linkRatio(int number, String name, String title, double maxPercent,
      java.util.function.Predicate<Link> test, Function<Link, String> fix, String meaning, String phrase,
      List<String> advice) {
    String threshold = maxPercent == 0 ? "0%" : "≤ " + num(maxPercent) + "%";
    int total = openLinks.size();
    if (total == 0) return na(number, name, title, threshold, meaning, "Tidak ada link untuk dinilai.");
    List<Finding> found = openLinks.stream().filter(test).map(l -> linkFinding(l, fix.apply(l))).toList();
    int count = found.size();
    boolean pass = count <= maxPercent / 100 * total + 1e-9;
    return new Check(number, name, title, status(pass), percent(count, total), threshold, count, total,
        pass ? null : count - (int) Math.floor(maxPercent / 100 * total + 1e-9), meaning,
        count == 0 ? "Tidak ada temuan pada " + total + " link." : count + " dari " + total + " link " + phrase + ".",
        advice, sorted(found), 0);
  }

  private Finding linkFinding(Link l, String fix) {
    Finding f = finding(l.succ, l.label(schedule.daySeconds) + " dari " + ref(l.pred), fix);
    return new Finding(f.id(), f.uid(), f.task(), f.group(), f.issue(), f.fix(),
        path.drivingLinks().contains(l), true);
  }

  private Finding finding(Task t, String issue, String fix) {
    return new Finding(t.id, t.uid, t.name, t.parent == null ? "" : t.parent.name, issue, fix, path.isOnPath(t), true);
  }

  /** Temuan di critical path didahulukan. */
  private static List<Finding> sorted(List<Finding> found) {
    return found.stream().sorted(Comparator.comparing((Finding f) -> !f.counted())
        .thenComparing(f -> !f.critical())).toList();
  }

  private static Status status(boolean pass) {
    return pass ? Status.PASS : Status.FAIL;
  }

  private static Check na(int number, String name, String title, String threshold, String meaning, String reason) {
    return new Check(number, name, title, Status.NA, "–", threshold, null, null, null, meaning, reason, List.of(),
        List.of(), 0);
  }

  private static Check withAdvice(Check c, List<String> advice) {
    return new Check(c.number(), c.name(), c.title(), c.status(), c.value(), c.threshold(), c.count(), c.total(),
        c.toFix(), c.meaning(), c.result(), advice, c.findings(), c.outside());
  }
}

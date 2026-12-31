package io.github.matucup.cpm.engine;

import static io.github.matucup.cpm.model.Times.NONE;

import io.github.matucup.cpm.model.Constraint;
import io.github.matucup.cpm.model.Link;
import io.github.matucup.cpm.model.LinkType;
import io.github.matucup.cpm.model.Schedule;
import io.github.matucup.cpm.model.Task;
import io.github.matucup.cpm.model.Times;
import io.github.matucup.cpm.model.WorkCalendar;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Mesin CPM. Tanggal mulai setiap task dihitung ulang dari predecessor, constraint, kalender, dan
 * progresnya, lalu dibandingkan dengan tanggal yang disimpan MS Project. Selisihnya dicatat sebagai
 * kalibrasi, sehingga perhitungan selalu berangkat dari jadwal yang persis sama dengan file.
 *
 * <p>Hasilnya tersedia dalam dua tampilan:
 * <ul>
 *   <li>{@link #file()}: jadwal seperti di file, dasar metrik DCMA;
 *   <li>{@link #logic()}: jadwal setelah tanggal yang dipaksakan dilunakkan (hard constraint menjadi
 *       lunak, task manual mengikuti predecessor), dasar critical path sebenarnya.
 * </ul>
 * Pada keduanya, task ALAP memakai tanggal paling awalnya. MS Project menggeser ALAP ke tanggal paling
 * lambat sehingga tampak kritis padahal masih punya kelonggaran.
 */
public final class Engine {
  /** Selisih di bawah lima menit kerja dianggap pembulatan. */
  static final long TOLERANCE = 300;

  private final Schedule schedule;
  private final List<Task> tasks;
  private final Edge[][] edges;
  private final List<List<Outgoing>> outgoing;
  private final int[] order;
  private final List<Task> cyclic = new ArrayList<>();

  /** Detik kerja dari awal pekerjaan yang tersisa sampai finish, termasuk split dan beban resource. */
  private final long[] span;
  /** Selisih tanggal file terhadap logika dalam detik kerja; positif berarti file lebih lambat. */
  private final long[] offset;
  private final boolean[] matched;
  private final boolean[] alapShifted;
  private final Dates base;
  private final View file;
  private final View logic;

  /** Pengaruh sebuah task ke successor-nya. */
  record Outgoing(Task succ, Edge edge) {}

  /**
   * Tanggal seluruh task, dalam indeks {@link Task#index}.
   *
   * @param anchor awal pekerjaan yang masih bisa bergeser: start, atau resume untuk task yang berjalan
   * @param changed task yang durasinya diubah dalam simulasi ini, atau null
   * @param extra perubahan durasinya dalam detik kerja
   */
  public record Dates(long[] start, long[] finish, long[] anchor, Task changed, long extra) {

    /** Lag efektif. Lag persentase mengikuti durasi predecessor yang berlaku saat ini. */
    private long lag(Link l) {
      if (Double.isNaN(l.percent)) return l.lag;
      Task p = l.pred;
      long duration = l.elapsed && !p.summary ? finish[p.index] - start[p.index]
          : p.duration + (p == changed ? extra : 0);
      return Math.round(duration * l.percent / 100);
    }
  }

  public Engine(Schedule schedule) {
    this.schedule = schedule;
    this.tasks = schedule.tasks;
    int n = tasks.size();
    this.edges = new Edge[n][];
    this.span = new long[n];
    this.offset = new long[n];
    this.matched = new boolean[n];
    this.alapShifted = new boolean[n];
    this.outgoing = new ArrayList<>(n);
    for (int i = 0; i < n; i++) outgoing.add(new ArrayList<>());
    collectEdges();
    this.order = topologicalOrder();
    this.base = calibrate();
    this.file = new View(base, false);
    this.logic = new View(simulate(null, 0, true), true);
  }

  // ---------------------------------------------------------------- jaringan

  private void collectEdges() {
    for (Task t : tasks) {
      List<Edge> list = new ArrayList<>();
      if (t.inNetwork()) {
        for (Link l : t.preds) addEdge(list, t, l, null);
        for (Task p = t.parent; p != null; p = p.parent) {
          // Link ke summary mewajibkan semua anaknya menunggu. MS Project hanya mengizinkan FS dan SS.
          for (Link l : p.preds) {
            if (l.type.toStart()) addEdge(list, t, l, p);
          }
        }
      }
      edges[t.index] = list.toArray(new Edge[0]);
      for (Edge e : list) {
        for (Task p : sources(e.link.pred)) outgoing.get(p.index).add(new Outgoing(t, e));
      }
    }
  }

  private void addEdge(List<Edge> list, Task t, Link l, Task via) {
    Task p = l.pred;
    if (!p.active || t.isDescendantOf(p) || p.isDescendantOf(via == null ? t : via)) return;
    if (p.summary ? leaves(p).isEmpty() : !p.inNetwork()) return;
    list.add(new Edge(l, via));
  }

  private static List<Task> leaves(Task summary) {
    List<Task> out = new ArrayList<>();
    collectLeaves(summary, out);
    return out;
  }

  private static void collectLeaves(Task t, List<Task> out) {
    for (Task c : t.children) {
      if (c.summary) collectLeaves(c, out); else if (c.inNetwork()) out.add(c);
    }
  }

  /** Task yang ujungnya menentukan ujung predecessor: dirinya sendiri, atau anak-anak summary. */
  static List<Task> sources(Task pred) {
    return pred.summary ? leaves(pred) : List.of(pred);
  }

  private int[] topologicalOrder() {
    int n = tasks.size();
    int[] waiting = new int[n];
    int count = 0;
    for (Task t : tasks) {
      if (t.inNetwork()) count++;
      for (Outgoing o : outgoing.get(t.index)) waiting[o.succ().index]++;
    }
    int[] result = new int[count];
    boolean[] placed = new boolean[n];
    int size = 0;
    ArrayDeque<Integer> ready = new ArrayDeque<>();
    for (Task t : tasks) {
      if (t.inNetwork() && waiting[t.index] == 0) ready.add(t.index);
    }
    while (size < count) {
      if (ready.isEmpty()) {
        // Logika melingkar (biasanya lewat summary): lepas task terawal agar analisis tetap berjalan.
        Task first = null;
        for (Task t : tasks) {
          if (t.inNetwork() && !placed[t.index] && (first == null || t.start < first.start)) first = t;
        }
        cyclic.add(first);
        ready.add(first.index);
      }
      int i = ready.poll();
      if (placed[i]) continue;
      placed[i] = true;
      result[size++] = i;
      for (Outgoing o : outgoing.get(i)) {
        int j = o.succ().index;
        if (--waiting[j] == 0 && !placed[j]) ready.add(j);
      }
    }
    return result;
  }

  // ---------------------------------------------------------------- kalibrasi terhadap file

  private Dates calibrate() {
    int n = tasks.size();
    Dates d = new Dates(new long[n], new long[n], new long[n], null, 0);
    Arrays.fill(d.start(), NONE);
    Arrays.fill(d.finish(), NONE);
    boolean[] tainted = new boolean[n];
    for (int i : order) {
      Task t = tasks.get(i);
      d.start()[i] = t.start;
      d.finish()[i] = t.finish;
      d.anchor()[i] = t.isInProgress() ? remainingStart(t) : t.start;
      span[i] = spanOf(t, d.anchor()[i]);

      boolean alap = t.constraint == Constraint.ALAP;
      for (Edge e : edges[i]) {
        e.live = isLive(e, t, implied(e, t, span[i], d));
        for (Task p : sources(e.link.pred)) alap |= e.live && tainted[p.index];
      }
      long from = compute(t, demanded(t, span[i], d), span[i], false).start;
      long gap = t.calendar.work(from, d.anchor()[i]);
      if (alap && gap > TOLERANCE && !isFixed(t)) {
        // Lebih lambat karena ALAP, bukan karena logika: pakai tanggal terawal.
        tainted[i] = true;
        alapShifted[i] = true;
        d.anchor()[i] = from;
        if (!t.isInProgress()) d.start()[i] = from;
        d.finish()[i] = advance(t, from, span[i]);
        gap = 0;
      }
      offset[i] = gap;
      matched[i] = Math.abs(gap) <= TOLERANCE;
    }
    return d;
  }

  /** Tanggal paling awal menurut predecessor, atau menurut awal proyek bila tidak ada yang menahan. */
  private long demanded(Task t, long duration, Dates d) {
    long result = NONE;
    for (Edge e : edges[t.index]) {
      if (e.live) result = Math.max(result, implied(e, t, duration, d));
    }
    if (t.isInProgress()) return Math.max(result, remainingStart(t));
    // Awal proyek tidak berlaku untuk task yang punya predecessor: MS Project membiarkannya mendahului.
    return result == NONE ? snap(t, level(t, schedule.start)) : result;
  }

  private static long remainingStart(Task t) {
    if (Times.has(t.resume) && t.resume >= t.actualStart) return t.resume;
    if (Times.has(t.stop) && t.stop >= t.actualStart) return t.stop;
    return t.calendar.add(t.actualStart, t.actualDuration);
  }

  private static long spanOf(Task t, long from) {
    if (t.milestone && t.finish <= from) return 0;
    long measured = t.calendar.work(from, t.finish);
    if (measured > 0) return measured;
    return t.isInProgress() ? Math.max(0, t.remainingDuration) : t.duration;
  }

  /** Task yang tanggalnya tidak pernah dihitung ulang oleh MS Project. */
  private static boolean isFixed(Task t) {
    return t.manual || t.external || t.isComplete();
  }

  /** Link berhenti berpengaruh ketika ujung successor yang dikendalikannya sudah menjadi aktual. */
  private boolean isLive(Edge e, Task t, long implied) {
    if (t.isComplete()) return false;
    if (!t.isInProgress()) return true;
    if (e.link.type == LinkType.SS || !schedule.splitInProgress) return false;
    if (sources(e.link.pred).stream().allMatch(Task::isComplete)) return false;
    // Progres di luar urutan: MS Project tidak menggeser sisa pekerjaan, jadi link ini tidak menahan.
    return t.calendar.work(implied, remainingStart(t)) >= -TOLERANCE;
  }

  // ---------------------------------------------------------------- perhitungan satu task

  private record Computed(long start, boolean byConstraint) {}

  /**
   * Terapkan constraint pada tanggal yang dituntut logika.
   *
   * @param soften hard constraint diganti padanan lunaknya (MSO menjadi SNET, MFO menjadi FNET,
   *     SNLT/FNLT dilepas), sesuai saran perbaikan DCMA
   */
  private Computed compute(Task t, long demanded, long duration, boolean soften) {
    if (t.isStarted() || t.manual || !Times.has(t.constraintDate)) return new Computed(demanded, false);
    long date = t.constraintDate;
    boolean pin = schedule.honorConstraints && !soften;
    long target = switch (t.constraint) {
      case SNET -> snap(t, date);
      case MSO -> pin ? date : snap(t, date);
      case SNLT -> date;
      case FNET, MFO, FNLT -> backFrom(t, date, duration);
      default -> NONE;
    };
    return switch (t.constraint) {
      case SNET, FNET -> notEarlier(t, target, demanded);
      case MSO, MFO -> pin ? new Computed(target, true) : notEarlier(t, target, demanded);
      case SNLT, FNLT -> pin && target < demanded ? new Computed(target, true) : new Computed(demanded, false);
      default -> new Computed(demanded, false);
    };
  }

  private Computed notEarlier(Task t, long target, long demanded) {
    // Tanpa predecessor, constraint boleh mendahului tanggal mulai proyek.
    boolean free = edges[t.index].length == 0;
    return target >= demanded || free ? new Computed(target, true) : new Computed(demanded, false);
  }

  private long implied(Edge e, Task t, long duration, Dates d) {
    Link l = e.link;
    boolean end = l.type.fromFinish();
    long base = NONE;
    for (Task p : sources(l.pred)) {
      long v = end ? d.finish()[p.index] : d.start()[p.index];
      if (v == NONE) v = end ? p.finish : p.start;
      base = base == NONE ? v : end ? Math.max(base, v) : Math.min(base, v);
    }
    long lag = d.lag(l);
    WorkCalendar lagCalendar = e.via == null ? t.lagCalendar : e.via.lagCalendar;
    long date = lag == 0 ? base : l.elapsed ? base + lag : lagCalendar.add(base, lag);
    if (l.type.toStart()) return snap(t, level(t, date));
    long from = backFrom(t, date, duration);
    if (t.levelingDelay > 0) from = snap(t, level(t, from));
    // Link ke finish tidak boleh mendorong task mulai sebelum awal proyek.
    return t.isInProgress() ? from : Math.max(from, snap(t, schedule.start));
  }

  /** Leveling delay menambah jarak di depan task, setelah tuntutan predecessor. */
  private static long level(Task t, long date) {
    return t.levelingDelay > 0 && !t.isStarted() ? date + t.levelingDelay : date;
  }

  /** Mulai yang membuat task selesai pada tanggal tertentu. */
  private static long backFrom(Task t, long end, long duration) {
    return duration == 0 ? snap(t, end) : t.calendar.add(end, -duration);
  }

  /** Milestone boleh berada di akhir jam kerja; task biasa pindah ke jam kerja berikutnya. */
  private static long snap(Task t, long date) {
    if (t.milestone && t.calendar.isWorkingInstant(date)) return date;
    return t.calendar.nextStart(date);
  }

  private static long advance(Task t, long from, long duration) {
    return duration == 0 ? from : t.calendar.add(from, duration);
  }

  // ---------------------------------------------------------------- simulasi

  /**
   * Hitung ulang seluruh jadwal.
   *
   * @param changed task yang durasinya diubah, atau null
   * @param extra tambahan durasi dalam detik kerja; negatif untuk mempercepat
   * @param soften lunakkan tanggal yang dipaksakan: hard constraint dan task manual
   */
  public Dates simulate(Task changed, long extra, boolean soften) {
    Dates d = new Dates(base.start().clone(), base.finish().clone(), base.anchor().clone(), changed, extra);
    for (int i : order) {
      Task t = tasks.get(i);
      long duration = span[i] + (t == changed ? extra : 0);
      long held = base.anchor()[i];
      if (t.isComplete() || t.external || (t.manual && !soften)) {
        if (t == changed) d.finish()[i] = advance(t, held, duration);
        continue;
      }
      long from = compute(t, demanded(t, duration, d), duration, soften).start;
      boolean released = soften && (t.manual || t.constraint.hard);
      if (offset[i] > TOLERANCE && !(soften && t.constraint.hard)) {
        from = Math.max(from, held);
      } else if (offset[i] < -TOLERANCE && !released) {
        from = t.calendar.add(from, offset[i]);
      }
      if (t != changed && Math.abs(t.calendar.work(from, held)) <= TOLERANCE) continue;
      if (!t.isInProgress()) d.start()[i] = from;
      d.anchor()[i] = from;
      d.finish()[i] = advance(t, from, duration);
    }
    return d;
  }

  // ---------------------------------------------------------------- tampilan

  /** Tanggal, kelonggaran link, dan penggerak setiap task pada satu versi jadwal. */
  public final class View {
    private final Dates dates;
    private final long[][] slack;
    private final List<List<Driver>> drivers = new ArrayList<>();

    private View(Dates dates, boolean soften) {
      this.dates = dates;
      this.slack = new long[tasks.size()][];
      for (Task t : tasks) {
        int i = t.index;
        slack[i] = new long[edges[i].length];
        if (!t.inNetwork()) {
          drivers.add(List.of());
          continue;
        }
        for (int k = 0; k < slack[i].length; k++) {
          long s = t.calendar.work(implied(edges[i][k], t, span[i], dates), dates.anchor()[i]);
          slack[i][k] = Math.abs(s) <= TOLERANCE ? 0 : s;
        }
        drivers.add(findDrivers(t, soften));
      }
    }

    private List<Driver> findDrivers(Task t, boolean soften) {
      if (t.isComplete()) return List.of(Driver.of(Driver.Kind.COMPLETE));
      if (t.external) return List.of(Driver.of(Driver.Kind.EXTERNAL));
      List<Driver> out = new ArrayList<>();
      for (int k = 0; k < edges[t.index].length; k++) {
        // Slack negatif: predecessor menuntut lebih lambat, tetapi tanggal dipaksa lebih awal.
        if (edges[t.index][k].live && slack[t.index][k] <= 0) {
          out.add(new Driver(Driver.Kind.LINK, edges[t.index][k].link));
        }
      }
      if (t.isInProgress()) {
        out.add(Driver.of(Driver.Kind.IN_PROGRESS));
        return out;
      }
      long from = dates.anchor()[t.index];
      if (edges[t.index].length == 0 && from <= snap(t, schedule.start)) {
        // Tanggal tetap yang sama dengan awal proyek tidak menahan apa pun.
        return List.of(Driver.of(Driver.Kind.PROJECT_START));
      }
      Computed c = compute(t, demanded(t, span[t.index], dates), span[t.index], soften);
      if (c.byConstraint) out.add(Driver.of(Driver.Kind.CONSTRAINT));
      if (t.levelingDelay > 0) out.add(Driver.of(Driver.Kind.LEVELING));
      if (t.calendar.work(c.start, from) > TOLERANCE) {
        out.add(Driver.of(t.manual ? Driver.Kind.MANUAL : Driver.Kind.UNEXPLAINED));
      } else if (out.isEmpty()) {
        out.add(Driver.of(t.manual ? Driver.Kind.MANUAL : Driver.Kind.PROJECT_START));
      }
      return out;
    }

    public long start(Task t) {
      return dates.start()[t.index];
    }

    public long finish(Task t) {
      return dates.finish()[t.index];
    }

    /** Apa yang menentukan tanggal mulai task. */
    public List<Driver> drivers(Task t) {
      return drivers.get(t.index);
    }

    /** Kelonggaran link dalam detik kerja; negatif berarti logika dilanggar. */
    long slack(Task t, int edge) {
      return slack[t.index][edge];
    }

    /** Pelanggaran logika terbesar pada sebuah task dalam detik kerja (0 bila terpenuhi). */
    long violation(Task t) {
      long worst = 0;
      for (int k = 0; k < slack[t.index].length; k++) {
        if (edges[t.index][k].live) worst = Math.min(worst, slack[t.index][k]);
      }
      return -worst;
    }

    /** Hari kerja yang dituntut logika melebihi tanggal yang dipakai. */
    public double violationDays(Task t) {
      return violation(t) / (double) t.calendar.typicalDaySeconds();
    }

    /** Kelonggaran link langsung dalam hari kerja, atau null bila link tidak berlaku lagi. */
    public Double slackDays(Link link) {
      Task t = link.succ;
      for (int k = 0; k < edges[t.index].length; k++) {
        Edge e = edges[t.index][k];
        if (e.link == link && e.via == null) {
          return e.live ? slack[t.index][k] / (double) t.calendar.typicalDaySeconds() : null;
        }
      }
      return null;
    }

    /**
     * Untuk link yang berpangkal di summary: jarak anak ke ujung summary dalam hari kerja. Pada link
     * dari start, hanya anak paling awal yang berpengaruh sehingga anak lain bernilai tak hingga.
     */
    double behindSummary(Task p, Link l) {
      if (!l.pred.summary) return 0;
      boolean end = l.type.fromFinish();
      long edge = NONE;
      for (Task c : sources(l.pred)) {
        long v = end ? finish(c) : start(c);
        edge = edge == NONE ? v : end ? Math.max(edge, v) : Math.min(edge, v);
      }
      long gap = end ? schedule.calendar.work(finish(p), edge) : schedule.calendar.work(edge, start(p));
      if (gap <= TOLERANCE) return 0;
      return end ? schedule.days(gap) : Double.POSITIVE_INFINITY;
    }
  }

  // ---------------------------------------------------------------- akses hasil

  public Schedule schedule() {
    return schedule;
  }

  /** Jadwal seperti tersimpan di file. */
  public View file() {
    return file;
  }

  /** Jadwal menurut logikanya, tanpa tanggal yang dipaksakan. */
  public View logic() {
    return logic;
  }

  /** True bila tanggal mulai hasil hitung ulang sama dengan tanggal di file. */
  public boolean isMatched(Task t) {
    return matched[t.index];
  }

  /** Selisih tanggal file terhadap logika dalam detik kerja; positif berarti file lebih lambat. */
  public long offset(Task t) {
    return offset[t.index];
  }

  /** True bila task digeser lebih lambat oleh ALAP, langsung atau lewat predecessor-nya. */
  public boolean isAlapShifted(Task t) {
    return alapShifted[t.index];
  }

  /** Task yang harus dilepas dari lingkaran logika agar jaringan dapat dihitung. */
  public List<Task> cyclicTasks() {
    return cyclic;
  }

  /** Pekerjaan yang sudah lewat tidak bisa lagi menggeser penerusnya. */
  static boolean canDrive(Task p, Link l) {
    return !p.isComplete() && (l.type.fromFinish() || !p.isStarted());
  }

  /** True bila ada pekerjaan lain yang menunggu task ini selesai. */
  public boolean hasFollower(Task t) {
    return outgoing.get(t.index).stream()
        .anyMatch(o -> o.edge().live && o.edge().link.type.fromFinish() && !o.succ().isComplete());
  }

  /** True bila {@code to} dapat dicapai dari {@code from} dengan mengikuti successor. */
  public boolean reaches(Task from, Task to) {
    boolean[] seen = new boolean[tasks.size()];
    ArrayDeque<Task> queue = new ArrayDeque<>(List.of(from));
    seen[from.index] = true;
    while (!queue.isEmpty()) {
      Task t = queue.poll();
      if (t == to) return true;
      for (Outgoing o : outgoing.get(t.index)) {
        if (!seen[o.succ().index]) {
          seen[o.succ().index] = true;
          queue.add(o.succ());
        }
      }
    }
    return false;
  }

  int[] order() {
    return order;
  }

  long span(Task t) {
    return span[t.index];
  }

  Edge[] edges(Task t) {
    return edges[t.index];
  }

  List<Outgoing> outgoing(Task t) {
    return outgoing.get(t.index);
  }
}

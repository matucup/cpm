package io.github.matucup.cpm.engine;

import io.github.matucup.cpm.model.Link;
import io.github.matucup.cpm.model.Task;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Critical path sebenarnya: rangkaian task yang menggerakkan tanggal selesai sebuah target, ditelusuri
 * mundur lewat link yang kelonggarannya nol pada {@link Engine#logic() jadwal menurut logika}.
 *
 * <p>Berbeda dari flag Critical di MS Project yang hanya memeriksa Total Slack, sehingga ikut terpengaruh
 * deadline, constraint, ALAP, dan kalender.
 */
public final class CriticalPath {
  /** Nilai float untuk task yang tidak punya jalur ke target. */
  public static final double UNCONNECTED = Double.POSITIVE_INFINITY;
  /** Di bawah ini (sekitar lima menit) dianggap nol. */
  private static final double ZERO = 0.011;

  private final Engine engine;
  private final Engine.View view;
  private final Task target;
  private final double[] pathFloat;
  private final List<Task> path = new ArrayList<>();
  private final Set<Link> drivingLinks = new LinkedHashSet<>();
  private final List<Task> origins = new ArrayList<>();

  public CriticalPath(Engine engine, Task target) {
    this.engine = engine;
    this.view = engine.logic();
    this.target = target;
    this.pathFloat = new double[engine.schedule().tasks.size()];
    Arrays.fill(pathFloat, UNCONNECTED);
    if (target != null) trace();
  }

  /**
   * Titik selesai proyek: task terakhir yang belum selesai dan tidak ditunggu pekerjaan lain, dengan
   * mengutamakan milestone penutup.
   */
  public static Task projectCompletion(Engine engine) {
    Comparator<Task> latest = Comparator.<Task, Boolean>comparing(t -> !t.isComplete())
        .thenComparing(t -> !t.loe)
        .thenComparing(t -> !engine.hasFollower(t))
        .thenComparingLong(engine.logic()::finish)
        .thenComparing(t -> !t.preds.isEmpty())
        .thenComparing(t -> t.milestone)
        .thenComparingInt(t -> t.id);
    return engine.schedule().tasks.stream().filter(t -> t.inNetwork() && !t.external).max(latest)
        .orElse(null);
  }

  private void trace() {
    pathFloat[target.index] = 0;
    int[] order = engine.order();
    List<Task> tasks = engine.schedule().tasks;
    for (int k = order.length - 1; k >= 0; k--) {
      Task t = tasks.get(order[k]);
      if (pathFloat[t.index] == UNCONNECTED) continue;
      Edge[] edges = engine.edges(t);
      for (int i = 0; i < edges.length; i++) {
        if (!edges[i].live) continue;
        Link l = edges[i].link;
        double linkFloat = linkFloat(t, i);
        for (Task p : Engine.sources(l.pred)) {
          if (!Engine.canDrive(p, l)) continue;
          double f = pathFloat[t.index] + linkFloat + view.behindSummary(p, l);
          if (f < pathFloat[p.index]) pathFloat[p.index] = f;
        }
      }
    }
    for (Task t : tasks) {
      if (isOnPath(t)) path.add(t);
    }
    path.sort(Comparator.<Task>comparingLong(view::start).thenComparingLong(view::finish)
        .thenComparingInt(t -> t.id));
    for (Task t : path) findOrigin(t);
  }

  /** Jarak link terhadap link yang paling menekan, dalam hari kerja; tidak pernah negatif. */
  private double linkFloat(Task t, int edge) {
    return (view.slack(t, edge) + view.violation(t)) / (double) t.calendar.typicalDaySeconds();
  }

  private void findOrigin(Task t) {
    boolean driven = false;
    Edge[] edges = engine.edges(t);
    for (int i = 0; i < edges.length; i++) {
      if (!edges[i].live || linkFloat(t, i) > ZERO) continue;
      Link l = edges[i].link;
      for (Task p : Engine.sources(l.pred)) {
        if (isOnPath(p) && Engine.canDrive(p, l) && view.behindSummary(p, l) <= ZERO) {
          drivingLinks.add(l);
          driven = true;
        }
      }
    }
    if (!driven) origins.add(t);
  }

  public Task target() {
    return target;
  }

  /** Task yang belum selesai di jalur kritis, terurut menurut tanggal. */
  public List<Task> path() {
    return path;
  }

  public boolean isOnPath(Task t) {
    return t.inNetwork() && !t.isComplete() && pathFloat[t.index] <= ZERO;
  }

  /** Berapa hari kerja task boleh mundur sebelum menggeser target; tak hingga bila tidak tersambung. */
  public double pathFloat(Task t) {
    return pathFloat[t.index];
  }

  public Set<Link> drivingLinks() {
    return drivingLinks;
  }

  /** Task di pangkal jalur, yaitu yang tidak digerakkan task kritis lain. */
  public List<Task> origins() {
    return origins;
  }

  /** Task yang belum selesai dengan kelonggaran di atas nol sampai batas, terurut dari yang tersempit. */
  public List<Task> nearCritical(double maxDays) {
    return engine.schedule().tasks.stream()
        .filter(t -> t.inNetwork() && !t.isComplete() && !isOnPath(t) && pathFloat[t.index] <= maxDays)
        .sorted(Comparator.<Task>comparingDouble(t -> pathFloat[t.index]).thenComparingLong(view::start))
        .toList();
  }

  /** Penjelasan mengapa pangkal jalur dimulai pada tanggal tersebut. */
  public Driver.Kind originKind(Task origin) {
    Driver.Kind best = null;
    for (Driver d : view.drivers(origin)) {
      if (d.kind() == Driver.Kind.LINK) return Driver.Kind.LINK;
      if (best == null) best = d.kind();
    }
    return best;
  }

  /** True bila pangkal jalur wajar: pekerjaan berjalan, awal proyek, atau dilepas predecessor selesai. */
  public boolean isSoundOrigin(Task origin) {
    Driver.Kind kind = originKind(origin);
    return kind == Driver.Kind.IN_PROGRESS || kind == Driver.Kind.PROJECT_START
        || kind == Driver.Kind.LINK;
  }

  /**
   * True bila ada rangkaian logika utuh sampai target: berpangkal pada pekerjaan yang wajar, atau pada
   * tanggal yang tidak lebih dari satu hari setelah {@code now}.
   */
  public boolean isContinuous(long now) {
    return origins.stream().anyMatch(o -> isSoundOrigin(o)
        || engine.schedule().days(engine.schedule().calendar.work(now, view.start(o))) <= 1);
  }
}

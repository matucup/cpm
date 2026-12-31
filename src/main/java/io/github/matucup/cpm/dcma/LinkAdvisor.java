package io.github.matucup.cpm.dcma;

import static io.github.matucup.cpm.dcma.Text.date;
import static io.github.matucup.cpm.dcma.Text.ref;

import io.github.matucup.cpm.engine.CriticalPath;
import io.github.matucup.cpm.engine.Engine;
import io.github.matucup.cpm.model.Task;
import java.util.List;

/**
 * Mengusulkan predecessor atau successor untuk task yang logikanya kosong: pekerjaan yang waktunya
 * berdekatan, dimulai dari WBS yang sama, dan tidak menimbulkan logika melingkar. Bila tidak ada yang
 * cukup dekat, lebih baik tidak mengusulkan apa pun daripada menebak.
 */
final class LinkAdvisor {
  /** Jarak terjauh kandidat dalam hari kerja: di WBS yang sama, dan di luar WBS itu. */
  private static final double NEAR_SAME_WBS = 22;
  private static final double NEAR_ELSEWHERE = 5;

  private final Engine engine;
  private final Engine.View view;
  private final List<Task> candidates;
  /** Successor yang tersambung ke akhir proyek; menghubungkan ke task buntu tidak menyelesaikan apa pun. */
  private final List<Task> connected;
  private final Task completion;

  LinkAdvisor(Engine engine, CriticalPath path) {
    this.engine = engine;
    this.view = engine.file();
    this.completion = path.target();
    this.candidates = engine.schedule().tasks.stream()
        .filter(t -> t.inNetwork() && !t.loe && !t.external).toList();
    this.connected = candidates.stream()
        .filter(t -> !t.isStarted() && !Double.isInfinite(path.pathFloat(t))).toList();
  }

  String predecessorAdvice(Task t) {
    Task c = nearest(t, candidates, true);
    if (c == null) {
      return "Tidak ada kandidat predecessor yang waktunya berdekatan. Tentukan pekerjaan yang menjadi prasyaratnya, "
          + "atau hubungkan ke milestone awal proyek.";
    }
    return "Kandidat predecessor: " + ref(c) + where(t, c) + ", selesai " + date(view.finish(c))
        + ". Hubungkan FS bila memang prasyarat.";
  }

  String successorAdvice(Task t) {
    Task c = nearest(t, connected, false);
    if (c != null) {
      return "Kandidat successor: " + ref(c) + where(t, c) + ", mulai " + date(view.start(c))
          + ". Hubungkan FS bila memang membutuhkan hasil task ini.";
    }
    return completion == null || completion == t ? "Hubungkan ke milestone penutup proyek."
        : "Bila tidak ada pekerjaan yang menunggu hasilnya, hubungkan ke akhir proyek, " + ref(completion) + ".";
  }

  private static String where(Task t, Task c) {
    return c.parent != null && c.parent == t.parent ? " (WBS yang sama)" : "";
  }

  private Task nearest(Task t, List<Task> pool, boolean before) {
    Task scope = t.parent;
    while (true) {
      Task best = null;
      double bestGap = scope != null && scope == t.parent ? NEAR_SAME_WBS : NEAR_ELSEWHERE;
      for (Task c : pool) {
        if (c == t || (scope != null && !c.isDescendantOf(scope))) continue;
        double gap = before ? gapDays(view.finish(c), view.start(t)) : gapDays(view.finish(t), view.start(c));
        if (gap < 0 || !improves(t, c, gap, best, bestGap)) continue;
        if (before ? engine.reaches(t, c) : engine.reaches(c, t)) continue;
        best = c;
        bestGap = gap;
      }
      if (best != null || scope == null) return best;
      scope = scope.parent;
    }
  }

  private static boolean improves(Task t, Task c, double gap, Task best, double bestGap) {
    if (best == null) return gap <= bestGap;
    if (Math.abs(gap - bestGap) > 0.01) return gap < bestGap;
    return Math.abs(c.id - t.id) < Math.abs(best.id - t.id);
  }

  private double gapDays(long from, long to) {
    return from > to ? -1 : engine.schedule().days(engine.schedule().calendar.work(from, to));
  }
}

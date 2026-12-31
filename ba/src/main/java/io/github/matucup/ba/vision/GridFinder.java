package io.github.matucup.ba.vision;

import io.github.matucup.ba.table.Box;
import io.github.matucup.ba.vision.Rule.Segment;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Menemukan tabel dari garis-garisnya. Cara ini sama untuk PDF digital dan pindaian, dan tidak bergantung pada AI:
 * letak baris dan kolom harus pasti, karena salah kolom berarti salah hitung.
 */
public final class GridFinder {
  /**
   * Bagian garis yang harus bertinta. Garis pudar dicari dengan ambang yang sangat peka, sehingga sederet huruf kecil
   * pun mulai mirip garis; karena itu garis pudar harus nyaris tidak terputus.
   */
  private static final double SOLID = 0.75;
  private static final double FAINT_SOLID = 0.92;

  private final Ink ink;
  /** Tinta beserta garis pudar, terpisah untuk garis mendatar dan garis tegak. */
  private final Ink flat;
  private final Ink upright;
  private final int dpi;

  private GridFinder(Ink ink, int dpi) {
    this.ink = ink;
    this.flat = ink.withFaintRules(true);
    this.upright = ink.withFaintRules(false);
    this.dpi = dpi;
  }

  /** Tabel di halaman, dari atas ke bawah. {@code ink} dibersihkan dari garis tabel supaya tinggal tulisannya. */
  public static List<Grid> find(Ink ink, int dpi) {
    return new GridFinder(ink, dpi).run();
  }

  private int px(double inch) {
    return Math.max(1, (int) Math.round(inch * dpi));
  }

  private List<Grid> run() {
    List<Segment> across = segments(ink, px(0.4), SOLID);
    across.addAll(segments(flat, px(0.4), FAINT_SOLID));
    List<Segment> down = segments(ink.transposed(), px(0.28), SOLID);
    down.addAll(segments(upright.transposed(), px(0.28), FAINT_SOLID));
    List<Frame> frames = frames(across, down);
    List<Skeleton> skeletons = new ArrayList<>();
    List<Frame> tables = new ArrayList<>();
    for (Frame f : frames) {
      Skeleton s = skeleton(f);
      if (s == null) continue;
      skeletons.add(s);
      tables.add(f);
    }
    // Garis dihapus setelah semua kerangka selesai, karena pemeriksaan tepi sel masih membutuhkannya. Yang dihapus
    // hanya garis yang membentuk tabel: deretan angka tebal yang rapat bisa mirip garis, dan menghapusnya berarti
    // menghilangkan angka.
    for (Frame f : tables) {
      erase(f.across, true);
      erase(f.down, false);
    }
    List<Grid> out = new ArrayList<>();
    for (Skeleton s : skeletons) {
      Grid g = s.fill();
      if (g != null) out.add(g);
    }
    out.sort(Comparator.comparingInt((Grid g) -> g.box.y0()).thenComparingInt(g -> g.box.x0()));
    return out;
  }

  // ---------------------------------------------------------------- garis

  private record Run(int line, int from, int to, int ink) {}

  /** Garis mendatar: deretan piksel bertinta yang panjang dan tipis. Untuk garis tegak, gambarnya ditranspos dulu. */
  private List<Segment> segments(Ink g, int minLength, double solid) {
    int gap = px(0.012);
    List<Run> runs = new ArrayList<>();
    int[] rowStart = new int[g.h + 1];
    for (int y = 0; y < g.h; y++) {
      rowStart[y] = runs.size();
      int start = -1;
      int last = -1;
      int n = 0;
      for (int x = 0; x < g.w; x++) {
        if (!g.on[y * g.w + x]) continue;
        if (start >= 0 && x - last - 1 > gap) {
          add(runs, y, start, last, n, minLength, solid);
          start = -1;
        }
        if (start < 0) {
          start = x;
          n = 0;
        }
        last = x;
        n++;
      }
      if (start >= 0) add(runs, y, start, last, n, minLength, solid);
    }
    rowStart[g.h] = runs.size();

    int[] parent = new int[runs.size()];
    Arrays.setAll(parent, i -> i);
    for (int y = 1; y < g.h; y++) {
      for (int i = rowStart[y]; i < rowStart[y + 1]; i++) {
        for (int back = 1; back <= 2 && y - back >= 0; back++) {
          for (int j = rowStart[y - back]; j < rowStart[y - back + 1]; j++) {
            if (runs.get(i).from <= runs.get(j).to + gap && runs.get(j).from <= runs.get(i).to + gap) union(parent, i,
                j);
          }
        }
      }
    }
    Map<Integer, List<Run>> groups = new HashMap<>();
    for (int i = 0; i < runs.size(); i++) groups.computeIfAbsent(root(parent, i),
        k -> new ArrayList<>()).add(runs.get(i));
    List<Segment> out = new ArrayList<>();
    for (List<Run> group : groups.values()) {
      Segment s = segment(group);
      if (s != null) out.add(s);
    }
    return out;
  }

  private static void add(List<Run> runs, int y, int from, int to, int n, int minLength, double solid) {
    int length = to - from + 1;
    if (length >= minLength && n >= solid * length) runs.add(new Run(y, from, to, n));
  }

  private Segment segment(List<Run> runs) {
    int from = runs.stream().mapToInt(Run::from).min().orElse(0);
    int to = runs.stream().mapToInt(Run::to).max().orElse(0);
    long area = runs.stream().mapToLong(Run::ink).sum();
    long reach = runs.stream().mapToLong(r -> r.to - r.from + 1).sum();
    double thickness = area / (double) (to - from + 1);
    // Bidang gelap (logo, latar judul) bukan garis. Garis tebal selalu padat; yang tebal tetapi bercelah adalah
    // tulisan.
    if (thickness > px(0.045) || thickness > px(0.014) && area < 0.94 * reach) return null;
    int step = px(0.25);
    int n = Math.max(1, (to - from + step) / step);
    double[] sum = new double[n];
    double[] weight = new double[n];
    for (Run r : runs) {
      for (int i = (r.from - from) / step; i <= (r.to - from) / step; i++) {
        int overlap = Math.min(r.to, from + (i + 1) * step - 1) - Math.max(r.from, from + i * step) + 1;
        sum[i] += (double) r.line * overlap;
        weight[i] += overlap;
      }
    }
    double[] at = new double[n];
    double last = Double.NaN;
    for (int i = 0; i < n; i++) at[i] = last = weight[i] > 0 ? sum[i] / weight[i] : last;
    for (int i = n - 1; i >= 0; i--) at[i] = last = Double.isNaN(at[i]) ? last : at[i];
    return new Segment(from, to, at, step);
  }

  private void erase(List<Segment> segments, boolean across) {
    int thick = Math.max(1, px(0.008));
    for (Segment s : segments) {
      for (int p = s.from(); p <= s.to(); p++) {
        int q = (int) Math.round(s.at(p));
        // Hapus hanya tinta yang menyambung dengan garis, supaya angka yang menempel tidak ikut terpotong jauh.
        for (int d = 0; d <= 2 * thick + 1; d++) if (!wipe(across, p, q + d) && d > thick) break;
        for (int d = 1; d <= 2 * thick + 1; d++) if (!wipe(across, p, q - d) && d > thick) break;
      }
    }
  }

  private boolean wipe(boolean across, int p, int q) {
    int x = across ? p : q;
    int y = across ? q : p;
    if (!ink.at(x, y)) return false;
    ink.on[y * ink.w + x] = false;
    return true;
  }

  private static int root(int[] parent, int i) {
    int r = i;
    while (parent[r] != r) r = parent[r];
    while (parent[i] != r) {
      int next = parent[i];
      parent[i] = r;
      i = next;
    }
    return r;
  }

  private static void union(int[] parent, int a, int b) {
    parent[root(parent, a)] = root(parent, b);
  }

  // ---------------------------------------------------------------- kerangka

  private record Frame(List<Segment> across, List<Segment> down) {}

  /** Garis yang saling bersentuhan membentuk satu tabel. */
  private List<Frame> frames(List<Segment> across, List<Segment> down) {
    int slack = px(0.05);
    int n = across.size();
    int[] parent = new int[n + down.size()];
    Arrays.setAll(parent, i -> i);
    for (int i = 0; i < n; i++) {
      Segment a = across.get(i);
      for (int j = 0; j < down.size(); j++) {
        Segment d = down.get(j);
        double x = d.at(a.mean());
        double y = a.at(x);
        if (x >= a.from() - slack && x <= a.to() + slack && y >= d.from() - slack && y <= d.to() + slack) {
          union(parent, i, n + j);
        }
      }
    }
    Map<Integer, Frame> groups = new HashMap<>();
    for (int i = 0; i < parent.length; i++) {
      Frame f = groups.computeIfAbsent(root(parent, i), k -> new Frame(new ArrayList<>(), new ArrayList<>()));
      if (i < n) f.across.add(across.get(i));
      else f.down.add(down.get(i - n));
    }
    return groups.values().stream().filter(f -> f.across.size() >= 2 && f.down.size() >= 2).toList();
  }

  private Skeleton skeleton(Frame f) {
    double same = dpi * 0.03;
    List<Rule> ys = Rule.cluster(f.across, same);
    List<Rule> xs = Rule.cluster(f.down, same);
    // Tabel tanpa garis tepi: batasnya diambil dari ujung garis yang melewatinya.
    double left = f.across.stream().mapToInt(Segment::from).min().orElse(0);
    double right = f.across.stream().mapToInt(Segment::to).max().orElse(0);
    double top = f.down.stream().mapToInt(Segment::from).min().orElse(0);
    double bottom = f.down.stream().mapToInt(Segment::to).max().orElse(0);
    double open = dpi * 0.12;
    if (xs.get(0).mean() - left > open) xs.add(0, Rule.implied(left));
    if (right - xs.get(xs.size() - 1).mean() > open) xs.add(Rule.implied(right));
    if (ys.get(0).mean() - top > open) ys.add(0, Rule.implied(top));
    if (bottom - ys.get(ys.size() - 1).mean() > open) ys.add(Rule.implied(bottom));
    thin(ys, dpi * 0.045);
    thin(xs, dpi * 0.06);
    int rows = ys.size() - 1;
    int cols = xs.size() - 1;
    if (rows < 2 || cols < 2) return null;
    return new Skeleton(xs, ys, merge(xs, ys, rows, cols));
  }

  /** Garis ganda dianggap satu. */
  private static void thin(List<Rule> rules, double closest) {
    for (int i = 1; i < rules.size();) {
      if (rules.get(i).mean() - rules.get(i - 1).mean() < closest) rules.remove(i == rules.size() - 1 ? i - 1 : i);
      else i++;
    }
  }

  /** Sel bertetangga yang tidak dipisahkan garis disatukan. Hasil: nomor kelompok tiap sel dasar. */
  private int[] merge(List<Rule> xs, List<Rule> ys, int rows, int cols) {
    int[] parent = new int[rows * cols];
    Arrays.setAll(parent, i -> i);
    for (int c = 0; c + 1 < cols; c++) {
      boolean[] closed = edges(xs.get(c + 1), ys, false);
      for (int r = 0; r < rows; r++) if (!closed[r]) union(parent, r * cols + c, r * cols + c + 1);
    }
    for (int r = 0; r + 1 < rows; r++) {
      boolean[] closed = edges(ys.get(r + 1), xs, true);
      for (int c = 0; c < cols; c++) if (!closed[c]) union(parent, r * cols + c, (r + 1) * cols + c);
    }
    int[] group = new int[parent.length];
    Arrays.setAll(group, i -> root(parent, i));
    // Kelompok yang tidak berbentuk persegi berarti ada garis yang putus; biarkan terpisah.
    Map<Integer, int[]> extent = new HashMap<>();
    for (int i = 0; i < group.length; i++) {
      int r = i / cols;
      int c = i % cols;
      int[] e = extent.computeIfAbsent(group[i], k -> new int[] {r, c, r, c, 0});
      e[0] = Math.min(e[0], r);
      e[1] = Math.min(e[1], c);
      e[2] = Math.max(e[2], r);
      e[3] = Math.max(e[3], c);
      e[4]++;
    }
    int[] result = new int[group.length];
    for (int i = 0; i < group.length; i++) {
      int[] e = extent.get(group[i]);
      result[i] = (e[2] - e[0] + 1) * (e[3] - e[1] + 1) == e[4] ? group[i] : i;
    }
    return regroup(result, group, extent, cols);
  }

  /** Untuk kelompok yang tidak persegi, sel sebaris yang menyatu tetap digabung ke samping. */
  private static int[] regroup(int[] result, int[] group, Map<Integer, int[]> extent, int cols) {
    int[] out = result.clone();
    for (int i = 0; i < out.length; i++) {
      int[] e = extent.get(group[i]);
      boolean square = (e[2] - e[0] + 1) * (e[3] - e[1] + 1) == e[4];
      if (!square && i % cols > 0 && group[i - 1] == group[i]) out[i] = out[i - 1];
    }
    return out;
  }

  /** Di bagian mana saja garis {@code rule} tergambar; satu jawaban untuk setiap jarak antara dua garis silangnya. */
  private boolean[] edges(Rule rule, List<Rule> crossing, boolean across) {
    boolean[] out = new boolean[crossing.size() - 1];
    double drawn = 0;
    double all = 0;
    for (int i = 0; i < out.length; i++) {
      out[i] = edge(rule, crossing.get(i), crossing.get(i + 1), across);
      double length = crossing.get(i + 1).mean() - crossing.get(i).mean();
      all += length;
      if (out[i]) drawn += length;
    }
    // Fotokopi kadang memudarkan satu garis di satu sel saja; tanpa ini dua baris data menyatu dan satu nilai hilang.
    for (int i = 0; drawn >= 0.6 * all && i < out.length; i++) {
      if (!out[i]) out[i] = traced(rule, crossing.get(i), crossing.get(i + 1), across);
    }
    return out;
  }

  /**
   * Apakah sedikitnya separuh garisnya masih terlihat. Huruf tidak ikut terhitung: goresannya melewati tebal garis, atau
   * jauh lebih pendek daripada sisa garis yang sebenarnya.
   */
  private boolean traced(Rule rule, Rule a, Rule b, boolean across) {
    Ink g = across ? flat : upright;
    double mid = rule.mean();
    int from = (int) Math.round(a.at(mid)) + px(0.012);
    int to = (int) Math.round(b.at(mid)) - px(0.012);
    int reach = Math.max(2, px(0.014));
    int clear = Math.max(3, px(0.02));
    for (int d = -reach; d <= reach; d++) {
      int hit = 0;
      int first = -1;
      int last = -1;
      for (int p = from; p <= to; p++) {
        if (!drawn(g, rule, p, d, across) || drawn(g, rule, p, d - clear, across)
            || drawn(g, rule, p, d + clear, across)) continue;
        hit++;
        if (first < 0) first = p;
        last = p;
      }
      if (hit >= 0.5 * (to - from + 1) && last - first >= px(0.2)) return true;
    }
    return false;
  }

  /**
   * Apakah garis {@code rule} benar-benar tergambar di antara dua batas. Goresan huruf bisa kebetulan berada di tempat
   * yang sama, jadi tintanya harus lurus, nyaris tidak terputus, dan tidak mengambang di antara kedua batas itu.
   */
  private boolean edge(Rule rule, Rule a, Rule b, boolean across) {
    double mid = rule.mean();
    int start = (int) Math.round(a.at(mid));
    int end = (int) Math.round(b.at(mid));
    if (end - start - 2 * px(0.012) < 3) return true;
    return edge(ink, 0.7, rule, start, end, across) || edge(across ? flat : upright, FAINT_SOLID, rule, start, end, across);
  }

  private boolean edge(Ink g, double solid, Rule rule, int start, int end, boolean across) {
    int inset = px(0.012);
    int from = start + inset;
    int to = end - inset;
    int reach = Math.max(2, px(0.014));
    double best = 0;
    int offset = 0;
    for (int d = -reach; d <= reach; d++) {
      int hit = 0;
      for (int p = from; p <= to; p++) if (drawn(g, rule, p, d, across)) hit++;
      double share = hit / (double) (to - from + 1);
      if (share > best) {
        best = share;
        offset = d;
      }
    }
    if (best < solid) return false;
    int touch = Math.max(1, px(0.008));
    return rule.spans(start + touch, end - touch) || !floating(g, rule, start, end, offset, across);
  }

  private static boolean drawn(Ink g, Rule rule, int p, int offset, boolean across) {
    int q = (int) Math.round(rule.at(p)) + offset;
    return across ? g.at(p, q) || g.at(p, q + 1) : g.at(q, p) || g.at(q + 1, p);
  }

  /** Huruf "I" di judul gabungan bisa jatuh tepat di batas kolom; bedanya, huruf tidak menyentuh garis di ujungnya. */
  private boolean floating(Ink g, Rule rule, int start, int end, int offset, boolean across) {
    int gap = Math.max(2, px(0.007));
    return gap(g, rule, start, end, 1, offset, across) >= gap && gap(g, rule, end, start, -1, offset, across) >= gap;
  }

  /** Lebar celah kosong tepat setelah garis batas di {@code from}, ke arah {@code step}. */
  private static int gap(Ink g, Rule rule, int from, int to, int step, int offset, boolean across) {
    int p = from;
    while (p != to && drawn(g, rule, p, offset, across)) p += step;
    int n = 0;
    while (p != to && !drawn(g, rule, p, offset, across)) {
      p += step;
      n++;
    }
    return n;
  }

  /** Kerangka tabel yang isinya belum dilihat. */
  private final class Skeleton {
    private final List<Rule> xs;
    private final List<Rule> ys;
    private final int[] group;
    private final int rows;
    private final int cols;

    Skeleton(List<Rule> xs, List<Rule> ys, int[] group) {
      this.xs = xs;
      this.ys = ys;
      this.group = group;
      this.rows = ys.size() - 1;
      this.cols = xs.size() - 1;
    }

    Grid fill() {
      Map<Integer, int[]> extent = new TreeMap<>();
      for (int i = 0; i < group.length; i++) {
        int r = i / cols;
        int c = i % cols;
        int[] e = extent.computeIfAbsent(group[i], k -> new int[] {r, c, r + 1, c + 1});
        e[0] = Math.min(e[0], r);
        e[1] = Math.min(e[1], c);
        e[2] = Math.max(e[2], r + 1);
        e[3] = Math.max(e[3], c + 1);
      }
      List<Grid.Slot> slots = new ArrayList<>();
      int margin = px(0.012);
      for (int[] e : extent.values()) {
        double my = (ys.get(e[0]).mean() + ys.get(e[2]).mean()) / 2;
        double mx = (xs.get(e[1]).mean() + xs.get(e[3]).mean()) / 2;
        Box box = new Box((int) Math.round(xs.get(e[1]).at(my)), (int) Math.round(ys.get(e[0]).at(mx)),
            (int) Math.round(xs.get(e[3]).at(my)) + 1, (int) Math.round(ys.get(e[2]).at(mx)) + 1).clamp(ink.w, ink.h);
        Box inner = new Box(box.x0() + margin, box.y0() + margin, box.x1() - margin, box.y1() - margin);
        List<Box> lines = inner.width() < 3 || inner.height() < 3 ? List.of() : ink.lines(inner, dpi);
        slots.add(new Grid.Slot(e[0], e[1], e[2], e[3], box, lines));
      }
      slots.sort(Comparator.comparingInt(Grid.Slot::r0).thenComparingInt(Grid.Slot::c0));
      long filled = slots.stream().filter(s -> !s.empty()).count();
      if (filled < 4) return null;
      Box all = slots.stream().map(Grid.Slot::box).reduce(Box::union).orElseThrow();
      return new Grid(rows, cols, all, slots);
    }
  }
}

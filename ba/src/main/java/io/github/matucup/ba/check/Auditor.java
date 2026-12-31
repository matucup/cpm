package io.github.matucup.ba.check;

import io.github.matucup.ba.check.Finding.Kind;
import io.github.matucup.ba.check.Finding.Ref;
import io.github.matucup.ba.check.Finding.Trust;
import io.github.matucup.ba.check.Relation.Verdict;
import io.github.matucup.ba.table.Cell;
import io.github.matucup.ba.table.Column;
import io.github.matucup.ba.table.Num;
import io.github.matucup.ba.table.Numbers;
import io.github.matucup.ba.table.Outline;
import io.github.matucup.ba.table.Role;
import io.github.matucup.ba.table.Role.Basis;
import io.github.matucup.ba.table.Role.Measure;
import io.github.matucup.ba.table.Role.Period;
import io.github.matucup.ba.table.Row;
import io.github.matucup.ba.table.Table;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Memeriksa perhitungan sebuah tabel. Seluruhnya hitungan biasa tanpa AI, jadi hasilnya selalu sama untuk angka yang
 * sama.
 */
public final class Auditor {
  private final Table t;
  private final Map<Cell, Ref> places = new HashMap<>();
  private final List<String> notes = new ArrayList<>();
  /** Penjelasan untuk rumus yang meleset di hampir semua baris. */
  private final Map<String, String> systematic = new HashMap<>();

  private Auditor(Table t) {
    this.t = t;
    for (Row r : t.rows) {
      for (int c = 0; c < r.cells.size(); c++) if (r.cell(c) != null) places.put(r.cell(c), new Ref(r.index, c));
    }
  }

  /** Arti kolom harus sudah ditetapkan lebih dulu lewat {@code Headings.assign}. */
  public static Audit run(Table t) {
    Outline.build(t);
    settleBasis(t);
    return new Auditor(t).audit();
  }

  // ---------------------------------------------------------------- arti persentase

  /**
   * Judul seperti "Progres (%)" tidak menyebut persentase terhadap apa. Setiap kemungkinan dicoba, lalu dipilih yang
   * paling banyak cocok dengan angkanya.
   */
  private static void settleBasis(Table t) {
    Map<String, List<Column>> groups = new LinkedHashMap<>();
    for (Column c : t.columns) {
      if (c.pinned || c.role.measure() != Measure.PROGRESS || c.role.basis() != Basis.NONE) continue;
      groups.computeIfAbsent(c.role.variant() + "|" + c.role.part(), k -> new ArrayList<>()).add(c);
    }
    for (List<Column> group : groups.values()) {
      Basis best = Basis.NONE;
      int top = 0;
      for (Basis b : List.of(Basis.CONTRACT, Basis.ITEM, Basis.SECTION)) {
        // Persentase terhadap bagian jarang tidak disebut di judulnya, dan tafsir itu tidak bisa diuji lewat baris
        // total. Maka hanya dipakai bila dua tafsir lain tidak cocok sama sekali; bila tidak, kesalahan pada total
        // justru akan tersembunyi.
        if (clash(t, group, b) || b == Basis.SECTION && top > 0) continue;
        for (Column c : group) c.role = c.role.with(b);
        int score = score(t, group);
        if (score > top) {
          top = score;
          best = b;
        }
      }
      if (best == Basis.NONE) best = likely(t, group);
      for (Column c : group) c.role = c.role.with(best);
    }
  }

  /** Dua kolom tidak mungkin punya arti yang persis sama. */
  private static boolean clash(Table t, List<Column> group, Basis b) {
    for (Column c : group) {
      Role r = c.role.with(b);
      for (Column o : t.columns) if (!group.contains(o) && o.role.equals(r)) return true;
    }
    return false;
  }

  private static int score(Table t, List<Column> group) {
    Set<Cell> own = new HashSet<>();
    for (Row r : t.rows) for (Column c : group) if (r.cell(c.index) != null) own.add(r.cell(c.index));
    int score = 0;
    for (Relation r : Rulebook.build(t)) {
      if (r.rule.id().startsWith("kumulatif") || r.trivial() || r.cells().stream().noneMatch(own::contains)) continue;
      score += r.verdict() == Verdict.MATCH ? 1 : r.verdict() == Verdict.WRONG ? -1 : 0;
    }
    return score;
  }

  private static Basis likely(Table t, List<Column> group) {
    Column weight = t.columns.stream().filter(c -> c.role.is(Measure.WEIGHT, Period.NONE, Basis.CONTRACT)).findFirst()
        .orElse(null);
    if (weight == null) return clash(t, group, Basis.CONTRACT) ? Basis.ITEM : Basis.CONTRACT;
    for (Row r : t.rows) {
      Num w = r.number(weight.index);
      for (Column c : group) {
        Num v = r.number(c.index);
        if (w != null && v != null && v.toDouble() > w.toDouble() + v.half() + w.half()) return Basis.ITEM;
      }
    }
    return clash(t, group, Basis.CONTRACT) ? Basis.ITEM : Basis.CONTRACT;
  }

  // ---------------------------------------------------------------- pemeriksaan

  private Audit audit() {
    List<Relation> relations = screen(Rulebook.build(t, notes));
    List<Finding> findings = new ArrayList<>(broken());
    List<Relation> wrong = relations.stream().filter(r -> r.verdict() == Verdict.WRONG).toList();
    findings.addAll(blame(relations, wrong));
    for (Relation r : relations) if (r.verdict() == Verdict.NEAR) findings.add(rounding(r));
    findings.addAll(limits(findings));
    // Kesalahan hitung lebih dulu, lalu yang melewati batas, lalu yang hanya terbawa atau soal pembulatan.
    findings.sort(Comparator.comparing((Finding f) -> f.kind() == Kind.ROUNDING).thenComparing(Finding::consequence)
        .thenComparing(f -> f.kind() == Kind.LIMIT).thenComparingInt(Finding::row).thenComparingInt(Finding::column));

    int matched = 0;
    Map<String, int[]> byRule = new LinkedHashMap<>();
    Map<String, Relation> sample = new HashMap<>();
    for (Relation r : relations) {
      boolean ok = r.verdict() != Verdict.WRONG;
      if (ok) matched++;
      String key = r.rule.id() + "|" + r.column.index;
      int[] n = byRule.computeIfAbsent(key, k -> new int[2]);
      n[0]++;
      if (ok) n[1]++;
      sample.putIfAbsent(key, r);
    }
    List<Audit.RuleResult> rules = new ArrayList<>();
    byRule.forEach((k, n) -> {
      Relation r = sample.get(k);
      rules.add(new Audit.RuleResult(r.rule.text(), r.column.title(), n[0], n[1]));
    });

    // Sel yang paling dicurigai lebih dulu, supaya tetap ikut dibaca ulang bila jumlahnya dibatasi.
    Set<Cell> suspects = new LinkedHashSet<>();
    for (Finding f : findings) {
      Cell c = f.kind() == Kind.WRONG && f.row() >= 0 ? t.rows.get(f.row()).cell(f.column()) : null;
      if (c != null) suspects.add(c);
    }
    for (Relation r : wrong) suspects.addAll(r.cells());
    Set<Cell> tested = new HashSet<>();
    for (Relation r : relations) tested.addAll(r.cells());
    return new Audit(findings, rules, relations.size(), matched, notes, new ArrayList<>(suspects), tested);
  }

  /**
   * Memisahkan kesalahan di dokumen dari salah tafsir kolom. Bila sebuah rumus meleset di hampir semua baris, dicari
   * dulu rumus lain yang cocok.
   */
  private List<Relation> screen(List<Relation> all) {
    Map<String, List<Relation>> groups = new LinkedHashMap<>();
    for (Relation r : all) groups.computeIfAbsent(r.rule.id() + "|" + r.column.index, k -> new ArrayList<>()).add(r);
    Set<Cell> doubted = new HashSet<>();
    for (Relation r : all) {
      if (r.verdict() == Verdict.WRONG && r.rule.firm() && r.target != null) doubted.addAll(r.cells());
    }

    List<Relation> out = new ArrayList<>();
    for (Map.Entry<String, List<Relation>> e : groups.entrySet()) {
      List<Relation> group = e.getValue();
      List<Relation> wrong = group.stream().filter(r -> r.verdict() == Verdict.WRONG).toList();
      long match = group.stream().filter(r -> r.verdict() == Verdict.MATCH && !r.trivial()).count();
      if (wrong.isEmpty() || wrong.size() <= match || wrong.get(0).rule.id().startsWith("total")
          || wrong.get(0).rule.id().startsWith("induk")) {
        out.addAll(group);
        continue;
      }
      Substitute s = substitute(wrong);
      Column column = wrong.get(0).column;
      if (s != null && s.sameKind()) {
        systematic.put(e.getKey(), "Angka yang tertulis cocok bila dihitung memakai kolom “" + s.used.title()
            + "”, bukan “" + s.instead.title() + "”. Kemungkinan rumus di Excel menunjuk ke kolom yang salah.");
        out.addAll(group);
      } else if (!wrong.get(0).rule.firm() && match == 0 && wrong.stream().noneMatch(r -> doubted.contains(r.target))) {
        notes.add("Kolom “" + column.title() + "” tidak mengikuti rumus “" + wrong.get(0).rule.text()
            + "” di satu baris pun, jadi rumus itu tidak dipakai untuk menilainya. Periksa arti kolomnya bila ini keliru.");
      } else {
        out.addAll(group);
      }
    }
    return out;
  }

  /** Kolom pengganti yang membuat semua baris cocok. */
  private record Substitute(Column instead, Column used) {
    /** Benar bila keduanya ukuran yang sama tetapi beda versi atau periode: ciri rumus yang salah tunjuk kolom. */
    boolean sameKind() {
      return instead.role.measure() == used.role.measure() && instead.role.basis() == used.role.basis();
    }
  }

  private Substitute substitute(List<Relation> wrong) {
    Relation first = wrong.get(0);
    Substitute any = null;
    for (int i = 0; i < first.inputs.size(); i++) {
      if (first.inputs.size() > 3) break;
      Column instead = t.columns.get(places.get(first.inputs.get(i)).column());
      for (Column used : t.columns) {
        if (used == instead || used == first.column || !t.numeric(used.index)) continue;
        int match = 0;
        boolean fits = true;
        for (Relation r : wrong) {
          if (r.inputs.size() != first.inputs.size()) {
            fits = false;
            break;
          }
          Cell other = t.rows.get(places.get(r.inputs.get(i)).row()).cell(used.index);
          if (other == null || !Rulebook.usable(other.number())) {
            fits = false;
            break;
          }
          Relation changed = r.with(i, other);
          boolean sharp = changed.tolerance(false) < 0.002 * Math.abs(changed.expected().doubleValue());
          if (changed.verdict() != Verdict.MATCH) {
            fits = false;
            break;
          }
          if (sharp) match++;
        }
        if (!fits || match == 0 || match < wrong.size() / 2) continue;
        Substitute s = new Substitute(instead, used);
        if (s.sameKind()) return s;
        if (any == null) any = s;
      }
    }
    return any;
  }

  // ---------------------------------------------------------------- menunjuk sel yang salah

  /** Sel yang diduga salah, nilai yang seharusnya, dan hubungan-hubungan yang mendukung dugaan itu. */
  private record Suspect(Cell cell, BigDecimal value, List<Relation> support, int broken, boolean target) {}

  /**
   * Satu angka yang salah merusak setiap hubungan yang memakainya. Maka dicari sel yang, bila diperbaiki, menjelaskan
   * paling banyak hubungan yang gagal tanpa merusak hubungan yang sudah cocok.
   */
  private List<Finding> blame(List<Relation> all, List<Relation> wrong) {
    Map<Cell, List<Relation>> good = new HashMap<>();
    for (Relation r : all) {
      if (r.verdict() == Verdict.WRONG || r.trivial()) continue;
      for (Cell c : r.cells()) good.computeIfAbsent(c, k -> new ArrayList<>()).add(r);
    }
    List<Relation> open = new ArrayList<>(wrong);
    List<Finding> out = new ArrayList<>();
    List<double[]> shifts = new ArrayList<>();
    while (!open.isEmpty()) {
      Map<Cell, List<Relation>> bad = new HashMap<>();
      Set<Cell> order = new LinkedHashSet<>();
      for (Relation r : open) {
        for (Cell c : r.cells()) {
          bad.computeIfAbsent(c, k -> new ArrayList<>()).add(r);
          order.add(c);
        }
      }
      Suspect best = null;
      for (Cell c : order) {
        Suspect s = suspect(c, bad.get(c), good.getOrDefault(c, List.of()));
        if (s != null && (best == null || better(s, best))) best = s;
      }
      Relation only = best == null ? open.get(0) : best.support.get(0);
      if (best == null || best.support.size() == 1 && only.target == null) {
        // Jumlah yang seharusnya 100 meleset tanpa petunjuk lain: baris mana yang salah tidak bisa diketahui.
        best = new Suspect(only.target, only.expected(), List.of(only), 0, true);
      }
      out.add(finding(best, shifts));
      open.removeAll(best.support);
    }
    return consequences(out, shifts);
  }

  private static boolean better(Suspect a, Suspect b) {
    if (a.support.size() != b.support.size()) return a.support.size() > b.support.size();
    if (a.target != b.target) return a.target;
    return a.broken < b.broken;
  }

  private static Suspect suspect(Cell c, List<Relation> bad, List<Relation> good) {
    List<Relation> support = List.of();
    BigDecimal value = null;
    for (Relation r : bad) {
      BigDecimal v = r.solve(c);
      if (v == null) continue;
      List<Relation> agree = new ArrayList<>();
      for (Relation o : bad) {
        BigDecimal w = o.solve(c);
        if (w != null && Math.abs(w.subtract(v).doubleValue()) <= r.precision(c) + o.precision(c)) agree.add(o);
      }
      if (agree.size() > support.size() || agree.size() == support.size() && r.target == c) {
        support = agree;
        value = v;
      }
    }
    if (value == null) return null;
    BigDecimal fixed = value;
    int broken = (int) good.stream().filter(g -> {
      BigDecimal v = g.solve(c);
      return v != null && Math.abs(v.subtract(fixed).doubleValue()) > g.precision(c);
    }).count();
    return new Suspect(c, value, support, broken, support.stream().anyMatch(r -> r.target == c));
  }

  private Finding finding(Suspect s, List<double[]> shifts) {
    // Rumus yang hasilnya sel itu sendiri paling mudah dipahami; bila ada beberapa, pilih yang paling pendek.
    Relation main = s.support.stream().min(Comparator.comparing((Relation r) -> r.target != s.cell)
        .thenComparingInt(r -> r.inputs.size())).orElseThrow();
    Cell cell = s.cell;
    if (cell == null) return whole(main, shifts);
    Ref at = places.get(cell);
    Row row = t.rows.get(at.row());
    Column column = t.columns.get(at.column());
    int decimals = cell.number().decimals();
    double off = cell.number().value().subtract(s.value).doubleValue();
    double tolerance = main.precision(cell);
    int shown = decimals;
    // Selisih yang lebih kecil dari angka terakhir perlu desimal tambahan supaya kelihatan.
    while (shown < decimals + 3 && Numbers.format(s.value, shown,
        t.style).equals(Numbers.format(cell.number().value(), shown, t.style))) shown++;

    String key = main.rule.id() + "|" + main.column.index;
    String common = systematic.getOrDefault(key, "");
    String reason = common.isEmpty() ? reason(main, cell, s.value, off, tolerance, row) : common;
    shifts.add(new double[] {off, tolerance});
    String expected = Numbers.format(s.value, shown, t.style);
    boolean result = main.target == cell;
    String formula = result ? main.rule.text() : main.rule.text() + " (diselesaikan untuk kolom ini)";
    String outcome = result ? " = " + expected : " ≠ " + (main.target == null ? "100" : show(main.target));
    return Finding.of(Kind.WRONG, at, row.name() + " · " + column.title(), cell.text(), expected, signed(off, shown))
        .computed(formula, main.arithmetic(this::show) + outcome).because(reason, impact(column, off))
        .shownBy(refs(s.support), s.support.size(), trust(main)).in(common.isEmpty() ? "" : key);
  }

  /** Jumlah yang seharusnya 100 tetapi tidak ada selnya. */
  private Finding whole(Relation r, List<double[]> shifts) {
    double off = r.expected().subtract(r.actual()).doubleValue();
    shifts.add(new double[] {off, r.tolerance(false)});
    int d = r.decimals();
    String sum = Numbers.format(r.expected(), d, t.style);
    return Finding.of(Kind.WRONG, new Ref(r.row.index, r.column.index), r.column.title(), sum,
            Numbers.format(r.actual(), 0, t.style), signed(off, d))
        .computed(r.rule.text(), r.arithmetic(this::show) + " = " + sum).shownBy(refs(List.of(r)), 1, trust(r));
  }

  private String show(Cell c) {
    return c.number().isZero() ? "0" : Numbers.format(c.number().value(), c.number().decimals(), t.style);
  }

  private String signed(double v, int decimals) {
    return (v > 0 ? "+" : "") + Numbers.format(v, decimals, t.style);
  }

  private List<Ref> refs(List<Relation> relations) {
    Set<Ref> out = new LinkedHashSet<>();
    for (Relation r : relations) for (Cell c : r.cells()) out.add(places.get(c));
    return new ArrayList<>(out);
  }

  private static Trust trust(Relation r) {
    boolean qwen = false;
    for (Cell c : r.cells()) {
      if (c.source() != Cell.Source.QWEN) continue;
      qwen = true;
      if (c.readings() < 2) return Trust.UNSURE;
    }
    return qwen ? Trust.REREAD : Trust.CERTAIN;
  }

  private String reason(Relation main, Cell cell, BigDecimal expected, double off, double tolerance, Row row) {
    if (main.target == cell && main.inputs.size() > 2
        && (main.rule.id().equals("total") || main.rule.id().equals("induk"))) {
      Cell skipped = Reason.missing(main, off, tolerance, false);
      if (skipped != null) return "Selisihnya sama dengan nilai baris “" + t.rows.get(places.get(skipped).row()).name()
          + "”; tampaknya baris itu tidak ikut dijumlahkan.";
      Cell twice = Reason.missing(main, off, tolerance, true);
      if (twice != null) return "Selisihnya sama dengan nilai baris “" + t.rows.get(places.get(twice).row()).name()
          + "”; tampaknya baris itu terhitung dua kali.";
    }
    if (main.target == cell && main.rule.id().startsWith("rata") && Reason.plainAverage(main)) {
      return "Angka ini sama dengan rata-rata biasa. Progres total harus ditimbang dengan bobot tiap pekerjaan.";
    }
    if (main.target == cell && main.rule.id().startsWith("seksi") && added(row, cell, main.column)) {
      return "Angka ini penjumlahan persentase rinciannya, padahal dasar persentase setiap rincian berbeda, jadi tidak bisa dijumlahkan.";
    }
    String typing = Reason.typing(cell.number(), expected, tolerance);
    if (!typing.isEmpty()) return typing;
    if (cell.number().isZero() || cell.number().decimals() == 0) return "";
    for (Column c : t.columns) {
      Cell other = row.cell(c.index);
      if (other == null || other == cell || other.number() == null || other.number().toDouble() == 100) continue;
      if (other.number().value().compareTo(cell.number().value()) == 0) {
        return "Nilainya sama persis dengan kolom “" + c.title() + "”; kemungkinan salah salin atau belum diperbarui.";
      }
    }
    return "";
  }

  /** Apakah isi sel ini tidak lain dari jumlah baris-baris rinciannya. */
  private static boolean added(Row row, Cell cell, Column column) {
    double sum = 0;
    double slack = cell.number().half();
    int n = 0;
    for (Row k : row.children) {
      Num v = k.number(column.index);
      if (v == null) continue;
      sum += v.toDouble();
      slack += v.half();
      if (!v.isZero()) n++;
    }
    return n > 1 && Math.abs(sum - cell.number().toDouble()) <= slack + 1e-9;
  }

  /** Pengaruh selisih terhadap nilai kontrak. */
  private String impact(Column c, double off) {
    Role r = c.role;
    if (r.measure() == Measure.AMOUNT) return "";
    if (r.basis() != Basis.CONTRACT) return "";
    Column amount = t.columns.stream().filter(x -> x.role.is(Measure.AMOUNT, Period.NONE)
        && x.role.variant().equals(r.variant())).findFirst().orElse(null);
    if (amount == null) return "";
    double whole = t.rows.stream().filter(x -> x.kind == Row.Kind.TOTAL && x.number(amount.index) != null)
        .mapToDouble(x -> x.number(amount.index).toDouble()).max().orElse(0);
    if (whole <= 0) return "";
    return "Setara Rp " + Numbers.format(Math.abs(off) / 100 * whole, 0, io.github.matucup.ba.table.NumberStyle.COMMA)
        + " dari nilai kontrak.";
  }

  /** Total ikut salah karena salah satu barisnya salah; tandai supaya akar masalahnya dibereskan lebih dulu. */
  private List<Finding> consequences(List<Finding> found, List<double[]> shifts) {
    List<Finding> out = new ArrayList<>();
    for (int i = 0; i < found.size(); i++) {
      Finding f = found.get(i);
      Finding origin = null;
      for (int j = 0; j < found.size() && f.row() >= 0; j++) {
        Finding g = found.get(j);
        if (i == j || g.column() != f.column() || g.row() < 0 || g.row() == f.row()) continue;
        Row upper = t.rows.get(f.row());
        Row lower = t.rows.get(g.row());
        boolean above = upper.kind == Row.Kind.TOTAL && lower.kind != Row.Kind.TOTAL && lower.index < upper.index
            || ancestor(upper, lower);
        if (above && Math.abs(shifts.get(i)[0] - shifts.get(j)[0]) <= shifts.get(i)[1] + shifts.get(j)[1]) origin = g;
      }
      out.add(origin == null ? f : f.carriedFrom(t.rows.get(origin.row()).name()));
    }
    return out;
  }

  private static boolean ancestor(Row upper, Row lower) {
    for (Row r = lower.parent; r != null; r = r.parent) if (r == upper) return true;
    return false;
  }

  // ---------------------------------------------------------------- pemeriksaan lain

  private Finding rounding(Relation r) {
    int d = r.decimals();
    double off = r.actual().subtract(r.expected()).doubleValue();
    Ref at = r.target == null ? new Ref(r.row.index, r.column.index) : places.get(r.target);
    String expected = Numbers.format(r.expected(), d, t.style);
    return Finding.of(Kind.ROUNDING, at, r.row.name() + " · " + r.column.title(),
        Numbers.format(r.actual(), d, t.style),
            expected, signed(off, d))
        .computed(r.rule.text(), r.arithmetic(this::show) + " = " + expected)
        .because("Cocok hanya bila angka yang tercetak bulat sebenarnya punya desimal. Minta file Excel-nya untuk memastikan.",
            impact(r.column, off))
        .shownBy(refs(List.of(r)), 1, trust(r));
  }

  /** Galat Excel yang ikut tercetak. */
  private List<Finding> broken() {
    List<Finding> out = new ArrayList<>();
    for (Row r : t.rows) {
      for (int c = 0; c < r.cells.size(); c++) {
        Cell cell = r.cell(c);
        if (cell == null || !Numbers.isExcelError(cell.text())) continue;
        Ref at = new Ref(r.index, c);
        out.add(Finding.of(Kind.BROKEN, at, r.name() + " · " + t.columns.get(c).title(), cell.text(), "", "")
            .computed("Sel berisi galat Excel", "")
            .because("Rumusnya rusak saat file Excel dicetak; nilainya tidak bisa diperiksa.", "")
            .shownBy(List.of(at), 1, cell.source() == Cell.Source.QWEN ? Trust.UNSURE : Trust.CERTAIN));
      }
    }
    return out;
  }

  /** Nilai yang secara hitungan konsisten tetapi tidak masuk akal. */
  private List<Finding> limits(List<Finding> found) {
    List<Finding> out = new ArrayList<>();
    for (Column c : t.columns) {
      Role r = c.role;
      if (r.period() != Period.CUMULATIVE && r.period() != Period.PREVIOUS) continue;
      Column ceiling = r.measure() == Measure.VOLUME ? base(Measure.VOLUME, Basis.NONE, r)
          : r.measure() == Measure.PROGRESS && r.basis() == Basis.CONTRACT ? base(Measure.WEIGHT, Basis.CONTRACT, r)
          : null;
      boolean percent = r.measure() == Measure.PROGRESS && (r.basis() == Basis.ITEM || r.basis() == Basis.SECTION);
      if (ceiling == null && !percent) continue;
      for (Row row : t.rows) {
        Num v = row.number(c.index);
        Num top = percent ? new Num(BigDecimal.valueOf(100), 0, true) : row.number(ceiling.index);
        if (v == null || top == null || row.kind == Row.Kind.OTHER) continue;
        boolean over = v.toDouble() > top.toDouble() + v.half() + (percent ? 0 : top.half()) + 1e-9;
        boolean minus = v.value().signum() < 0;
        if (!over && !minus) continue;
        if (found.stream().anyMatch(f -> f.row() == row.index && f.column() == c.index)) continue;
        // Volume yang berlebih otomatis membuat progresnya berlebih; cukup dilaporkan sekali.
        if (r.measure() == Measure.PROGRESS && out.stream().anyMatch(f -> f.row() == row.index)) continue;
        Ref at = new Ref(row.index, c.index);
        List<Ref> cells = percent ? List.of(at) : List.of(at, new Ref(row.index, ceiling.index));
        Cell cell = row.cell(c.index);
        String limit = percent ? "100" : Numbers.format(top.value(), top.decimals(), t.style);
        String subject = percent ? "100%" : r.measure() == Measure.VOLUME ? "volume kontrak" : "bobotnya";
        String rule = over ? r.measure().text + " tidak boleh melebihi " + subject
            : "Nilai kumulatif tidak boleh negatif";
        String reason = over && r.measure() == Measure.VOLUME
            ? "Kelebihan volume hanya bisa dibayar bila ada amandemen atau pekerjaan tambah." : "";
        boolean once = cell.source() == Cell.Source.QWEN && cell.readings() < 2;
        out.add(Finding.of(Kind.LIMIT, at, row.name() + " · " + c.title(), cell.text(), over ? limit : "0",
                over ? signed(v.toDouble() - top.toDouble(), v.decimals()) : "")
            .computed(rule, "").because(reason, "").shownBy(cells, 1, once ? Trust.UNSURE : Trust.CERTAIN));
      }
    }
    return out;
  }

  private Column base(Measure m, Basis b, Role like) {
    List<Column> all = t.columns.stream().filter(c -> c.role.is(m, Period.NONE, b) && c.role.part().equals(like.part()))
        .toList();
    return all.stream().filter(c -> c.role.variant().equals(like.variant())).findFirst()
        .orElse(all.size() == 1 ? all.get(0) : null);
  }
}

package io.github.matucup.ba.check;

import io.github.matucup.ba.check.Relation.Verdict;
import io.github.matucup.ba.table.Cell;
import io.github.matucup.ba.table.Column;
import io.github.matucup.ba.table.Num;
import io.github.matucup.ba.table.Role.Basis;
import io.github.matucup.ba.table.Role.Measure;
import io.github.matucup.ba.table.Role.Period;
import io.github.matucup.ba.table.Role;
import io.github.matucup.ba.table.Row;
import io.github.matucup.ba.table.Table;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Menurunkan semua hubungan hitung yang seharusnya berlaku di sebuah tabel, dari arti kolom dan jenjang barisnya. */
final class Rulebook {
  private static final Pattern NAMED = Pattern.compile("(?:SUB ?-? ?TOTAL|TOTAL|JUMLAH|JML)\\s+(?:BAGIAN |PEKERJAAN |BAB )?\\(?([A-Z0-9]{1,3}(?:\\.[A-Z0-9]{1,3})*)\\)?");
  /** Nomor yang wajar untuk baris pertama sebuah lampiran: "1", "A", "I.1", "1.1.1". */
  private static final String BEGINNING = "(?i)(0*1|A|I)([.\\-](0*1|A|I))*";
  private static final Pattern TAX = Pattern.compile("\\bPPN\\b[^0-9]*(\\d{1,2}(?:[.,]\\d+)?)\\s*%");

  private final Table t;
  private final List<Relation> out = new ArrayList<>();
  private List<String> notes = List.of();
  /** Baris total keseluruhan, tempat pembagi untuk bobot. */
  private Row grand;
  /** Hasil {@link #nearest(Column)} per kolom. */
  private final Map<Integer, Boolean> nearest = new HashMap<>();

  private Rulebook(Table t) {
    this.t = t;
  }

  static List<Relation> build(Table t) {
    return build(t, new ArrayList<>());
  }

  /** @param notes diisi penjelasan tentang hubungan yang sengaja tidak diuji */
  static List<Relation> build(Table t, List<String> notes) {
    Rulebook b = new Rulebook(t);
    b.notes = notes;
    b.totals();
    b.parents();
    for (Column c : t.columns) b.across(c);
    b.hundred();
    b.implied();
    return b.out;
  }

  // ---------------------------------------------------------------- pembantu

  private static boolean has(Row r, Column c) {
    return r != null && c != null && r.number(c.index) != null;
  }

  /**
   * Kolom dengan arti tertentu. Versi BoQ yang sama diutamakan; kolom tanpa versi boleh dipakai bila hanya itu yang
   * ada.
   */
  private Column find(Measure m, Period p, Basis b, Role like) {
    Column loose = null;
    int spare = 0;
    for (Column c : t.columns) {
      if (!c.role.is(m, p, b) || !c.role.part().equals(like.part())) continue;
      if (c.role.variant().equals(like.variant())) return c;
      if (c.role.variant().isEmpty() || like.variant().isEmpty()) {
        loose = c;
        spare++;
      }
    }
    return spare == 1 ? loose : null;
  }

  private static Row root(Row r) {
    Row x = r;
    while (x.parent != null) x = x.parent;
    return x;
  }

  private void add(Relation r) {
    out.add(r);
  }

  private void product(Rule rule, Column target, Row row, double factor, List<Cell> up, List<Cell> down) {
    if (!has(row, target)) return;
    for (Cell c : up) if (c == null || c.number() == null) return;
    for (Cell c : down) if (c == null || c.number() == null || c.number().isZero()) return;
    add(Relation.product(rule, row, target, row.cell(target.index), factor, up, down));
  }

  private Cell at(Row r, Column c) {
    return r == null || c == null ? null : r.cell(c.index);
  }

  // ---------------------------------------------------------------- mendatar

  /** Hubungan antar kolom pada baris yang sama. */
  private void across(Column c) {
    Role r = c.role;
    switch (r.measure()) {
      case AMOUNT, VOLUME, WEIGHT, PROGRESS -> {
        cumulative(c);
        deviation(c);
        remaining(c);
        parts(c);
      }
      default -> {
        return;
      }
    }
    if (r.measure() == Measure.AMOUNT) amount(c);
    if (r.measure() == Measure.WEIGHT) weight(c);
    if (r.measure() == Measure.PROGRESS) progress(c);
  }

  private void cumulative(Column c) {
    Role r = c.role;
    if (r.period() != Period.CUMULATIVE) return;
    Column before = find(r.measure(), Period.PREVIOUS, r.basis(), r);
    Column now = find(r.measure(), Period.CURRENT, r.basis(), r);
    if (before == null || now == null) return;
    Rule rule = new Rule("kumulatif:" + c.index,
        r.measure().text + " s.d. periode ini = s.d. periode lalu + periode ini", true);
    for (Row row : t.rows) {
      if (!has(row, c)) continue;
      // Sel yang sengaja dikosongkan pada salah satu periode berarti nol.
      List<Cell> in = new ArrayList<>();
      if (has(row, before)) in.add(at(row, before));
      if (has(row, now)) in.add(at(row, now));
      if (in.isEmpty() || in.size() == 1 && !blank(row, has(row, before) ? now : before)) continue;
      add(Relation.sum(rule, row, c, at(row, c), in));
    }
  }

  private static boolean blank(Row row, Column c) {
    Cell cell = row.cell(c.index);
    return cell != null && cell.blank();
  }

  private void deviation(Column c) {
    Role r = c.role;
    if (r.period() != Period.DEVIATION) return;
    Column plan = find(r.measure(), Period.PLAN, r.basis(), r);
    Column real = find(r.measure(), Period.CUMULATIVE, r.basis(), r);
    if (plan == null || real == null) return;
    Rule rule = new Rule("deviasi:" + c.index, "Deviasi = realisasi − rencana", true);
    for (Row row : t.rows) {
      if (has(row, c) && has(row, plan) && has(row, real)) {
        add(Relation.difference(rule, row, c, at(row, c), at(row, real), at(row, plan)));
      }
    }
  }

  private void remaining(Column c) {
    Role r = c.role;
    if (r.period() != Period.REMAINING) return;
    Column done = find(r.measure(), Period.CUMULATIVE, r.basis(), r);
    if (done == null) return;
    Column whole = r.measure() == Measure.PROGRESS && r.basis() == Basis.CONTRACT
        ? find(Measure.WEIGHT, Period.NONE, Basis.CONTRACT, r)
        : find(r.measure(), Period.NONE, r.basis(), r);
    Rule rule = new Rule("sisa:" + c.index, "Sisa = seluruhnya − yang sudah dikerjakan", true);
    for (Row row : t.rows) {
      if (!has(row, c) || !has(row, done)) continue;
      if (whole != null) {
        if (has(row, whole)) add(Relation.difference(rule, row, c, at(row, c), at(row, whole), at(row, done)));
      } else if (r.measure() == Measure.PROGRESS && r.basis() == Basis.ITEM) {
        add(Relation.rest(rule, row, c, at(row, c), 100, at(row, done)));
      }
    }
  }

  /** Total = pengadaan + transportasi + pemasangan. */
  private void parts(Column c) {
    Role r = c.role;
    if (!r.part().equals("total") || r.measure() == Measure.VOLUME || r.basis() == Basis.ITEM) return;
    List<Column> parts = t.columns.stream()
        .filter(x -> x.role.is(r.measure(), r.period(), r.basis()) && x.role.variant().equals(r.variant())
        && !x.role.part().isEmpty() && !x.role.part().equals("total")).toList();
    if (parts.size() < 2 || parts.stream().map(x -> x.role.part()).distinct().count() != parts.size()) return;
    Rule rule = new Rule("bagian:" + c.index, "Total = pengadaan + transportasi + pemasangan", true);
    for (Row row : t.rows) {
      List<Cell> in = parts.stream().filter(p -> has(row, p)).map(p -> at(row, p)).toList();
      if (has(row, c) && !in.isEmpty()) add(Relation.sum(rule, row, c, at(row, c), in));
    }
  }

  private void amount(Column c) {
    Role r = c.role;
    Column price = t.columns.stream().filter(x -> x.role.measure() == Measure.PRICE
        && x.role.variant().equals(r.variant())).findFirst()
        .orElseGet(() -> single(Measure.PRICE));
    Column volume = find(Measure.VOLUME, r.period(), Basis.NONE, r);
    if (price != null && volume != null) {
      Rule rule = new Rule("harga:" + c.index, "Jumlah harga = volume × harga satuan", true);
      for (Row row : t.rows) {
        if (row.kind == Row.Kind.ITEM) product(rule, c, row, 1, list(at(row, volume), at(row, price)), List.of());
      }
      return;
    }
    Column all = find(Measure.AMOUNT, Period.NONE, Basis.NONE, r);
    Column percent = find(Measure.PROGRESS, r.period(), Basis.ITEM, r);
    if (r.period() == Period.NONE || all == null || percent == null) return;
    Rule rule = new Rule("harga:" + c.index, "Nilai prestasi = jumlah harga × progres item", false);
    for (Row row : t.rows) product(rule, c, row, 0.01, list(at(row, all), at(row, percent)), List.of());
  }

  private Column single(Measure m) {
    List<Column> all = t.columns.stream().filter(x -> x.role.measure() == m).toList();
    return all.size() == 1 ? all.get(0) : null;
  }

  private static List<Cell> list(Cell... cells) {
    List<Cell> out = new ArrayList<>();
    Collections.addAll(out, cells);
    return out;
  }

  private void weight(Column c) {
    Role r = c.role;
    Column amount = find(Measure.AMOUNT, Period.NONE, Basis.NONE, r);
    if (r.basis() == Basis.CONTRACT) {
      if (amount == null || !has(grand, amount)) return;
      Rule rule = new Rule("bobot:" + c.index, "Bobot terhadap kontrak = jumlah harga ÷ total harga × 100", false);
      for (Row row : t.rows) {
        if (row != grand && row.kind != Row.Kind.OTHER) product(rule, c, row, 100, list(at(row, amount)),
            list(at(grand, amount)));
      }
      return;
    }
    Column base = amount != null ? amount : find(Measure.WEIGHT, Period.NONE, Basis.CONTRACT, r);
    if (base == null) return;
    Rule rule = new Rule("bobot:" + c.index, "Bobot terhadap bagian = nilai baris ÷ nilai bagiannya × 100", false);
    for (Row row : t.rows) {
      if (row.kind == Row.Kind.ITEM && root(row) != row) product(rule, c, row, 100, list(at(row, base)),
          list(at(root(row), base)));
    }
  }

  private void progress(Column c) {
    Role r = c.role;
    if (r.period() == Period.REMAINING || r.period() == Period.DEVIATION) return;
    Column weight = find(Measure.WEIGHT, Period.NONE, Basis.CONTRACT, r);
    Column volume = find(Measure.VOLUME, r.period(), Basis.NONE, r);
    Column planned = find(Measure.VOLUME, Period.NONE, Basis.NONE, r);
    switch (r.basis()) {
      case ITEM -> {
        if (volume != null && planned != null) {
          Rule rule = new Rule("volume:" + c.index,
              "Progres item = volume " + r.period().text + " ÷ volume kontrak × 100", false);
          for (Row row : t.rows) {
            if (row.kind == Row.Kind.ITEM) product(rule, c, row, 100, list(at(row, volume)), list(at(row, planned)));
          }
        }
        Column share = find(Measure.PROGRESS, r.period(), Basis.CONTRACT, r);
        if (share != null && weight != null && share.index < c.index) {
          Rule rule = new Rule("item:" + c.index, "Progres item = progres terhadap kontrak ÷ bobot kontrak × 100",
              false);
          for (Row row : t.rows) product(rule, c, row, 100, list(at(row, share)), list(at(row, weight)));
        }
        if (share == null && weight != null) average(c, weight);
      }
      case CONTRACT -> {
        Column item = find(Measure.PROGRESS, r.period(), Basis.ITEM, r);
        if (weight == null) return;
        if (item != null && item.index < c.index) {
          Rule rule = new Rule("prestasi:" + c.index, "Progres terhadap kontrak = bobot × progres item ÷ 100", false);
          for (Row row : t.rows) product(rule, c, row, 0.01, list(at(row, weight), at(row, item)), List.of());
        } else if (item == null && volume != null && planned != null) {
          Rule rule = new Rule("prestasi:" + c.index,
              "Progres terhadap kontrak = bobot × volume " + r.period().text + " ÷ volume kontrak", false);
          for (Row row : t.rows) {
            if (row.kind == Row.Kind.ITEM) product(rule, c, row, 1, list(at(row, weight), at(row, volume)),
                list(at(row, planned)));
          }
        }
      }
      case SECTION -> sections(c, nearest(c)).forEach(this::add);
      default -> {
        // Persentase terhadap apa belum diketahui.
      }
    }
  }

  /**
   * "Bagian" bisa berarti pekerjaan utamanya (A, B, C) atau kelompok terdekatnya (1.1, 1.2). Lampiran tidak pernah
   * menjelaskannya, jadi keduanya dicoba dan dipilih yang lebih banyak cocok.
   */
  private boolean nearest(Column c) {
    return nearest.computeIfAbsent(c.index, k -> score(sections(c, true)) > score(sections(c, false)));
  }

  private static int score(List<Relation> relations) {
    int score = 0;
    for (Relation r : relations) if (!r.trivial()) score += r.verdict() == Verdict.WRONG ? -1 : 1;
    return score;
  }

  /** Progres terhadap bagian, dengan bagian berupa kelompok terdekat atau pekerjaan utama. */
  private List<Relation> sections(Column c, boolean nearest) {
    Column share = find(Measure.PROGRESS, c.role.period(), Basis.CONTRACT, c.role);
    Column weight = find(Measure.WEIGHT, Period.NONE, Basis.CONTRACT, c.role);
    if (share == null || weight == null) return List.of();
    Rule rule = new Rule("seksi:" + c.index,
        "Progres terhadap bagian = progres terhadap kontrak ÷ bobot bagiannya × 100", false);
    List<Relation> found = new ArrayList<>();
    for (Row row : t.rows) {
      if (row.kind != Row.Kind.ITEM || !has(row, c) || !has(row, share)) continue;
      Row section = !nearest ? root(row) : row.children.isEmpty() && row.parent != null ? row.parent : row;
      List<Cell> whole = effective(section, weight);
      if (whole.stream().mapToDouble(x -> x.number().toDouble()).sum() <= 0) continue;
      found.add(whole.size() == 1
          ? Relation.product(rule, row, c, at(row, c), 100, list(at(row, share)), whole)
          : Relation.portion(rule, row, c, at(row, c), 100, at(row, share), whole));
    }
    return found;
  }

  /** Progres item pada baris total adalah rata-rata yang ditimbang dengan bobot, bukan penjumlahan. */
  private void average(Column c, Column weight) {
    if (!has(grand, c)) return;
    List<Cell> pairs = new ArrayList<>();
    for (Row row : t.rows) {
      if (row.kind != Row.Kind.ITEM || !leaf(row, c) || !has(row, weight) || !has(row, c)) continue;
      pairs.add(at(row, weight));
      pairs.add(at(row, c));
    }
    if (pairs.size() < 4) return;
    Rule rule = new Rule("rata:" + c.index, "Progres total = jumlah (bobot × progres item) ÷ 100", true);
    add(Relation.weighted(rule, grand, c, at(grand, c), 100, pairs));
  }

  private static boolean leaf(Row row, Column c) {
    return row.children.stream().noneMatch(k -> has(k, c));
  }

  // ---------------------------------------------------------------- menurun

  /**
   * Sel yang mewakili nilai sebuah baris: nilainya sendiri, atau nilai rinciannya bila baris itu tidak berisi angka.
   */
  private static List<Cell> effective(Row r, Column c) {
    if (has(r, c)) return List.of(r.cell(c.index));
    List<Cell> cells = new ArrayList<>();
    for (Row k : r.children) cells.addAll(effective(k, c));
    return cells;
  }

  private static List<Cell> effective(List<Row> rows, Column c) {
    List<Cell> cells = new ArrayList<>();
    for (Row r : rows) cells.addAll(effective(r, c));
    return cells;
  }

  private boolean summable(Column c) {
    return c.role.additive() && c.role.basis() != Basis.SECTION && t.numeric(c.index);
  }

  /** Kolom yang biasanya tidak dijumlahkan; bila ternyata cocok, jumlahnya tetap berguna sebagai pembanding. */
  private static boolean stray(Column c) {
    return c.role.measure() == Measure.VOLUME || c.role.measure() == Measure.OTHER;
  }

  private void totals() {
    int from = 0;
    List<Row> subtotals = new ArrayList<>();
    Row last = null;
    List<Row> after = new ArrayList<>();
    for (Row r : t.rows) {
      if (r.kind == Row.Kind.OTHER) {
        if (last != null) {
          tax(r, last);
          after.add(r);
        }
        continue;
      }
      if (r.kind != Row.Kind.TOTAL) continue;
      Map<String, List<Row>> sets = new LinkedHashMap<>();
      String name = r.label.toUpperCase(Locale.ROOT);
      Matcher m = NAMED.matcher(name);
      if (m.find()) {
        for (Row x : t.rows) {
          if (x.index < r.index && x.kind == Row.Kind.ITEM && x.number.equalsIgnoreCase(m.group(1))) {
            sets.put("bernama", x.children.isEmpty() ? List.of(x) : x.children);
          }
        }
      }
      int start = from;
      List<Row> block = t.rows.stream().filter(x -> x.index >= start && x.index < r.index && x.kind == Row.Kind.ITEM
          && (x.parent == null || x.parent.index < start)).toList();
      List<Row> roots = t.rows.stream().filter(x -> x.index < r.index && x.kind == Row.Kind.ITEM && x.parent == null)
          .toList();
      boolean whole = name.startsWith("GRAND") || name.contains("KESELURUHAN");
      if (!whole) sets.put("blok", block);
      sets.put("semua", roots);
      if (whole) sets.put("blok", block);
      if (subtotals.size() >= 2) sets.put("subtotal", List.copyOf(subtotals));
      if (last != null && !after.isEmpty()) {
        List<Row> chain = new ArrayList<>(List.of(last));
        chain.addAll(after);
        sets.put("lanjutan", chain);
      }
      String best = choose(r, sets);
      if (best == null) continue;
      Rule rule = new Rule("total", "Total = jumlah baris di atasnya", true);
      List<Relation> sums = new ArrayList<>();
      for (Column c : t.columns) {
        if (!has(r, c)) continue;
        List<Cell> in = effective(sets.get(best), c);
        if (in.isEmpty()) continue;
        Relation sum = Relation.sum(rule, r, c, r.cell(c.index), in);
        if (summable(c)) {
          sums.add(sum);
        } else if (stray(c) && sum.verdict() == Verdict.MATCH && !sum.trivial() && in.size() > 1) {
          sums.add(sum);
        }
      }
      String first = firstNumber();
      if (!first.matches(BEGINNING) && incomplete(sums)) {
        notes.add("“" + r.label + "” tidak diuji. Tabel ini dimulai dari nomor " + first
            + " dan totalnya lebih besar daripada jumlah barisnya di semua kolom, jadi baris sebelumnya tampaknya ada di halaman yang tidak ikut diperiksa.");
      } else {
        sums.forEach(this::add);
      }
      boolean covers = best.equals("semua") || best.equals("subtotal") || best.equals("blok")
          && block.size() == roots.size();
      if (covers && grand == null) grand = r;
      if (best.equals("blok") || best.equals("bernama")) subtotals.add(r);
      from = r.index + 1;
      last = r;
      after.clear();
    }
  }

  private String firstNumber() {
    return t.rows.stream().filter(r -> r.kind == Row.Kind.ITEM && !r.number.isEmpty()).map(r -> r.number).findFirst()
        .orElse("1");
  }

  /** Semua jumlahnya kurang dari total yang tertulis: ciri baris yang hilang, bukan salah hitung di satu kolom. */
  private static boolean incomplete(List<Relation> sums) {
    List<Relation> telling = sums.stream().filter(s -> !s.trivial()).toList();
    return !telling.isEmpty() && telling.stream().allMatch(s -> s.verdict() == Verdict.WRONG
        && s.expected().abs().compareTo(s.actual().abs()) < 0);
  }

  /** Baris mana yang dijumlahkan oleh sebuah total: pilih susunan yang paling banyak cocok di semua kolom. */
  private String choose(Row total, Map<String, List<Row>> sets) {
    String best = null;
    double top = Double.NEGATIVE_INFINITY;
    for (Map.Entry<String, List<Row>> e : sets.entrySet()) {
      double score = 0;
      int tried = 0;
      for (Column c : t.columns) {
        if (!summable(c) || !has(total, c)) continue;
        List<Cell> in = effective(e.getValue(), c);
        if (in.isEmpty()) continue;
        Relation r = Relation.sum(new Rule("", "", true), total, c, total.cell(c.index), in);
        if (r.trivial()) continue;
        tried++;
        double size = Math.max(Math.abs(r.actual().doubleValue()), 1e-9);
        double off = Math.abs(r.expected().doubleValue() - r.actual().doubleValue()) / size;
        score += r.verdict() == Verdict.MATCH ? 10 : -Math.min(off, 5);
      }
      if (tried == 0) score = -100;
      if (score > top + 1e-9) {
        top = score;
        best = e.getKey();
      }
    }
    return top <= -100 ? null : best;
  }

  private void tax(Row r, Row base) {
    String name = r.label.toUpperCase(Locale.ROOT);
    Matcher m = TAX.matcher(name);
    for (Column c : t.columns) {
      if (c.role.measure() != Measure.AMOUNT || !has(r, c) || !has(base, c)) continue;
      if (m.find(0)) {
        double rate = Double.parseDouble(m.group(1).replace(',', '.'));
        Relation full = Relation.product(new Rule("ppn", "PPN = " + m.group(1) + "% × jumlah", true), r, c,
            r.cell(c.index), rate / 100,
            List.of(base.cell(c.index)), List.of());
        // Sejak 2025 PPN 12% dihitung dari 11/12 nilai, sehingga besarnya tetap 11%.
        Relation reduced = Relation.product(new Rule("ppn", "PPN = " + m.group(1) + "% × 11/12 × jumlah", true), r, c,
            r.cell(c.index),
            rate / 100 * 11 / 12, List.of(base.cell(c.index)), List.of());
        add(rate == 12 && reduced.verdict() == Verdict.MATCH ? reduced : full);
      }
    }
  }

  /** Nilai induk = jumlah rinciannya. */
  private void parents() {
    Rule rule = new Rule("induk", "Nilai induk = jumlah rinciannya", true);
    for (Row r : t.rows) {
      if (r.children.isEmpty()) continue;
      for (Column c : t.columns) {
        if (!c.role.additive() || !t.numeric(c.index) || !has(r, c)) continue;
        // Persentase dari kelompok yang dasarnya berbeda tidak bisa dijumlahkan.
        if (c.role.measure() == Measure.PROGRESS && c.role.basis() == Basis.SECTION
            && r.children.stream().anyMatch(k -> !k.children.isEmpty()) && nearest(c)) continue;
        List<Cell> in = effective(r.children, c);
        if (in.isEmpty()) continue;
        Relation sum = Relation.sum(rule, r, c, r.cell(c.index), in);
        if (sum.verdict() == Verdict.WRONG && c.role.measure() == Measure.WEIGHT) {
          // Bobot rincian kadang dihitung terhadap induknya sendiri, sehingga jumlahnya 100.
          Relation relative = Relation.total(new Rule("relatif", "Bobot rincian terhadap induknya berjumlah 100", true),
              r, c, 100, in);
          if (relative.verdict() == Verdict.MATCH) {
            add(relative);
            continue;
          }
        }
        add(sum);
      }
    }
  }

  /** Jumlah bobot terhadap kontrak harus 100. */
  private void hundred() {
    for (Column c : t.columns) {
      Role r = c.role;
      if (!r.is(Measure.WEIGHT, Period.NONE, Basis.CONTRACT) || !r.part().isEmpty()
          && !r.part().equals("total")) continue;
      List<Row> roots = t.rows.stream().filter(x -> x.kind == Row.Kind.ITEM && x.parent == null).toList();
      List<Cell> in = has(grand, c) ? List.of(grand.cell(c.index)) : effective(roots, c);
      if (in.isEmpty() || in.size() == 1 && !has(grand, c)) continue;
      Relation all = Relation.total(new Rule("seratus:" + c.index, "Jumlah bobot = 100", true), grand == null
          ? roots.get(roots.size() - 1) : grand, c, 100, in);
      // Lampiran yang hanya memuat sebagian pekerjaan tidak akan pernah berjumlah 100.
      if (Math.abs(all.expected().doubleValue() - 100) < 5) add(all);
    }
  }

  /**
   * Lampiran BAPP sering hanya mencantumkan progres terhadap kontrak dan progres per lingkup, tanpa bobotnya. Bobot itu
   * tetap bisa dihitung balik dari keduanya, dan jumlahnya harus 100.
   */
  private void implied() {
    for (Column c : t.columns) {
      Role r = c.role;
      if (r.measure() != Measure.PROGRESS || r.basis() != Basis.CONTRACT
          || find(Measure.WEIGHT, Period.NONE, Basis.CONTRACT, r) != null) continue;
      Column item = find(Measure.PROGRESS, r.period(), Basis.ITEM, r);
      if (item == null) continue;
      List<Cell> pairs = new ArrayList<>();
      Row last = null;
      for (Row row : t.rows) {
        if (row.kind != Row.Kind.ITEM || row.parent != null) continue;
        if (!usable(row.number(c.index)) || !usable(row.number(item.index))) return;
        pairs.add(at(row, c));
        pairs.add(at(row, item));
        last = row;
      }
      if (pairs.size() < 4) continue;
      Relation all = Relation.shares(new Rule("tersirat:" + c.index,
          "Bobot yang tersirat (progres kontrak ÷ progres item) berjumlah 100", true),
          grand == null ? last : grand, c, 100, pairs);
      if (Math.abs(all.expected().doubleValue() - 100) < 5) add(all);
    }
  }

  static boolean usable(Num n) {
    return n != null && !n.isZero();
  }
}

package io.github.matucup.ba.check;

import io.github.matucup.ba.table.Cell;
import io.github.matucup.ba.table.Column;
import io.github.matucup.ba.table.Num;
import io.github.matucup.ba.table.Row;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Satu hubungan hitung antara beberapa sel, misalnya "s.d. bulan ini = bulan lalu + bulan ini" pada satu baris.
 *
 * <p>Angka di lampiran sudah dibulatkan saat dicetak, jadi hasil hitung ulang hampir tidak pernah persis sama. Batas
 * selisihnya dihitung dari jumlah desimal yang tercetak pada setiap sel, bukan dari persentase tetap yang bisa menutupi
 * kesalahan kecil.
 */
public final class Relation {
  private enum Shape {
    /** hasil = tetapan + jumlah (atau selisih) masukan */
    SUM,
    /** hasil = faktor x pembilang / penyebut */
    PRODUCT,
    /** hasil = faktor x masukan pertama / jumlah masukan lainnya */
    PORTION,
    /** hasil = jumlah (a x b) / faktor, untuk rata-rata tertimbang */
    WEIGHTED,
    /** hasil = jumlah (a / b) x faktor, untuk bobot yang tersirat dari progresnya */
    SHARES
  }

  public enum Verdict {
    MATCH,
    /** Cocok hanya bila angka yang tercetak bulat ternyata menyembunyikan desimal. */
    NEAR,
    WRONG
  }

  private static final MathContext MC = MathContext.DECIMAL64;

  public final Rule rule;
  public final Row row;
  public final Column column;
  /** Sel hasil; null bila hasilnya tetapan, misalnya jumlah bobot yang harus 100. */
  public final Cell target;
  public final List<Cell> inputs;
  private final Shape shape;
  /** SUM: +1 atau -1. PRODUCT: +1 pembilang, -1 penyebut. */
  private final int[] signs;
  /** SUM: tetapan penambah. PRODUCT: faktor pengali. WEIGHTED: pembagi. */
  private final double constant;
  /** Hasil yang diharapkan bila {@link #target} null. */
  private final double goal;

  private Relation(Rule rule, Row row, Column column, Cell target, List<Cell> inputs, Shape shape, int[] signs,
      double constant, double goal) {
    this.rule = rule;
    this.row = row;
    this.column = column;
    this.target = target;
    this.inputs = List.copyOf(inputs);
    this.shape = shape;
    this.signs = signs;
    this.constant = constant;
    this.goal = goal;
  }

  private static int[] plus(int n) {
    int[] s = new int[n];
    Arrays.fill(s, 1);
    return s;
  }

  static Relation sum(Rule rule, Row row, Column column, Cell target, List<Cell> inputs) {
    return new Relation(rule, row, column, target, inputs, Shape.SUM, plus(inputs.size()), 0, 0);
  }

  static Relation difference(Rule rule, Row row, Column column, Cell target, Cell from, Cell less) {
    return new Relation(rule, row, column, target, List.of(from, less), Shape.SUM, new int[] {1, -1}, 0, 0);
  }

  /** hasil = {@code from} - {@code less}, dengan {@code from} berupa tetapan. */
  static Relation rest(Rule rule, Row row, Column column, Cell target, double from, Cell less) {
    return new Relation(rule, row, column, target, List.of(less), Shape.SUM, new int[] {-1}, from, 0);
  }

  /** Jumlah masukan harus sama dengan {@code goal}. */
  static Relation total(Rule rule, Row row, Column column, double goal, List<Cell> inputs) {
    return new Relation(rule, row, column, null, inputs, Shape.SUM, plus(inputs.size()), 0, goal);
  }

  static Relation product(Rule rule, Row row, Column column, Cell target, double factor, List<Cell> up,
      List<Cell> down) {
    List<Cell> all = new ArrayList<>(up);
    all.addAll(down);
    int[] signs = plus(all.size());
    Arrays.fill(signs, up.size(), signs.length, -1);
    return new Relation(rule, row, column, target, all, Shape.PRODUCT, signs, factor, 0);
  }

  /** hasil = {@code part} / jumlah {@code whole} x {@code factor}, untuk bagian yang totalnya sendiri tidak dicetak. */
  static Relation portion(Rule rule, Row row, Column column, Cell target, double factor, Cell part, List<Cell> whole) {
    List<Cell> all = new ArrayList<>(List.of(part));
    all.addAll(whole);
    return new Relation(rule, row, column, target, all, Shape.PORTION, plus(all.size()), factor, 0);
  }

  /** {@code pairs} berisi a1, b1, a2, b2, dan seterusnya. */
  static Relation weighted(Rule rule, Row row, Column column, Cell target, double divisor, List<Cell> pairs) {
    return new Relation(rule, row, column, target, pairs, Shape.WEIGHTED, plus(pairs.size()), divisor, 0);
  }

  /** Hubungan yang sama dengan masukan ke-{@code i} diganti sel lain. */
  Relation with(int i, Cell other) {
    List<Cell> changed = new ArrayList<>(inputs);
    changed.set(i, other);
    return new Relation(rule, row, column, target, changed, shape, signs, constant, goal);
  }

  /** Jumlah (a1 / b1 + a2 / b2 + ...) x 100 harus sama dengan {@code goal}. */
  static Relation shares(Rule rule, Row row, Column column, double goal, List<Cell> pairs) {
    return new Relation(rule, row, column, null, pairs, Shape.SHARES, plus(pairs.size()), 100, goal);
  }

  // ---------------------------------------------------------------- hitung ulang

  private BigDecimal value(int i) {
    return inputs.get(i).number().value();
  }

  private double abs(int i) {
    return Math.abs(inputs.get(i).number().toDouble());
  }

  /** Penyebut pada {@link Shape#PORTION}. */
  private BigDecimal whole() {
    BigDecimal s = BigDecimal.ZERO;
    for (int i = 1; i < signs.length; i++) s = s.add(value(i));
    return s;
  }

  /** Nilai yang seharusnya. */
  public BigDecimal expected() {
    switch (shape) {
      case SUM -> {
        BigDecimal s = BigDecimal.valueOf(constant);
        for (int i = 0; i < signs.length; i++) s = signs[i] > 0 ? s.add(value(i)) : s.subtract(value(i));
        return s;
      }
      case PRODUCT -> {
        BigDecimal p = BigDecimal.valueOf(constant);
        for (int i = 0; i < signs.length; i++) if (signs[i] > 0) p = p.multiply(value(i));
        for (int i = 0; i < signs.length; i++) if (signs[i] < 0) p = p.divide(value(i), MC);
        return p;
      }
      case PORTION -> {
        return value(0).multiply(BigDecimal.valueOf(constant)).divide(whole(), MC);
      }
      case SHARES -> {
        BigDecimal s = BigDecimal.ZERO;
        for (int i = 0; i + 1 < signs.length; i += 2) s = s.add(value(i).divide(value(i + 1), MC));
        return s.multiply(BigDecimal.valueOf(constant));
      }
      default -> {
        BigDecimal s = BigDecimal.ZERO;
        for (int i = 0; i + 1 < signs.length; i += 2) s = s.add(value(i).multiply(value(i + 1)));
        return s.divide(BigDecimal.valueOf(constant), MC);
      }
    }
  }

  /** Nilai yang tertulis. */
  public BigDecimal actual() {
    return target == null ? BigDecimal.valueOf(goal) : target.number().value();
  }

  /** Jumlah desimal yang pantas untuk menuliskan hasilnya. */
  public int decimals() {
    if (target != null) return target.number().decimals();
    return inputs.stream().mapToInt(c -> c.number().decimals()).max().orElse(2);
  }

  public Verdict verdict() {
    double off = expected().subtract(actual()).abs().doubleValue();
    if (off <= tolerance(false)) return Verdict.MATCH;
    return off <= tolerance(true) ? Verdict.NEAR : Verdict.WRONG;
  }

  /**
   * Selisih yang masih wajar karena pembulatan.
   *
   * @param lenient true bila angka bulat ("2") juga dianggap hasil pembulatan, bukan nilai pasti
   */
  double tolerance(boolean lenient) {
    double worst = 0;
    double variance = 0;
    for (int i = 0; i < signs.length; i++) {
      double h = slack(inputs.get(i), lenient) * effect(i);
      worst += h;
      variance += h * h / 3;
    }
    // Pada jumlah yang panjang, pembulatan saling meniadakan; batas terburuk akan terlalu longgar.
    double spread = shape == Shape.PRODUCT ? worst * 1.02 : Math.min(worst, 4 * Math.sqrt(variance));
    double own = target == null ? 0 : slack(target, lenient);
    return own + spread + 1e-9 * Math.abs(expected().doubleValue()) + 1e-12;
  }

  /** Berapa besar hasil berubah bila masukan ke-{@code i} berubah satu satuan. */
  private double effect(int i) {
    switch (shape) {
      case SUM -> {
        return 1;
      }
      case PRODUCT -> {
        double e = Math.abs(constant);
        for (int j = 0; j < signs.length; j++) {
          if (j == i) continue;
          e = signs[j] > 0 ? e * abs(j) : e / abs(j);
        }
        return signs[i] > 0 ? e : e / (abs(i) * abs(i));
      }
      case PORTION -> {
        double all = Math.abs(whole().doubleValue());
        return i == 0 ? constant / all : constant * abs(0) / (all * all);
      }
      case SHARES -> {
        return i % 2 == 0 ? constant / abs(i + 1) : constant * abs(i - 1) / (abs(i) * abs(i));
      }
      default -> {
        return abs(i ^ 1) / constant;
      }
    }
  }

  /**
   * Setengah satuan angka terakhir. Angka tanpa desimal biasanya memang bulat ("2 unit", "0", "100"), kecuali rupiah
   * yang lazim dicetak tanpa sen.
   */
  private static double slack(Cell c, boolean lenient) {
    Num n = c.number();
    if (n.decimals() > 0) return n.half();
    boolean rupiah = Math.abs(n.toDouble()) >= 10_000;
    return !n.isZero() && (lenient || rupiah) ? 0.5 : 0;
  }

  /** Semua bernilai nol: cocok, tetapi tidak membuktikan rumusnya benar. */
  public boolean trivial() {
    return actual().signum() == 0 && expected().signum() == 0;
  }

  // ---------------------------------------------------------------- mencari sel yang salah

  public List<Cell> cells() {
    List<Cell> out = new ArrayList<>(inputs);
    if (target != null) out.add(target);
    return out;
  }

  /** Nilai sel {@code c} yang membuat hubungan ini cocok, atau null bila tidak bisa ditentukan. */
  BigDecimal solve(Cell c) {
    if (c == target) return expected();
    int i = inputs.indexOf(c);
    if (i < 0) return null;
    BigDecimal goal = actual();
    BigDecimal now = expected();
    switch (shape) {
      case SUM -> {
        BigDecimal change = goal.subtract(now);
        return signs[i] > 0 ? value(i).add(change) : value(i).subtract(change);
      }
      case PRODUCT -> {
        if (now.signum() == 0 || goal.signum() == 0) return null;
        return signs[i] > 0 ? value(i).multiply(goal).divide(now, MC) : value(i).multiply(now).divide(goal, MC);
      }
      case PORTION -> {
        if (now.signum() == 0 || goal.signum() == 0) return null;
        if (i == 0) return value(0).multiply(goal).divide(now, MC);
        return value(i).add(whole().multiply(now).divide(goal, MC)).subtract(whole());
      }
      case SHARES -> {
        // Bagian baris ini setelah dikoreksi, lalu dikembalikan menjadi pembilang atau penyebutnya.
        BigDecimal own = value(i - i % 2).divide(value(i - i % 2 + 1), MC);
        BigDecimal need = own.add(goal.subtract(now).divide(BigDecimal.valueOf(constant), MC));
        if (need.signum() <= 0) return null;
        return i % 2 == 0 ? need.multiply(value(i + 1)) : value(i - 1).divide(need, MC);
      }
      default -> {
        BigDecimal pair = value(i ^ 1);
        if (pair.signum() == 0) return null;
        return value(i).add(goal.subtract(now).multiply(BigDecimal.valueOf(constant)).divide(pair, MC));
      }
    }
  }

  /** Ketelitian {@link #solve} untuk sel ini, dalam satuan sel tersebut. */
  double precision(Cell c) {
    double t = tolerance(false);
    if (c == target) return t;
    double e = effect(inputs.indexOf(c));
    return e == 0 ? Double.MAX_VALUE : t / e;
  }

  // ---------------------------------------------------------------- penjelasan

  /** Perhitungannya dengan angka asli, misalnya "12,5000 ÷ 40,0000 × 100". Penjumlahan panjang diringkas. */
  public String arithmetic(java.util.function.Function<Cell, String> write) {
    StringBuilder s = new StringBuilder();
    switch (shape) {
      case SUM -> {
        if (constant != 0) s.append(plain(constant));
        for (int i = 0; i < signs.length; i++) {
          if (signs.length > 6 && i == 3) {
            s.append(" + … (").append(signs.length).append(" angka) + ")
                .append(write.apply(inputs.get(signs.length - 1)));
            break;
          }
          if (!s.isEmpty()) s.append(signs[i] > 0 ? " + " : " − ");
          s.append(write.apply(inputs.get(i)));
        }
      }
      case PRODUCT -> {
        for (int i = 0; i < signs.length; i++) {
          if (i > 0) s.append(signs[i] > 0 ? " × " : " ÷ ");
          s.append(write.apply(inputs.get(i)));
        }
        if (constant == 0.01) s.append(" ÷ 100");
        else if (constant != 1) s.append(" × ").append(plain(constant));
      }
      case PORTION -> {
        s.append(write.apply(inputs.get(0))).append(" ÷ (").append(write.apply(inputs.get(1)));
        for (int i = 2; i < signs.length; i++) {
          if (signs.length > 7 && i == 4) {
            s.append(" + … (").append(signs.length - 1).append(" angka)");
            break;
          }
          s.append(" + ").append(write.apply(inputs.get(i)));
        }
        s.append(") × ").append(plain(constant));
      }
      default -> {
        for (int i = 0; i + 1 < signs.length; i += 2) {
          if (signs.length > 8 && i == 4) {
            s.append(" + … (").append(signs.length / 2).append(" baris)");
            break;
          }
          if (i > 0) s.append(" + ");
          s.append(write.apply(inputs.get(i))).append(shape == Shape.SHARES ? " ÷ " : " × ")
              .append(write.apply(inputs.get(i + 1)));
        }
        s.insert(0, "(").append(shape == Shape.SHARES ? ") × " : ") ÷ ").append(plain(constant));
      }
    }
    return s.toString();
  }

  private static String plain(double v) {
    return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v).replace('.', ',');
  }
}

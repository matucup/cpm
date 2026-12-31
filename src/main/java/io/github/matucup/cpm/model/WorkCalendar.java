package io.github.matucup.cpm.model;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.LongFunction;

/**
 * Aritmetika waktu kerja. Interval kerja dikembangkan sekali menjadi larik terurut dengan jumlah
 * kumulatif, sehingga setiap operasi cukup satu pencarian biner. Jangkauan diperluas otomatis bila
 * perhitungan melewati ujung (misalnya saat uji penundaan 600 hari).
 */
public final class WorkCalendar {
  /** Batas perluasan agar kalender yang berhenti bekerja tidak menyebabkan pengulangan tanpa akhir. */
  private static final long MAX_SPAN_DAYS = 366L * 120;

  public static final WorkCalendar ALWAYS =
      new WorkCalendar("24 Jam", day -> new long[] {0, Times.DAY}, 0, 366);

  private final String name;
  private final LongFunction<long[]> dayHours;
  private long fromDay;
  private long toDay;
  private long[] starts = {};
  private long[] ends = {};
  private long[] before = {};
  private long total;
  private long typicalDay;

  /**
   * @param dayHours untuk tiap hari (epoch day): pasangan [mulai, selesai) dalam detik sejak tengah malam
   */
  public WorkCalendar(String name, LongFunction<long[]> dayHours, long fromDay, long toDay) {
    this.name = name;
    this.dayHours = dayHours;
    this.fromDay = fromDay;
    this.toDay = Math.max(toDay, fromDay + 1);
    build();
  }

  /** Kalender minggu tetap, dipakai untuk pengujian dan nilai bawaan. */
  public static WorkCalendar weekly(String name, int workDaysPerWeek, LocalDate from, LocalDate to,
      LocalDate... holidays) {
    List<LocalDate> off = Arrays.asList(holidays);
    return new WorkCalendar(name, day -> {
      LocalDate d = LocalDate.ofEpochDay(day);
      return d.getDayOfWeek().getValue() > workDaysPerWeek || off.contains(d)
          ? new long[] {}
          : new long[] {8 * 3600, 12 * 3600, 13 * 3600, 17 * 3600};
    }, from.toEpochDay(), to.toEpochDay());
  }

  /** Gabungan: bekerja bila salah satu kalender bekerja. */
  public static WorkCalendar union(List<WorkCalendar> parts) {
    return combine(parts, " + ", WorkCalendar::mergeUnion);
  }

  /** Irisan: bekerja hanya bila kedua kalender bekerja. */
  public static WorkCalendar intersect(WorkCalendar a, WorkCalendar b) {
    return combine(List.of(a, b), " ∩ ", (x, y) -> mergeIntersect(x, y));
  }

  private interface Merge {
    long[] apply(long[] a, long[] b);
  }

  private static WorkCalendar combine(List<WorkCalendar> parts, String joiner, Merge merge) {
    if (parts.size() == 1) {
      return parts.get(0);
    }
    StringBuilder label = new StringBuilder();
    long from = Long.MAX_VALUE;
    long to = Long.MIN_VALUE;
    for (WorkCalendar c : parts) {
      label.append(label.length() == 0 ? "" : joiner).append(c.name);
      from = Math.min(from, c.fromDay);
      to = Math.max(to, c.toDay);
    }
    return new WorkCalendar(label.toString(), day -> {
      long[] r = parts.get(0).dayHours.apply(day);
      for (int i = 1; i < parts.size(); i++) {
        r = merge.apply(r, parts.get(i).dayHours.apply(day));
      }
      return r;
    }, from, to);
  }

  private static long[] mergeUnion(long[] a, long[] b) {
    List<long[]> all = new ArrayList<>();
    for (int i = 0; i + 1 < a.length; i += 2) all.add(new long[] {a[i], a[i + 1]});
    for (int i = 0; i + 1 < b.length; i += 2) all.add(new long[] {b[i], b[i + 1]});
    all.sort((x, y) -> Long.compare(x[0], y[0]));
    List<long[]> out = new ArrayList<>();
    for (long[] r : all) {
      long[] last = out.isEmpty() ? null : out.get(out.size() - 1);
      if (last != null && r[0] <= last[1]) {
        last[1] = Math.max(last[1], r[1]);
      } else {
        out.add(r);
      }
    }
    return flatten(out);
  }

  private static long[] mergeIntersect(long[] a, long[] b) {
    List<long[]> out = new ArrayList<>();
    for (int i = 0; i + 1 < a.length; i += 2) {
      for (int j = 0; j + 1 < b.length; j += 2) {
        long s = Math.max(a[i], b[j]);
        long e = Math.min(a[i + 1], b[j + 1]);
        if (s < e) out.add(new long[] {s, e});
      }
    }
    out.sort((x, y) -> Long.compare(x[0], y[0]));
    return flatten(out);
  }

  private static long[] flatten(List<long[]> ranges) {
    long[] r = new long[ranges.size() * 2];
    for (int i = 0; i < ranges.size(); i++) {
      r[2 * i] = ranges.get(i)[0];
      r[2 * i + 1] = ranges.get(i)[1];
    }
    return r;
  }

  private void build() {
    List<long[]> list = new ArrayList<>();
    java.util.Map<Long, Integer> histogram = new java.util.HashMap<>();
    for (long day = fromDay; day < toDay; day++) {
      long[] h = dayHours.apply(day);
      long base = day * Times.DAY;
      long sum = 0;
      for (int i = 0; i + 1 < h.length; i += 2) {
        if (h[i + 1] <= h[i]) continue;
        sum += h[i + 1] - h[i];
        long[] last = list.isEmpty() ? null : list.get(list.size() - 1);
        // Interval yang bersambung lewat tengah malam disatukan (kalender 24 jam, shift malam).
        if (last != null && last[1] == base + h[i]) {
          last[1] = base + h[i + 1];
        } else {
          list.add(new long[] {base + h[i], base + h[i + 1]});
        }
      }
      if (sum > 0) histogram.merge(sum, 1, Integer::sum);
    }
    int n = list.size();
    starts = new long[n];
    ends = new long[n];
    before = new long[n];
    total = 0;
    for (int i = 0; i < n; i++) {
      starts[i] = list.get(i)[0];
      ends[i] = list.get(i)[1];
      before[i] = total;
      total += ends[i] - starts[i];
    }
    typicalDay = histogram.entrySet().stream()
        .max(java.util.Map.Entry.<Long, Integer>comparingByValue()
            .thenComparing(java.util.Map.Entry.comparingByKey()))
        .map(java.util.Map.Entry::getKey).orElse(8 * 3600L);
  }

  private boolean extend(boolean forward) {
    long span = toDay - fromDay;
    if (span >= MAX_SPAN_DAYS) return false;
    long grow = Math.max(366, span);
    if (forward) toDay += grow; else fromDay -= grow;
    build();
    return true;
  }

  private void cover(long t) {
    long day = Math.floorDiv(t, Times.DAY);
    while (day >= toDay && extend(true)) { /* perluas ke depan */ }
    while (day < fromDay && extend(false)) { /* perluas ke belakang */ }
  }

  /** Jumlah interval dengan mulai <= t. */
  private int upper(long t) {
    int i = Arrays.binarySearch(starts, t);
    return i >= 0 ? i + 1 : -i - 1;
  }

  /** Total detik kerja sejak awal jangkauan sampai t. */
  private long cumulative(long t) {
    int i = upper(t) - 1;
    return i < 0 ? 0 : before[i] + Math.min(t, ends[i]) - starts[i];
  }

  /** Detik kerja dari a ke b; negatif bila b sebelum a. */
  public long work(long a, long b) {
    cover(a);
    cover(b);
    return cumulative(b) - cumulative(a);
  }

  /**
   * Geser t sejauh {@code seconds} detik kerja. Hasil maju berhenti di akhir periode kerja (mis. 17:00),
   * hasil mundur berhenti di awal periode kerja (mis. 08:00), sama seperti MS Project.
   */
  public long add(long t, long seconds) {
    if (seconds == 0) return t;
    cover(t);
    while (true) {
      long target = cumulative(t) + seconds;
      if (seconds > 0) {
        if (target <= total) {
          int i = lastBefore(target);
          return starts[i] + (target - before[i]);
        }
        if (!extend(true)) return t + seconds;
      } else {
        if (target >= 0 && total > 0) {
          int i = Arrays.binarySearch(before, target);
          i = i >= 0 ? i : -i - 2;
          return starts[i] + (target - before[i]);
        }
        if (!extend(false)) return t + seconds;
      }
    }
  }

  /** Interval terakhir dengan jumlah sebelum < target (target > 0). */
  private int lastBefore(long target) {
    int i = Arrays.binarySearch(before, target);
    return (i >= 0 ? i : -i - 1) - 1;
  }

  /** Waktu kerja pertama pada atau setelah t. */
  public long nextStart(long t) {
    cover(t);
    while (true) {
      int i = upper(t) - 1;
      if (i >= 0 && t < ends[i]) return t;
      if (i + 1 < starts.length) return starts[i + 1];
      if (!extend(true)) return t;
    }
  }

  /** Akhir waktu kerja terakhir pada atau sebelum t. */
  public long previousEnd(long t) {
    cover(t);
    while (true) {
      int i = upper(t) - 1;
      if (i >= 0 && t == starts[i]) i--;
      if (i >= 0) return Math.min(t, ends[i]);
      if (!extend(false)) return t;
    }
  }

  /** True bila t tepat di dalam atau di ujung periode kerja. */
  public boolean isWorkingInstant(long t) {
    return nextStart(t) == t || previousEnd(t) == t;
  }

  /** Jam kerja yang paling sering muncul dalam sehari, dalam detik. */
  public long typicalDaySeconds() {
    return typicalDay;
  }

  /** True bila kedua kalender punya jam kerja yang sama persis pada jangkauan yang sama. */
  public boolean sameHours(WorkCalendar o) {
    return fromDay == o.fromDay && toDay == o.toDay
        && Arrays.equals(starts, o.starts) && Arrays.equals(ends, o.ends);
  }

  /** False bila kalender tidak punya waktu kerja sama sekali. */
  public boolean hasWork() {
    return total > 0;
  }

  public String name() {
    return name;
  }

  @Override public String toString() {
    return name;
  }
}

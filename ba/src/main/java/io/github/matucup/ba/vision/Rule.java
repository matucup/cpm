package io.github.matucup.ba.vision;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Satu garis batas tabel yang membentang mendatar atau tegak. Pindaian sering sedikit melengkung, jadi posisinya
 * disimpan sebagai beberapa titik sepanjang garis, bukan satu angka.
 */
final class Rule {
  /** Potongan garis lurus hasil deteksi: membentang dari {@code from} sampai {@code to}, berada di {@code at}. */
  record Segment(int from, int to, double[] at, int step) {
    int length() {
      return to - from + 1;
    }

    double mean() {
      double s = 0;
      for (double v : at) s += v;
      return s / at.length;
    }

    double at(double p) {
      double i = (p - from) / step - 0.5;
      if (i <= 0) return at[0];
      if (i >= at.length - 1) return at[at.length - 1];
      int k = (int) i;
      return at[k] + (at[k + 1] - at[k]) * (i - k);
    }
  }

  private final List<Segment> segments = new ArrayList<>();
  private final double mean;

  private Rule(List<Segment> parts) {
    segments.addAll(parts);
    segments.sort(Comparator.comparingInt(Segment::from));
    double s = 0;
    double n = 0;
    for (Segment p : parts) {
      s += p.mean() * p.length();
      n += p.length();
    }
    mean = s / n;
  }

  /** Tepi tabel yang tidak bergaris; posisinya diperkirakan dari ujung garis lain. */
  static Rule implied(double at) {
    return new Rule(List.of(new Segment(0, 0, new double[] {at}, 1)));
  }

  double mean() {
    return mean;
  }

  /** Posisi garis di titik {@code p} sepanjang bentangannya. */
  double at(double p) {
    Segment near = null;
    double distance = Double.MAX_VALUE;
    for (Segment s : segments) {
      double d = p < s.from ? s.from - p : p > s.to ? p - s.to : 0;
      if (d < distance) {
        distance = d;
        near = s;
      }
    }
    return near.at(p);
  }

  /** Apakah satu potongan garis yang terdeteksi utuh melewati seluruh rentang ini. */
  boolean spans(double from, double to) {
    return segments.stream().anyMatch(s -> s.from <= from && s.to >= to);
  }

  /** Menyatukan potongan-potongan yang berada di garis yang sama. */
  static List<Rule> cluster(List<Segment> segments, double tolerance) {
    List<Segment> sorted = new ArrayList<>(segments);
    sorted.sort(Comparator.comparingDouble(Segment::mean));
    List<Rule> out = new ArrayList<>();
    List<Segment> open = new ArrayList<>();
    double centre = 0;
    for (Segment s : sorted) {
      if (!open.isEmpty() && s.mean() - centre > tolerance) {
        out.add(new Rule(open));
        open = new ArrayList<>();
      }
      open.add(s);
      double sum = 0;
      double n = 0;
      for (Segment o : open) {
        sum += o.mean() * o.length();
        n += o.length();
      }
      centre = sum / n;
    }
    if (!open.isEmpty()) out.add(new Rule(open));
    return out;
  }
}

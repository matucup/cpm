package io.github.matucup.ba;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;

/** Pilihan halaman seperti "1, 5-8". */
public final class PageRange implements IntPredicate {
  public static final PageRange ALL = new PageRange(List.of());

  private record Span(int from, int to) {}

  private final List<Span> spans;

  private PageRange(List<Span> spans) {
    this.spans = spans;
  }

  /** Teks kosong berarti semua halaman. */
  public static PageRange parse(String text) {
    if (text == null || text.isBlank()) return ALL;
    List<Span> spans = new ArrayList<>();
    for (String part : text.split("[,;]")) {
      String p = part.strip();
      if (p.isEmpty()) continue;
      if (!p.matches("\\d{1,5}(\\s*[-–]\\s*\\d{1,5})?")) {
        throw new IllegalArgumentException("Halaman ditulis seperti 1, 5-8. Yang tidak dikenali: " + p);
      }
      String[] ends = p.split("\\s*[-–]\\s*");
      int from = Integer.parseInt(ends[0]);
      int to = ends.length > 1 ? Integer.parseInt(ends[1]) : from;
      spans.add(new Span(Math.min(from, to), Math.max(from, to)));
    }
    return spans.isEmpty() ? ALL : new PageRange(spans);
  }

  @Override public boolean test(int page) {
    return spans.isEmpty() || spans.stream().anyMatch(s -> page >= s.from && page <= s.to);
  }
}

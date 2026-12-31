package io.github.matucup.ba.agent;

import io.github.matucup.ba.check.Audit;
import io.github.matucup.ba.check.Finding;
import io.github.matucup.ba.table.Column;
import io.github.matucup.ba.table.Num;
import io.github.matucup.ba.table.NumberStyle;
import io.github.matucup.ba.table.Numbers;
import io.github.matucup.ba.table.Role;
import io.github.matucup.ba.table.Role.Measure;
import io.github.matucup.ba.table.Role.Period;
import io.github.matucup.ba.table.Row;
import io.github.matucup.ba.table.Table;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Mencocokkan persentase progres yang disebut di surat BA dengan total di lampirannya. */
public final class Claims {
  static final String PROMPT = "Baca surat pada gambar ini. Apakah ada kalimat yang menyebut persentase progres, kemajuan, atau prestasi pekerjaan? "
      + "Bila ada, salin kalimat itu persis seperti tertulis, termasuk angkanya. Bila tidak ada, jawab: TIDAK ADA.";

  private static final Pattern PERCENT = Pattern.compile("(?<![\\d.,])(\\d{1,3}(?:[.,]\\d{1,8})?)\\s*%");
  private static final Pattern ABOUT = Pattern.compile("MENCAPAI|PROGRES|KEMAJUAN|PRESTASI|REALISASI|FISIK");
  private static final Pattern NOT_ABOUT = Pattern.compile("PPN|PPH|RETENSI|UANG MUKA|DENDA|JAMINAN|TKDN|DEVIASI|RENCANA|BUNGA|PAJAK|DARI NILAI KONTRAK");

  /** @param match true bila angkanya sama dengan total di lampiran */
  public record Result(int page, String text, String percent, boolean match, String note) {}

  private Claims() {}

  static List<Document.Claim> find(int page, String text) {
    List<Document.Claim> out = new ArrayList<>();
    String flat = text.replaceAll("\\s+", " ").strip();
    String upper = flat.toUpperCase(Locale.ROOT);
    Matcher m = PERCENT.matcher(flat);
    while (m.find()) {
      String before = upper.substring(Math.max(0, m.start() - 160), m.start());
      String near = upper.substring(Math.max(0, m.start() - 45), m.start());
      if (!ABOUT.matcher(before).find() || NOT_ABOUT.matcher(near).find()) continue;
      String percent = m.group(1);
      if (out.stream().anyMatch(c -> c.percent().equals(percent))) continue;
      int from = Math.max(0, flat.lastIndexOf(' ', Math.max(0, m.start() - 110)) + 1);
      out.add(new Document.Claim(page, (from > 0 ? "…" : "") + flat.substring(from, m.end()), percent));
    }
    return out;
  }

  private record Total(int page, Num value, String expected) {}

  private static List<Total> totals(Document doc) {
    List<Total> totals = new ArrayList<>();
    for (int i = 0; i < doc.tables().size(); i++) totals.addAll(totals(doc.tables().get(i), doc.audits().get(i)));
    return totals;
  }

  /** Apakah ada total progres di lampiran, sehingga suratnya layak dibaca. */
  static boolean comparable(Document doc) {
    return !totals(doc).isEmpty();
  }

  /**
   * Membandingkan setiap pernyataan dengan total progres di semua lampiran. Kosong bila lampirannya tidak punya total
   * progres.
   */
  public static List<Result> compare(Document doc) {
    List<Total> totals = totals(doc);
    List<Result> out = new ArrayList<>();
    if (totals.isEmpty()) return out;
    for (Document.Claim c : doc.claims) {
      NumberStyle style = c.percent().indexOf('.') >= 0 ? NumberStyle.DOT : NumberStyle.COMMA;
      Num said = Numbers.parse(c.percent(), style);
      if (said == null) continue;
      Total same = totals.stream().filter(t -> close(said, t.value)).findFirst().orElse(null);
      String where = "Surat di halaman " + c.page() + " menyebut " + c.percent() + "%, ";
      if (same != null) {
        boolean right = same.expected.isEmpty();
        String verdict = right ? "."
            : ", tetapi total itu sendiri tidak cocok: menurut hitungan seharusnya " + same.expected + ".";
        out.add(new Result(c.page(), c.text(), c.percent(), right,
            where + "sama dengan total di lampiran halaman " + same.page + verdict));
      } else {
        Total nearest = totals.stream()
            .min(Comparator.comparingDouble(t -> Math.abs(t.value.toDouble() - said.toDouble()))).orElseThrow();
        String total = Numbers.format(nearest.value.value(), nearest.value.decimals(), style);
        out.add(new Result(c.page(), c.text(), c.percent(), false,
            where + "sedangkan total progres di lampiran halaman " + nearest.page + " adalah " + total + "%."));
      }
    }
    return out;
  }

  private static boolean close(Num a, Num b) {
    return Math.abs(a.toDouble() - b.toDouble()) <= Math.max(a.half(), b.half()) + 1e-9;
  }

  private static List<Total> totals(Table t, Audit audit) {
    List<Total> out = new ArrayList<>();
    for (Column c : t.columns) {
      Role r = c.role;
      if (r.measure() != Measure.PROGRESS || r.period() == Period.PLAN || r.period() == Period.DEVIATION
          || r.period() == Period.REMAINING) continue;
      for (Row row : t.rows) {
        if (row.kind != Row.Kind.TOTAL || row.number(c.index) == null) continue;
        String expected = audit.findings().stream()
            .filter(f -> f.kind() == Finding.Kind.WRONG && f.row() == row.index && f.column() == c.index)
            .map(Finding::expected).findFirst().orElse("");
        out.add(new Total(row.page, row.number(c.index), expected));
      }
    }
    return out;
  }
}

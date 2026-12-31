package io.github.matucup.ba.table;

import io.github.matucup.ba.table.Role.Measure;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Mengenali jenjang baris dari penomorannya, supaya subtotal dan total bisa dihitung ulang. */
public final class Outline {
  private static final Pattern NUMBERING = Pattern.compile("\\(?([A-Z]|[IVXL]{1,5}|\\d{1,3}[A-Za-z]?|[a-z]|[ivx]{1,4})([.\\-]\\(?[A-Za-z0-9]{1,4}\\)?){0,8}[.)]{0,2}");
  /** Nomor yang diketik di sel yang sama dengan uraiannya: "14.1 CCTV System". */
  private static final Pattern LEADING = Pattern.compile("^((?:[A-Z]|\\d{1,3})(?:\\.[A-Za-z0-9]{1,3}){1,7})\\.?\\s+(?=\\S)");
  private static final Pattern TOTAL = Pattern.compile("^(GRAND |SUB ?- ?|SUB |SUB)?(TOTAL|JUMLAH|JML)\\b.*|.*\\b(SUB ?TOTAL|GRAND TOTAL)\\b.*");
  private static final Pattern NOT_WORK = Pattern.compile("^(PPN|PPH|PAJAK|DPP|DIBULATKAN|PEMBULATAN|TERBILANG|RENCANA|REALISASI|DEVIASI|UANG MUKA|RETENSI"
      + "|POTONGAN|DENDA|NILAI KONTRAK|NILAI PEMBAYARAN|KUMULATIF|CATATAN|NOTE|KETERANGAN)\\b.*");

  private Outline() {}

  public static void build(Table t) {
    for (Row r : t.rows) {
      r.children.clear();
      r.parent = null;
      r.level = 0;
      describe(t, r);
    }
    nest(t);
  }

  // ---------------------------------------------------------------- nomor dan uraian

  private static void describe(Table t, Row r) {
    r.number = "";
    int label = labelEnd(t);
    List<String> words = new ArrayList<>();
    for (int c = 0; c <= label && c < r.cells.size(); c++) {
      Cell cell = r.cell(c);
      if (cell == null || cell.blank()) continue;
      Measure m = t.columns.get(c).role.measure();
      if (m != Measure.LABEL && m != Measure.NUMBER && m != Measure.OTHER) continue;
      String text = cell.text().replaceAll("\\s+", " ").strip();
      boolean own = c < label || cell.span > 1 || words.isEmpty();
      if (r.number.isEmpty() && words.isEmpty() && own && NUMBERING.matcher(text).matches()
          && !(c == label && cell.span == 1)) {
        r.number = text.replaceAll("[.)]+$", "").replaceAll("^\\(", "");
      } else {
        words.add(text);
      }
    }
    r.label = String.join(" ", words);
    if (r.number.isEmpty()) {
      Matcher m = LEADING.matcher(r.label);
      if (m.find()) {
        r.number = m.group(1);
        r.label = r.label.substring(m.end()).strip();
      }
    }
    String name = r.label.toUpperCase(Locale.ROOT).replaceAll("^[^A-Z]+", "");
    if (TOTAL.matcher(name).matches()) r.kind = Row.Kind.TOTAL;
    else if (NOT_WORK.matcher(name).matches() && r.number.isEmpty()) r.kind = Row.Kind.OTHER;
    else r.kind = Row.Kind.ITEM;
  }

  /** Kolom uraian yang paling kanan; semua di kirinya berisi nomor atau uraian. */
  private static int labelEnd(Table t) {
    int end = -1;
    for (Column c : t.columns) if (c.role.measure() == Measure.LABEL) end = c.index;
    if (end >= 0) return end;
    for (Column c : t.columns) {
      if (t.numeric(c.index) && c.role.measure() != Measure.NUMBER) return Math.max(0, c.index - 1);
    }
    return 0;
  }

  // ---------------------------------------------------------------- jenjang

  private static void nest(Table t) {
    Deque<Row> open = new ArrayDeque<>();
    for (Row r : t.rows) {
      if (r.kind != Row.Kind.ITEM) continue;
      Row parent;
      if (r.number.isEmpty()) {
        Row last = open.peek();
        // Baris tanpa nomor menjadi rincian dari baris bernomor di atasnya bila baris itu sendiri tidak berisi angka.
        parent = last == null ? null : hasValues(t, last) ? last.parent : last;
      } else {
        parent = place(open, r);
        open.push(r);
      }
      r.parent = parent;
      if (parent != null) parent.children.add(r);
      r.level = parent == null ? 0 : parent.level + 1;
    }
  }

  static boolean hasValues(Table t, Row r) {
    for (Column c : t.columns) {
      Measure m = c.role.measure();
      if (m == Measure.NUMBER || m == Measure.LABEL || m == Measure.NOTE || m == Measure.UNIT) continue;
      if (r.number(c.index) != null) return true;
    }
    return false;
  }

  /** Mencari induk baris bernomor, sekaligus menutup jenjang yang sudah selesai. */
  private static Row place(Deque<Row> open, Row r) {
    String[] parts = parts(r.number);
    if (parts.length > 1) {
      for (Row o : open) {
        String[] p = parts(o.number);
        if (p.length < parts.length && prefix(p, parts)) return popTo(open, o);
        if (p.length == parts.length && prefix(Arrays.copyOf(p, p.length - 1), parts)) return sibling(open,
            o);
      }
      for (Row o : open) {
        if (parts(o.number).length == parts.length) return sibling(open, o);
      }
      return open.peek();
    }
    Style style = style(r.number, open);
    for (Row o : open) {
      if (parts(o.number).length == 1 && style(o.number, open) == style) return sibling(open, o);
    }
    return open.peek();
  }

  private static Row popTo(Deque<Row> open, Row keep) {
    while (open.peek() != keep) open.pop();
    return keep;
  }

  private static Row sibling(Deque<Row> open, Row o) {
    popTo(open, o);
    open.pop();
    return o.parent;
  }

  private static String[] parts(String number) {
    return number.split("[.\\-]");
  }

  private static boolean prefix(String[] shorter, String[] longer) {
    for (int i = 0; i < shorter.length; i++) if (!shorter[i].equalsIgnoreCase(longer[i])) return false;
    return true;
  }

  private enum Style { DIGIT, UPPER, LOWER, ROMAN, LOWER_ROMAN }

  /** "I", "V", dan "C" bisa berarti angka Romawi atau huruf; baris-baris sebelumnya yang menentukan. */
  private static Style style(String number, Deque<Row> open) {
    if (Character.isDigit(number.charAt(0))) return Style.DIGIT;
    boolean upper = Character.isUpperCase(number.charAt(0));
    Style letter = upper ? Style.UPPER : Style.LOWER;
    Style roman = upper ? Style.ROMAN : Style.LOWER_ROMAN;
    String s = number.toUpperCase(Locale.ROOT);
    if (!s.matches("[IVXL]+")) return letter;
    if (s.length() > 1) return roman;
    for (Iterator<Row> it = open.iterator(); it.hasNext();) {
      String before = it.next().number;
      if (parts(before).length > 1 || Character.isDigit(before.charAt(0))
          || Character.isUpperCase(before.charAt(0)) != upper) continue;
      String b = before.toUpperCase(Locale.ROOT);
      if (b.length() == 1 && b.charAt(0) + 1 == s.charAt(0) && !b.matches("[IVXL]")) return letter;
    }
    return s.equals("L") ? letter : roman;
  }
}

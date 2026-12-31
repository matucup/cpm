package io.github.matucup.ba.table;

import io.github.matucup.ba.table.Role.Basis;
import io.github.matucup.ba.table.Role.Measure;
import io.github.matucup.ba.table.Role.Period;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Menerjemahkan judul kolom menjadi artinya. Judul lampiran BA bercampur bahasa Indonesia dan Inggris. */
public final class Headings {
  private static final String SD = "(S\\s*[/.]?\\s*D\\.?|SAMPAI( DENGAN)?|HINGGA|UP TO|TO)";
  private static final String SPAN = "(BULAN|MINGGU|PERIODE|TERMIN|TAHAP|OPNAME|BA|MONTH|WEEK|PERIOD)";

  private static final Pattern PLAN = word("RENCANA|PLAN|PLANNED|TARGET|SCHEDULE");
  private static final Pattern DEVIATION = word("DEVIASI|DEVIATION|SELISIH");
  private static final Pattern REMAINING = word("SISA|REMAINING|BALANCE|BELUM|HARUS DISELESAIKAN|OUTSTANDING");
  private static final Pattern PREVIOUS = word("LAST " + SPAN + "|PREVIOUS|LALU|SEBELUMNYA|TERDAHULU|SEBELUM");
  private static final Pattern CUMULATIVE = word(SD + "\\s*(DGN |DENGAN |THIS )?" + SPAN + "?\\s*(INI|DATE|" + SPAN
      + ")|" + SD + "\\s*(SAAT |HARI )INI|KUMULATIF|CUMULATIVE|CUM|TO DATE");
  private static final Pattern CURRENT = word("THIS " + SPAN + "|" + SPAN + " INI|DALAM " + SPAN
      + " INI|KENAIKAN|PENAMBAHAN|CURRENT");
  private static final Pattern ACTUAL = word("AKTUAL|ACTUAL|REALISASI|TERPASANG|AKHIR|PRESTASI|OPNAME|TERLAKSANA");

  private static final Pattern NUMBER = Pattern.compile("(NO|NOMOR|ITEM|KODE|ITEM NO|NO ITEM|NO BOQ|NO URUT|NO MATA PEMBAYARAN|MATA PEMBAYARAN)");
  private static final Pattern LABEL = word("URAIAN|DESKRIPSI|DESCRIPTION|NAMA PEKERJAAN|JENIS PEKERJAAN|ITEM PEKERJAAN|LINGKUP PEKERJAAN|NAMA BARANG"
      + "|NAMA MATERIAL|KEGIATAN|SCOPE OF WORK|WORK ITEM|URAIAN PEKERJAAN");
  private static final Pattern NOTE = word("KETERANGAN|KET|REMARKS?|CATATAN|NO TOWER|LOKASI|DOKUMENTASI|NOTE");
  private static final Pattern UNIT = Pattern.compile("(SATUAN|SAT|UOM|UNIT|STN)");
  private static final Pattern PRICE = word("HARGA SATUAN|UNIT PRICE|UNIT RATE|HARGA SAT|HARGA PER SATUAN|HARSAT");
  private static final Pattern AMOUNT = word("HARGA|NILAI|AMOUNT|BIAYA|RP|RUPIAH|IDR|PRICE|COST");
  private static final Pattern VOLUME = word("VOLUME|VOL|QTY|QUANTITY|KUANTITAS|JUMLAH|JML|UNIT TERPASANG");
  private static final Pattern WEIGHT = word("BOBOT|WEIGHT|WF|WEIGHT FACTOR");
  private static final Pattern PROGRESS = word("PROGRES|PROGRESS|KEMAJUAN|PRESTASI|REALISASI|PENYELESAIAN|CAPAIAN|FISIK|COMPLETION|SELESAI");
  /** "Terhadap kontrak" di bawah "bulan ini": persentase, walaupun kata progres atau tanda % tidak disebut. */
  private static final Pattern RELATIVE = word("(TERHADAP|THD) (KONTRAK|BAGIAN|ITEM|TOTAL|KESELURUHAN|SEKSI|SUB PEKERJAAN)");
  private static final Pattern PERCENT = Pattern.compile("%|\\b(PERSEN|PERSENTASE|PROSENTASE|PERCENTAGE)\\b");

  private static final Pattern BY_ITEM = word("SUB BOQ|PARSIAL|PARTIAL|PER SCOPE|PER ITEM|TERHADAP (ITEM|VOLUME|PEKERJAAN)|THD (ITEM|VOLUME|VOL)|PENYELESAIAN"
      + "|ITEM|FISIK ITEM");
  private static final Pattern BY_SECTION = word("BAGIAN|SECTION|SUB PEKERJAAN|KELOMPOK");
  private static final Pattern BY_CONTRACT = word("KONTRAK|CONTRACT|BOBOT|TERTIMBANG|KESELURUHAN|OVERALL|TOTAL");

  private static final Pattern VARIANT = Pattern.compile(
      "\\b(ATK|AMANDEMEN|AMANDMENT|AMENDMENT|AMD|ADDENDUM|ADENDUM|ADD|CCO|MC)\\s*(?:KE|NO)?\\s*[-. ]?\\s*(\\d{1,2}|[IVX]{1,4})\\b");
  private static final Pattern ORIGINAL = word("ORIGINAL|AWAL|SEMULA|KONTRAK INDUK");

  private static final Pattern SUPPLY = word("PENGADAAN|PROCUREMENT|SUPLAI|SUPPLY|MATERIAL");
  private static final Pattern TRANSPORT = word("TRANSPORTASI|TRANSPORT|INLAND TRANSPORT|INLAND TRANSPORTASI|ANGKUTAN");
  private static final Pattern ERECTION = word("ERECTION|PEMASANGAN|INSTALASI|INSTALLATION|PASANG|KONSTRUKSI|ERECT");
  private static final Pattern WHOLE = word("TOTAL|OVERALL|JUMLAH|KESELURUHAN");

  private Headings() {}

  private static Pattern word(String words) {
    return Pattern.compile("(?<![A-Z0-9])(" + words + ")(?![A-Z0-9])");
  }

  /** Huruf besar tanpa tanda baca, kecuali yang membawa arti (% dan garis miring pada "s/d"). */
  static String normal(String s) {
    return s.toUpperCase(Locale.ROOT).replaceAll("[\\r\\n]+", " ").replaceAll("[():;,\"'›_|]", " ")
        .replaceAll("(?<=[A-Z])\\.(?=\\s|$)", " ").replaceAll("\\s+", " ").strip();
  }

  /** Menebak arti semua kolom yang belum ditetapkan pengguna. */
  public static void assign(Table t) {
    for (Column c : t.columns) {
      if (c.pinned) continue;
      c.role = guess(t, c);
      if (c.role.measure() == Measure.OTHER && c.hint != null) c.role = c.hint;
    }
    if (t.columns.stream().noneMatch(c -> c.role.measure() == Measure.LABEL)) longestText(t);
    keepWholeWithParts(t);
  }

  private static Role guess(Table t, Column c) {
    boolean numeric = t.numeric(c.index);
    String path = normal(String.join(" ", c.path));
    String leaf = normal(c.leaf());
    if (!numeric) {
      if (LABEL.matcher(path).find()) return Role.of(Measure.LABEL);
      if (UNIT.matcher(leaf).matches()) return Role.of(Measure.UNIT);
      if (NOTE.matcher(path).find()) return Role.of(Measure.NOTE);
      if (NUMBER.matcher(leaf).matches()) return Role.of(Measure.NUMBER);
      // Kolom angka yang seluruhnya masih kosong tetap diberi arti dari judulnya.
      if (!empty(t, c.index)) return leaf.contains("PEKERJAAN") ? Role.of(Measure.LABEL) : Role.OTHER;
    }
    if (NUMBER.matcher(leaf).matches()) return Role.of(Measure.NUMBER);
    if (path.isEmpty()) return Role.OTHER;
    if (PRICE.matcher(leaf).find()) return new Role(Measure.PRICE, Period.NONE, Basis.NONE, variant(path), "");
    if (NOTE.matcher(leaf).find()) return Role.of(Measure.NOTE);

    boolean percent = PERCENT.matcher(leaf).find() || PERCENT.matcher(path).find() && !VOLUME.matcher(leaf).find()
        || percentCells(t, c.index);
    Period period = period(c.path);
    boolean money = AMOUNT.matcher(leaf).find() || AMOUNT.matcher(path).find() && !VOLUME.matcher(leaf).find()
        && !WEIGHT.matcher(leaf).find();
    String part = part(path);
    String variant = variant(path);
    if (money && !percent) return new Role(Measure.AMOUNT, period, Basis.NONE, variant, part);
    if (!percent && !WEIGHT.matcher(leaf).find() && VOLUME.matcher(path).find()
        && !(PROGRESS.matcher(leaf).find() && !VOLUME.matcher(leaf).find())) {
      return new Role(Measure.VOLUME, period, Basis.NONE, variant, part);
    }
    boolean weight = WEIGHT.matcher(path).find();
    boolean progress = PROGRESS.matcher(path).find();
    if (weight && period == Period.NONE && !progress) {
      return new Role(Measure.WEIGHT, Period.NONE, BY_SECTION.matcher(path).find() ? Basis.SECTION : Basis.CONTRACT,
          variant, part);
    }
    if (weight || progress || percent || RELATIVE.matcher(leaf).find()) {
      return new Role(Measure.PROGRESS, period == Period.NONE ? Period.CUMULATIVE : period, basis(leaf, path), variant,
          part);
    }
    if (!part.isEmpty() || period != Period.NONE) return new Role(Measure.VOLUME, period, Basis.NONE, variant, part);
    return Role.OTHER;
  }

  private static boolean empty(Table t, int c) {
    return t.rows.stream().allMatch(r -> r.cell(c) == null || r.cell(c).blank());
  }

  private static boolean percentCells(Table t, int c) {
    long marked = t.rows.stream().map(r -> r.number(c)).filter(n -> n != null && n.percent()).count();
    long all = t.rows.stream().map(r -> r.number(c)).filter(n -> n != null).count();
    return marked * 2 > all;
  }

  private static Basis basis(String leaf, String path) {
    for (String s : List.of(leaf, path)) {
      if (BY_ITEM.matcher(s).find()) return Basis.ITEM;
      if (BY_SECTION.matcher(s).find()) return Basis.SECTION;
      if (BY_CONTRACT.matcher(s).find()) return Basis.CONTRACT;
    }
    return Basis.NONE;
  }

  /** Judul yang paling dekat dengan isi kolom paling menentukan, jadi dibaca dari bawah. */
  private static Period period(List<String> path) {
    List<String> names = new ArrayList<>(path);
    Collections.reverse(names);
    for (String raw : names) {
      String s = normal(raw);
      if (PLAN.matcher(s).find()) return Period.PLAN;
      if (DEVIATION.matcher(s).find()) return Period.DEVIATION;
      if (REMAINING.matcher(s).find()) return Period.REMAINING;
      if (PREVIOUS.matcher(s).find()) return Period.PREVIOUS;
      if (CUMULATIVE.matcher(s).find()) return Period.CUMULATIVE;
      if (CURRENT.matcher(s).find()) return Period.CURRENT;
    }
    for (String raw : names) if (ACTUAL.matcher(normal(raw)).find()) return Period.CUMULATIVE;
    return Period.NONE;
  }

  private static String variant(String path) {
    Matcher m = VARIANT.matcher(path);
    String last = "";
    while (m.find()) last = m.group(1).startsWith("AM") ? "AMD " + m.group(2) : m.group(1) + " " + m.group(2);
    return !last.isEmpty() ? last : ORIGINAL.matcher(path).find() ? "AWAL" : "";
  }

  private static String part(String path) {
    if (SUPPLY.matcher(path).find()) return "pengadaan";
    if (TRANSPORT.matcher(path).find()) return "transportasi";
    if (ERECTION.matcher(path).find()) return "pemasangan";
    return WHOLE.matcher(path).find() ? "total" : "";
  }

  /**
   * Kata "total" di judul hanya berarti gabungan bila di sebelahnya memang ada kolom pengadaan, transportasi, atau
   * pemasangan.
   */
  private static void keepWholeWithParts(Table t) {
    for (Column c : t.columns) {
      if (c.pinned || !c.role.part().equals("total")) continue;
      Role r = c.role;
      boolean parts = t.columns.stream().map(x -> x.role)
          .anyMatch(x -> x.measure() == r.measure() && x.period() == r.period()
          && !x.part().isEmpty() && !x.part().equals("total"));
      if (!parts) c.role = new Role(r.measure(), r.period(), r.basis(), r.variant(), "");
    }
  }

  private static void longestText(Table t) {
    Column best = null;
    double longest = 6;
    for (Column c : t.columns) {
      if (c.pinned || t.numeric(c.index) || c.role.measure() == Measure.NOTE) continue;
      double average = t.rows.stream().map(r -> r.cell(c.index)).filter(x -> x != null && !x.blank())
          .mapToInt(x -> x.text().length()).average().orElse(0);
      if (average > longest) {
        longest = average;
        best = c;
      }
    }
    if (best != null) best.role = Role.of(Measure.LABEL);
  }
}

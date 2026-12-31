package io.github.matucup.ba.agent;

import io.github.matucup.ba.check.Audit;
import io.github.matucup.ba.pdf.BaException;
import io.github.matucup.ba.read.Cancel;
import io.github.matucup.ba.read.Vision;
import io.github.matucup.ba.table.Cell;
import io.github.matucup.ba.table.Column;
import io.github.matucup.ba.table.Role;
import io.github.matucup.ba.table.Role.Basis;
import io.github.matucup.ba.table.Role.Measure;
import io.github.matucup.ba.table.Role.Period;
import io.github.matucup.ba.table.Table;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Meminta Qwen menafsirkan judul kolom yang tidak dikenali aplikasi. Tebakannya tidak dipercaya begitu saja: baru
 * dipakai bila rumus yang mengikutinya terbukti cocok dengan angka di tabel.
 */
final class Interpreter {
  private static final Map<String, Role> CHOICES = new LinkedHashMap<>();
  private static final Map<String, String> MEANING = new LinkedHashMap<>();

  static {
    choice("VOLUME_KONTRAK", "volume atau jumlah menurut kontrak", Role.of(Measure.VOLUME));
    choice("VOLUME_LALU", "volume yang sudah dikerjakan sampai periode lalu",
        Role.of(Measure.VOLUME).with(Period.PREVIOUS));
    choice("VOLUME_INI", "volume yang dikerjakan pada periode ini", Role.of(Measure.VOLUME).with(Period.CURRENT));
    choice("VOLUME_KUMULATIF", "volume yang sudah dikerjakan sampai sekarang",
        Role.of(Measure.VOLUME).with(Period.CUMULATIVE));
    choice("VOLUME_SISA", "volume yang belum dikerjakan", Role.of(Measure.VOLUME).with(Period.REMAINING));
    choice("HARGA_SATUAN", "harga per satuan", Role.of(Measure.PRICE));
    choice("JUMLAH_HARGA", "volume dikali harga satuan", Role.of(Measure.AMOUNT));
    choice("BOBOT", "bobot pekerjaan dalam persen terhadap kontrak", Role.of(Measure.WEIGHT).with(Basis.CONTRACT));
    choice("PROGRES_LALU", "persentase progres sampai periode lalu", Role.of(Measure.PROGRESS).with(Period.PREVIOUS));
    choice("PROGRES_INI", "persentase progres pada periode ini", Role.of(Measure.PROGRESS).with(Period.CURRENT));
    choice("PROGRES_KUMULATIF", "persentase progres sampai sekarang",
        Role.of(Measure.PROGRESS).with(Period.CUMULATIVE));
    choice("LAIN", "bukan salah satu di atas", null);
  }

  private Interpreter() {}

  private static void choice(String code, String meaning, Role role) {
    CHOICES.put(code, role);
    MEANING.put(code, meaning);
  }

  /** @return banyaknya kolom yang berhasil diartikan */
  static int run(Document doc, Vision vision, Cancel cancel) throws BaException {
    int solved = 0;
    for (Table t : doc.tables()) {
      List<Column> unknown = t.columns.stream()
          .filter(c -> !c.pinned && c.role.measure() == Measure.OTHER && !c.path.isEmpty() && t.numeric(c.index))
          .toList();
      if (unknown.isEmpty() || unknown.size() > 24) continue;
      Map<Column, Role> guesses = parse(vision.ask(prompt(t, unknown), null, 40 + 14 * unknown.size(), cancel),
          unknown);
      if (guesses.isEmpty()) continue;
      Audit before = audit(doc, t);
      guesses.forEach((c, r) -> c.hint = r);
      doc.recheck(t);
      Audit after = audit(doc, t);
      int gained = after.matched() - before.matched();
      int broken = after.checked() - after.matched() - (before.checked() - before.matched());
      if (gained >= 2 && broken * 4 <= gained) {
        solved += guesses.size();
      } else {
        guesses.keySet().forEach(c -> c.hint = null);
        doc.recheck(t);
      }
    }
    return solved;
  }

  private static Audit audit(Document doc, Table t) {
    return doc.audits().get(doc.tables().indexOf(t));
  }

  static String prompt(Table t, List<Column> unknown) {
    StringBuilder s = new StringBuilder("Tabel lampiran progres pekerjaan konstruksi ini punya kolom:\n");
    for (Column c : t.columns) {
      s.append('K').append(c.index + 1).append(": ").append(c.title());
      List<String> samples = t.rows.stream().map(r -> r.cell(c.index)).filter(x -> x != null && !x.blank())
          .map(Cell::text).limit(3).toList();
      if (!samples.isEmpty()) s.append(" (contoh isi: ").append(String.join("; ", samples)).append(')');
      s.append('\n');
    }
    s.append("\nPilihan arti:\n");
    MEANING.forEach((code, text) -> s.append(code).append(" = ").append(text).append('\n'));
    s.append("\nTentukan arti kolom ").append(String.join(", ",
        unknown.stream().map(c -> "K" + (c.index + 1)).toList()))
        .append(". Jawab satu baris per kolom dengan format K1: PILIHAN, tanpa penjelasan.");
    return s.toString();
  }

  static Map<Column, Role> parse(String answer, List<Column> unknown) {
    Map<Column, Role> out = new LinkedHashMap<>();
    Matcher m = Pattern.compile("K(\\d{1,2})\\W{1,6}([A-Z]+(?:_[A-Z]+)?)").matcher(answer);
    while (m.find()) {
      int index = Integer.parseInt(m.group(1)) - 1;
      Role role = CHOICES.get(m.group(2));
      if (role != null) unknown.stream().filter(c -> c.index == index).findFirst().ifPresent(c -> out.put(c, role));
    }
    return out;
  }
}

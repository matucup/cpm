package io.github.matucup.ba.agent;

import io.github.matucup.ba.check.Audit;
import io.github.matucup.ba.check.Auditor;
import io.github.matucup.ba.table.Cell;
import io.github.matucup.ba.table.Column;
import io.github.matucup.ba.table.Headings;
import io.github.matucup.ba.table.Role;
import io.github.matucup.ba.table.Row;
import io.github.matucup.ba.table.Table;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Satu dokumen BA yang sedang atau sudah diperiksa. Semua disimpan di memori dan hilang saat aplikasi ditutup. */
public final class Document {
  public final String name;
  public final List<Page> pages = new CopyOnWriteArrayList<>();
  public final List<String> notes = new CopyOnWriteArrayList<>();
  /** Persentase progres yang disebut di surat, untuk dicocokkan dengan lampirannya. */
  public final List<Claim> claims = new CopyOnWriteArrayList<>();
  private List<Table> tables = List.of();
  private List<Audit> audits = List.of();
  /** Model yang membaca pindaian, atau kosong bila tidak dipakai. */
  public String model = "";

  public Document(String name) {
    this.name = name;
  }

  public synchronized List<Table> tables() {
    return tables;
  }

  public synchronized List<Audit> audits() {
    return audits;
  }

  /** Mengganti semua tabel, misalnya setelah satu halaman lagi selesai dibaca. */
  synchronized void tables(List<Table> fresh) {
    List<Audit> results = new ArrayList<>();
    for (Table t : fresh) results.add(judge(t));
    tables = List.copyOf(fresh);
    audits = List.copyOf(results);
  }

  private static Audit judge(Table t) {
    t.interpret();
    Headings.assign(t);
    return Auditor.run(t);
  }

  /** Memeriksa ulang satu tabel setelah isinya berubah. */
  synchronized void recheck(Table t) {
    List<Audit> results = new ArrayList<>(audits);
    results.set(tables.indexOf(t), judge(t));
    audits = List.copyOf(results);
  }

  private Table table(int id) {
    return tables.stream().filter(t -> t.id == id).findFirst()
        .orElseThrow(() -> new IllegalArgumentException("Tabel tidak ada."));
  }

  /** Pengguna membetulkan isi sebuah sel. */
  public synchronized void correct(int table, int row, int column, String text) {
    Table t = table(table);
    if (row < 0 || row >= t.rows.size()) throw new IllegalArgumentException("Baris tidak ada.");
    Row r = t.rows.get(row);
    Cell c = r.cell(column);
    if (c == null) throw new IllegalArgumentException("Sel tidak ada.");
    c.correct(text);
    recheck(t);
  }

  /** Pengguna menetapkan arti sebuah kolom; null mengembalikannya ke tebakan aplikasi. */
  public synchronized void assign(int table, int column, Role role) {
    Table t = table(table);
    if (column < 0 || column >= t.columns.size()) throw new IllegalArgumentException("Kolom tidak ada.");
    Column c = t.columns.get(column);
    c.pinned = role != null;
    if (role != null) c.role = role;
    recheck(t);
  }

  /**
   * Pernyataan progres di surat BA.
   *
   * @param text kalimat aslinya
   * @param percent persentase yang disebut, seperti tertulis
   */
  public record Claim(int page, String text, String percent) {}
}

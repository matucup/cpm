package io.github.matucup.ba.table;

/**
 * Arti sebuah kolom.
 *
 * @param variant versi BoQ yang dirujuk judulnya, misalnya "ATK 2"; kosong bila tidak disebut
 * @param part bagian pekerjaan (pengadaan, transportasi, pemasangan), atau "total"; kosong bila tidak disebut
 */
public record Role(Measure measure, Period period, Basis basis, String variant, String part) {

  public enum Measure {
    NUMBER("Nomor"), LABEL("Uraian"), UNIT("Satuan"), VOLUME("Volume"), PRICE("Harga satuan"), AMOUNT("Jumlah harga"),
    WEIGHT("Bobot"), PROGRESS("Progres"), NOTE("Keterangan"), OTHER("Lainnya");

    public final String text;

    Measure(String text) {
      this.text = text;
    }
  }

  public enum Period {
    NONE("", ""), PREVIOUS("s.d. periode lalu", "s.d. lalu"), CURRENT("periode ini", "ini"),
        CUMULATIVE("s.d. periode ini", "s.d. ini"),
    PLAN("rencana", "rencana"), DEVIATION("deviasi", "deviasi"), REMAINING("sisa", "sisa");

    public final String text;
    final String brief;

    Period(String text, String brief) {
      this.text = text;
      this.brief = brief;
    }
  }

  /** Persentase terhadap apa. */
  public enum Basis {
    NONE("", ""), CONTRACT("terhadap total kontrak", "thd kontrak"), SECTION("terhadap bagiannya", "thd bagian"),
    ITEM("terhadap itemnya sendiri", "thd item");

    public final String text;
    final String brief;

    Basis(String text, String brief) {
      this.text = text;
      this.brief = brief;
    }
  }

  public static final Role OTHER = of(Measure.OTHER);

  public static Role of(Measure m) {
    return new Role(m, Period.NONE, Basis.NONE, "", "");
  }

  public Role with(Basis b) {
    return new Role(measure, period, b, variant, part);
  }

  public Role with(Period p) {
    return new Role(measure, p, basis, variant, part);
  }

  public boolean is(Measure m, Period p) {
    return measure == m && period == p;
  }

  public boolean is(Measure m, Period p, Basis b) {
    return measure == m && period == p && basis == b;
  }

  /** Nilainya boleh dijumlahkan ke bawah. */
  public boolean additive() {
    return measure == Measure.AMOUNT || (measure == Measure.WEIGHT || measure == Measure.PROGRESS)
        && basis != Basis.ITEM;
  }

  /** Penjelasan lengkap, misalnya "Progres periode ini, terhadap itemnya sendiri (ATK 2)". */
  public String text() {
    return describe(period.text, basis.text);
  }

  /** Versi singkat untuk kepala tabel, misalnya "Progres ini, thd item (ATK 2)". */
  public String brief() {
    return describe(period.brief, basis.brief);
  }

  private String describe(String when, String against) {
    StringBuilder s = new StringBuilder(measure.text);
    if (!when.isEmpty()) s.append(' ').append(when);
    if (!part.isEmpty()) s.append(' ').append(part);
    if (!against.isEmpty()) s.append(", ").append(against);
    if (!variant.isEmpty()) s.append(" (").append(variant).append(')');
    return s.toString();
  }
}

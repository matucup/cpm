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
    NONE(""), PREVIOUS("s.d. periode lalu"), CURRENT("periode ini"), CUMULATIVE("s.d. periode ini"), PLAN("rencana"),
    DEVIATION("deviasi"), REMAINING("sisa");

    public final String text;

    Period(String text) {
      this.text = text;
    }
  }

  /** Persentase terhadap apa. */
  public enum Basis {
    NONE(""), CONTRACT("terhadap total kontrak"), SECTION("terhadap bagiannya"), ITEM("terhadap itemnya sendiri");

    public final String text;

    Basis(String text) {
      this.text = text;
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
    return measure == Measure.AMOUNT || (measure == Measure.WEIGHT || measure == Measure.PROGRESS) && basis != Basis.ITEM;
  }

  /** Penjelasan singkat, misalnya "Progres periode ini, terhadap itemnya sendiri (ATK 2)". */
  public String text() {
    StringBuilder s = new StringBuilder(measure.text);
    if (period != Period.NONE) s.append(' ').append(period.text);
    if (!part.isEmpty()) s.append(' ').append(part);
    if (basis != Basis.NONE) s.append(", ").append(basis.text);
    if (!variant.isEmpty()) s.append(" (").append(variant).append(')');
    return s.toString();
  }
}

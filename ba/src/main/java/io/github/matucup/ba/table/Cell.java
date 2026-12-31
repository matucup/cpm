package io.github.matucup.ba.table;

/** Satu sel tabel: isinya, letaknya di halaman, dan dari mana isinya diperoleh. */
public final class Cell {
  /** Asal isi sel, dari yang paling pasti. */
  public enum Source {
    /** Diketik atau dibenarkan pengguna. */
    USER,
    /** Lapisan teks PDF; angkanya pasti sama dengan yang tercetak. */
    TEXT,
    /** Dibaca Qwen dari gambar; bisa salah baca. */
    QWEN
  }

  public final int page;
  public final Box box;
  /** Lebar sel dalam kolom; sel gabungan lebih dari satu. */
  public final int span;
  private String text;
  private Source source;
  private Num number;
  /** Hasil baca Qwen lainnya yang berbeda dengan {@link #text}, untuk ditunjukkan kepada pengguna. */
  private String other;
  private int readings;

  public Cell(int page, Box box, int span, String text, Source source) {
    this.page = page;
    this.box = box;
    this.span = span;
    this.text = text == null ? "" : text;
    this.source = source;
    this.readings = source == Source.QWEN && !this.text.isEmpty() ? 1 : 0;
  }

  public String text() {
    return text;
  }

  public Source source() {
    return source;
  }

  public boolean blank() {
    return text.isBlank();
  }

  /** Angka di sel ini, atau null. */
  public Num number() {
    return number;
  }

  public String other() {
    return other;
  }

  /** Berapa kali Qwen membaca sel ini dengan hasil yang sekarang dipakai. */
  public int readings() {
    return readings;
  }

  /** Hanya hasil baca gambar yang boleh dirapikan; teks PDF dan koreksi pengguna dibiarkan apa adanya. */
  void mend(NumberStyle style) {
    if (source == Source.QWEN) text = Numbers.mend(text, style);
  }

  void interpret(NumberStyle style) {
    number = Numbers.parse(text, style);
  }

  /** Koreksi dari pengguna. */
  public void correct(String value) {
    if (value.strip().equals(text)) {
      source = Source.USER;
      other = null;
      return;
    }
    if (other == null) other = text;
    text = value.strip();
    source = Source.USER;
  }

  /** Qwen membaca ulang dan hasilnya sama. */
  public void confirm() {
    readings++;
  }

  /** Qwen membaca ulang dan hasilnya berbeda; pembacaan baru yang dipakai. */
  public void replace(String value, int votes) {
    other = text;
    text = value;
    readings = votes;
  }

  /** Qwen membaca ulang dan hasilnya berbeda, tetapi pembacaan lama tetap dipakai. */
  public void doubt(String value) {
    other = value;
  }
}

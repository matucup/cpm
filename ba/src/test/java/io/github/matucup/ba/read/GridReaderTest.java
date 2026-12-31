package io.github.matucup.ba.read;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.matucup.ba.SampleBa;
import io.github.matucup.ba.table.Box;
import io.github.matucup.ba.vision.Gray;
import io.github.matucup.ba.vision.Grid;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class GridReaderTest {
  private FakeQwen qwen;

  /** Isi setiap sel pada tata letak contoh. */
  public static Map<String, String> truth(SampleBa.Layout t) {
    Map<String, String> out = new HashMap<>();
    t.cells().forEach(d -> out.put(d.row() + "," + d.col(), d.text()));
    return out;
  }

  @BeforeEach void open() throws Exception {
    qwen = new FakeQwen(SampleBa.scanned(), truth(SampleBa.simple()));
  }

  private List<String> read() throws Exception {
    int[] done = {0};
    List<String> out = new GridReader(qwen, qwen.page, qwen.dpi, new Cancel(), n -> done[0] += n).read(qwen.grid);
    assertEquals(qwen.grid.slots.stream().filter(s -> !s.empty()).count(), done[0], "kemajuan mencakup semua sel");
    return out;
  }

  @Test void readsEveryCellInItsPlace() throws Exception {
    assertEquals(qwen.truth(), read());
    assertTrue(qwen.prompts.size() <= 4, "sel dibaca per kelompok, bukan satu per satu: " + qwen.prompts.size());
  }

  @Test void aRowWithAMissingCellIsReadAgain() throws Exception {
    qwen.garble = s -> s.replace("19,8834 | ", "");
    assertEquals(qwen.truth(), read());
  }

  @Test void aShiftedRowIsNoticedEvenIfTheCountIsRight() throws Exception {
    // Satu sel hilang dan satu lagi terulang: jumlahnya pas, letaknya salah.
    qwen.garble = s -> s.replace("9,1650 | 2,7315 | 0,8240 | 3,5555", "2,7315 | 0,8240 | 3,5555 | 14.664.575.000,00");
    assertEquals(qwen.truth(), read());
  }

  /** Terjadi pada model sungguhan: "INLAND TRANSPORT" dijawab sebagai dua nomor, dan seluruh isi lembar bergeser. */
  @Test void aSplitHeadingDoesNotShiftTheRestOfTheSheet() throws Exception {
    SampleBa.Layout table = SampleBa.plain("NO;URAIAN;PENGADAAN;TRANSPORTASI DALAM NEGERI;PEMASANGAN;NOMOR TOWER",
        "1;Besi;120,50;16,00;11,20;T.01", "2;Kawat;33,75;80,00;20,40;T.02", "3;Pipa;45,10;12,00;10,15;T.03");
    qwen = new FakeQwen(SampleBa.scanned(table), truth(table));
    qwen.splits = new String[] {"TRANSPORTASI", "DALAM NEGERI"};
    assertEquals(qwen.truth(), read());
  }

  @Test void aSkippedRowDoesNotShiftTheOthers() throws Exception {
    qwen.garble = s -> s.replaceFirst("B2: [^\\n]*\\n", "");
    assertEquals(qwen.truth(), read());
  }

  /** Model kecil terjebak mengulang "- | - | -" bila stripnya ikut dikirim, jadi strip dikenali dari bentuknya. */
  @Test void dashesNeverReachTheModel() throws Exception {
    String[][] body = Arrays.stream(SampleBa.SCAN).map(String[]::clone).toArray(String[][]::new);
    body[1][4] = "-";
    for (int c = 3; c < 6; c++) body[4][c] = "-";
    SampleBa.Layout table = SampleBa.simple(body);
    qwen = new FakeQwen(SampleBa.scanned(table), truth(table));
    qwen.garble = s -> {
      assertFalse(s.contains("| -"), s);
      return s;
    };
    assertEquals(qwen.truth(), read());
    assertEquals(4, read().stream().filter("-"::equals).count());
    assertTrue(qwen.prompts.stream().anyMatch(p -> p.contains("B1 = 4, B2 = 3")), "jumlah sel yang disebut tidak "
        + "menghitung strip: " + qwen.prompts);
    Gray row = new GridReader(qwen, qwen.page, qwen.dpi, new Cancel(), n -> {}).picture(qwen.grid,
        List.of(slot(3, 2), slot(3, 3), slot(3, 5)));
    assertEquals(3, words(row), "stripnya juga hilang dari gambar");
  }

  /** Sebaris dengan angka panjang, model kecil melewatkan "m3" atau menukarnya dengan volume di sebelahnya. */
  @Test void unitsAreReadApartFromTheNumbers() throws Exception {
    String[][] body = SampleBa.body(false);
    qwen = new FakeQwen(SampleBa.scan(SampleBa.photocopy(SampleBa.digital(body), 200, 0.5, 5)),
        truth(SampleBa.attachment(body)));
    int[] strips = {0};
    qwen.garble = s -> {
      strips[0]++;
      assertFalse(s.contains("m3") || s.contains("unit"), s);
      return s;
    };
    assertEquals(qwen.truth(), read());
    assertTrue(strips[0] > 0);
  }

  @Test void headingsAreNeverReadAsARow() throws Exception {
    SampleBa.Layout table = SampleBa.plain("NO;URAIAN;BERAT;PANJANG;LEBAR", "1;Besi;120,50;16,00;11,20",
        "2;Kawat;33,75;80,00;20,40");
    qwen = new FakeQwen(SampleBa.scanned(table), truth(table));
    qwen.garble = s -> {
      assertFalse(s.contains("PANJANG"), s);
      return s;
    };
    assertEquals(qwen.truth(), read());
  }

  private int slot(int row, int col) {
    for (int i = 0; i < qwen.grid.slots.size(); i++) {
      if (qwen.grid.slots.get(i).r0() == row && qwen.grid.slots.get(i).c0() == col) return i;
    }
    throw new AssertionError(row + "," + col);
  }

  /** Banyaknya kelompok tinta yang terpisah jauh di tengah gambar sebuah baris, tanpa garis tegaknya. */
  private static int words(Gray row) {
    int n = 0;
    int blank = 99;
    for (int x = 0; x < row.w; x++) {
      int dark = 0;
      for (int y = row.h / 4; y < row.h * 3 / 4; y++) if (row.at(x, y) < 150) dark++;
      if (dark >= row.h / 2 - 1) dark = 0;
      if (dark > 0 && blank > 12) n++;
      blank = dark > 0 ? 0 : blank + 1;
    }
    return n;
  }

  @Test void nonsenseIsNeverAccepted() throws Exception {
    qwen.garble = s -> "Maaf, saya tidak bisa membaca gambar ini.\n| | | | | | | |";
    assertEquals(qwen.truth(), read());
  }

  // ---------------------------------------------------------------- mengurai jawaban

  @Test void answersAreMatchedByLabel() {
    Map<Integer, String[]> rows = GridReader.rows("Berikut:\n**B1:** 1 | Galian | 2,00\n\nB3: 3 | Beton\nB3: terulang\nB9: di luar", 3);
    assertEquals(2, rows.size());
    assertEquals(3, rows.get(1).length);
    assertEquals(2, rows.get(3).length);
  }

  @Test void blankFieldsAreIgnored() {
    assertEquals(List.of("1", "Galian", "2,00"),
        GridReader.fields(new String[] {" ", "1", "Galian", "", "-", "2,00", " "}, 3));
    assertEquals(List.of("A.2", "GROUND WIRE", "5"), GridReader.fields(new String[] {"A.2 GROUND WIRE", "5"}, 3),
        "nomor yang menempel dipisahkan");
  }

  /** Sel selebar {@code units} angka, dengan tinggi huruf 20 piksel. */
  private static Grid.Slot wide(double units) {
    return new Grid.Slot(0, 0, 1, 1, new Box(0, 0, 300, 40), List.of(new Box(10, 10, 10 + (int) (units * 15.6), 30)));
  }

  @Test void aShortAnswerIsUsedOnlyWhereItsPlaceIsCertain() {
    List<Grid.Slot> cells = List.of(wide(2), wide(1), wide(7), wide(7), wide(12));
    // "Lot" dan "1" terlewat: angka panjang tidak mungkin berada di kolom sependek itu.
    assertArrayEquals(new String[] {null, null, "5,12345", "0,98765", "1.234.567,00"},
        GridReader.place(List.of("5,12345", "0,98765", "1.234.567,00"), cells, 1));
    // Salah satu dari dua sel yang sama lebar terlewat: tidak ada yang tahu yang mana.
    assertArrayEquals(new String[] {null, null, null, null, "1.234.567,00"},
        GridReader.place(List.of("5,12345", "1.234.567,00"), cells, 1));
    assertArrayEquals(new String[5], GridReader.place(List.of("1", "2", "3", "4", "5", "6"), cells, 1));
    assertArrayEquals(new String[5], GridReader.place(List.of(), cells, 1));
  }

  @Test void decorationIsRemovedButNumbersAreNot() {
    assertEquals("71,2345%", GridReader.clean("**71,2345%**"));
    assertEquals("m3", GridReader.clean("$m^3$"));
    assertEquals("Baja <10 mm", GridReader.clean("Baja <10 mm"));
    assertEquals("satu dua", GridReader.clean("satu<br>dua"));
  }

  @Test void sheetsKeepTheirNumbering() {
    Map<Integer, String> a = Sheet.parse("1: 38.1\n2: Uraian dua\nbaris\n4: 5,00\n", 4);
    assertEquals(Map.of(1, "38.1", 2, "Uraian dua baris", 4, "5,00"), a);
    assertEquals("1.4", Sheet.parse("1: 1.4", 1).get(1));
    assertEquals(Map.of(1, "satu", 2, "dua"), Sheet.parse("1. satu\n2. dua", 2));
  }

  @Test void theWidthOfTheInkLimitsTheAnswer() {
    Grid.Slot number = new Grid.Slot(0, 0, 1, 1, new Box(0, 0, 200, 40), List.of(new Box(20, 10, 160, 30)));
    assertTrue(GridReader.plausible("12.345678", number, 1));
    assertFalse(GridReader.plausible("Rp. 12,345,678,901.50", number, 1));
    assertFalse(GridReader.plausible("0", number, 1));
    // Judul dua baris yang dijawab separuh: sisanya akan menggeser semua judul di kanannya.
    Grid.Slot words = new Grid.Slot(0, 0, 1, 1, new Box(0, 0, 220, 70),
        List.of(new Box(50, 10, 160, 30), new Box(20, 40, 180, 60)));
    assertTrue(GridReader.plausible("INLAND TRANSPORT", words, 1));
    assertFalse(GridReader.plausible("INLAND", words, 1));
    Grid.Slot digit = new Grid.Slot(0, 0, 1, 1, new Box(0, 0, 60, 40), List.of(new Box(20, 10, 31, 30)));
    assertTrue(GridReader.plausible("3", digit, 1));
    assertFalse(GridReader.plausible("500", digit, 1));
  }

  @Test void endlessRepetitionIsCutShort() {
    assertTrue(Ollama.looping("B1: 0,12345 | 0,67890 | " + "- | ".repeat(70)));
    assertTrue(Ollama.looping("1: PEKERJAAN " + "SIPIL PEKERJAAN ".repeat(60)));
    assertTrue(Ollama.looping("B1: 1,23456 | " + "0,11111 | 0,22222 | 0,33333 | ".repeat(14)));
    StringBuilder zeros = new StringBuilder();
    for (int i = 1; i <= 6; i++) zeros.append("B").append(i).append(": ").append("0,00 | ".repeat(20)).append('\n');
    assertFalse(Ollama.looping(zeros), "baris yang seluruhnya nol itu wajar");
    assertFalse(Ollama.looping(""));
  }

  @Test void ollamaAddressesAreForgiving() {
    String[] in = {null, "11434", "0.0.0.0:11434", "192.168.1.5:9000", "http://localhost:11434/"};
    String[] out = {"http://127.0.0.1:11434", "http://127.0.0.1:11434", "http://127.0.0.1:11434",
        "http://192.168.1.5:9000", "http://localhost:11434"};
    assertArrayEquals(out, Arrays.stream(in).map(x -> Ollama.address(x).toString()).toArray());
    assertTrue(new Ollama("localhost").local());
    assertFalse(new Ollama("192.168.1.5").local());
  }
}

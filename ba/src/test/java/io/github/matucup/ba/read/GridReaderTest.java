package io.github.matucup.ba.read;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.matucup.ba.SampleBa;
import io.github.matucup.ba.table.Box;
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

  @Test void aSkippedRowDoesNotShiftTheOthers() throws Exception {
    qwen.garble = s -> s.replaceFirst("B2: [^\\n]*\\n", "");
    assertEquals(qwen.truth(), read());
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
        GridReader.align(new String[] {" ", "1", "Galian", "", "2,00", " "}, 3));
    assertEquals(List.of("A.2", "GROUND WIRE", "5"), GridReader.align(new String[] {"A.2 GROUND WIRE", "5"}, 3),
        "nomor yang menempel dipisahkan");
    assertNull(GridReader.align(new String[] {"1", "Galian"}, 3));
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
    Grid.Slot digit = new Grid.Slot(0, 0, 1, 1, new Box(0, 0, 60, 40), List.of(new Box(20, 10, 31, 30)));
    assertTrue(GridReader.plausible("3", digit, 1));
    assertFalse(GridReader.plausible("500", digit, 1));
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

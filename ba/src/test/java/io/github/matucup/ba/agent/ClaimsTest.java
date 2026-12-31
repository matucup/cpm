package io.github.matucup.ba.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.matucup.ba.PageRange;
import io.github.matucup.ba.SampleBa;
import io.github.matucup.ba.check.Tables;
import io.github.matucup.ba.read.Cancel;
import io.github.matucup.ba.read.FakeQwen;
import io.github.matucup.ba.read.GridReaderTest;
import io.github.matucup.ba.table.Table;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ClaimsTest {
  @ParameterizedTest
  @CsvSource(delimiter = ';', value = {
      "Dengan ini dinyatakan bahwa pekerjaan telah mencapai 71.2345 % sehingga pembayaran dapat diproses; 71.2345",
      "bersama ini disampaikan progres pembangunan sebesar 45,6789% (bulan ini); 45,6789",
      "prestasi pekerjaan adalah 100% sesuai kontrak; 100",
      "progres 45,10 % dengan deviasi -3,20 %; 45,10",
      "PPN 11% dari nilai pekerjaan;",
      "Retensi sebesar 5% ditahan sampai akhir masa pemeliharaan;",
      "Rencana progres 60% pada bulan ini;",
      "Kelembapan udara 80 %;"})
  void findsOnlyStatementsAboutProgress(String text, String percent) {
    List<String> found = Claims.find(1, text).stream().map(Document.Claim::percent).toList();
    assertEquals(percent == null ? List.of() : List.of(percent), found);
  }

  private static Document document(String total, String claim) {
    Document doc = new Document("uji.pdf");
    doc.tables(List.of(Tables.of("No;Uraian;Bobot (%);Progres (%) / Bulan Lalu;Progres (%) / Bulan Ini;Progres (%) / s.d Bulan Ini",
        "1;Material;60,0000;20,0000;5,0000;25,0000", "2;Sipil;40,0000;10,0000;6,0000;16,0000",
        ";Total;100,0000;30,0000;11,0000;" + total)));
    doc.claims.addAll(Claims.find(1, claim));
    return doc;
  }

  @Test void theLetterMustMatchTheAttachment() {
    Claims.Result same = Claims.compare(document("41,0000", "telah mencapai 41 %")).get(0);
    assertTrue(same.match() && same.note().contains("sama dengan total"), same.note());
    Claims.Result other = Claims.compare(document("41,0000", "telah mencapai 44,0000 %")).get(0);
    assertFalse(other.match());
    assertTrue(other.note().contains("44,0000%") && other.note().contains("41,0000%"), other.note());
  }

  @Test void copyingAWrongTotalIsNotAConfirmation() {
    Claims.Result r = Claims.compare(document("42,0000", "telah mencapai 42,0000 %")).get(0);
    assertFalse(r.match());
    assertTrue(r.note().contains("seharusnya 41,0000"), r.note());
  }

  @Test void qwenReadsTheLetterOfAScan() throws Exception {
    byte[] pdf = SampleBa.scanned();
    FakeQwen qwen = new FakeQwen(pdf, GridReaderTest.truth(SampleBa.simple()));
    qwen.letter = "Hasil pemeriksaan menyatakan bahwa pekerjaan tersebut telah mencapai 78,9385 % sampai dengan bulan Juni 2026";
    Document doc = new Document("contoh.pdf");
    new Inspector(qwen, Listener.SILENT, new Cancel()).run(pdf, doc, PageRange.ALL);
    List<Claims.Result> r = Claims.compare(doc);
    assertEquals(1, r.size());
    assertTrue(r.get(0).note().contains("seharusnya 77,9385"), r.get(0).note());
  }

  // ---------------------------------------------------------------- arti kolom menurut Qwen

  private static Document strange(String third) {
    Document doc = new Document("uji.pdf");
    doc.tables(List.of(Tables.of("No;Uraian;Pos A;Pos B;Pos C", "1;Tower;30,25;4,50;34,75",
        "2;Pondasi;12,00;3,25;15,25", "3;Kawat;8,50;1,25;" + third)));
    return doc;
  }

  @Test void unknownColumnsAreInterpretedByQwenAndProvenByTheNumbers() throws Exception {
    Document doc = strange("9,75");
    assertEquals(0, doc.audits().get(0).checked());
    int solved = Interpreter.run(doc, (prompt, image, max, cancel) -> {
      assertTrue(prompt.contains("K3: Pos A (contoh isi: 30,25; 12,00; 8,50)"), prompt);
      return "K3: VOLUME_LALU\nK4: VOLUME_INI\n**K5**: VOLUME_KUMULATIF";
    }, new Cancel());
    assertEquals(3, solved);
    assertEquals(3, doc.audits().get(0).matched());
  }

  @Test void aGuessThatDoesNotFitIsThrownAway() throws Exception {
    Document doc = strange("9,75");
    assertEquals(0, Interpreter.run(doc, (prompt, image, max, cancel) ->
        "K3: VOLUME_KUMULATIF\nK4: VOLUME_INI\nK5: VOLUME_LALU", new Cancel()));
    assertEquals(0, doc.audits().get(0).checked());
    assertTrue(doc.audits().get(0).findings().isEmpty(), "tebakan yang salah tidak boleh menuduh dokumennya");
  }

  @Test void knownTablesAreNotAskedAbout() throws Exception {
    Document doc = document("41,0000", "");
    assertEquals(0, Interpreter.run(doc, (prompt, image, max, cancel) -> {
      throw new AssertionError("tidak perlu bertanya");
    }, new Cancel()));
    Table t = doc.tables().get(0);
    assertTrue(t.columns.stream().allMatch(c -> c.hint == null));
  }
}

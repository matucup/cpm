package io.github.matucup.ba.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.matucup.ba.PageRange;
import io.github.matucup.ba.SampleBa;
import io.github.matucup.ba.check.Finding;
import io.github.matucup.ba.pdf.BaException;
import io.github.matucup.ba.read.Cancel;
import io.github.matucup.ba.read.FakeQwen;
import io.github.matucup.ba.read.GridReaderTest;
import io.github.matucup.ba.table.Cell;
import io.github.matucup.ba.table.Row;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Alur lengkap pada berita acara pindaian, dengan Qwen tiruan yang bisa disuruh salah baca. */
class InspectorTest {
  // Baris kerangka: 0 dan 1 header, 2 sampai 6 pekerjaan, 7 total. Kolom 3, 4, 5: lalu, ini, s.d. ini.
  private static final int TOTAL = 7;
  private byte[] pdf;
  private FakeQwen qwen;
  private final List<String> steps = new ArrayList<>();
  private final Document doc = new Document("contoh.pdf");

  @BeforeEach void open() throws Exception {
    pdf = SampleBa.scanned();
    qwen = new FakeQwen(pdf, GridReaderTest.truth(SampleBa.simple()));
  }

  private List<Finding> inspect() throws Exception {
    new Inspector(qwen, new Listener() {
      @Override public void step(String message) {
        steps.add(message);
      }
    }, new Cancel()).run(pdf, doc, PageRange.ALL);
    return doc.audits().get(0).findings();
  }

  private Cell cell(int gridRow, int column) {
    return doc.tables().get(0).rows.get(gridRow - 2).cell(column);
  }

  @Test void aMistakeInTheDocumentSurvivesRereading() throws Exception {
    List<Finding> found = inspect();
    assertEquals(1, found.size(), found::toString);
    Finding f = found.get(0);
    assertEquals("78,9385", f.written());
    assertEquals("77,9385", f.expected());
    assertEquals(2, f.evidence());
    assertEquals(Finding.Trust.REREAD, f.trust(), "sudah dibaca dua kali sebelum dokumennya disalahkan");
    assertTrue(steps.stream().anyMatch(s -> s.contains("membaca ulang")), steps::toString);
  }

  @Test void aMisreadingIsCorrectedInsteadOfBlamedOnTheDocument() throws Exception {
    qwen.misread(4, 4, 1, "1,4906").misread(2, 5, 1, "51,8195");
    List<Finding> found = inspect();
    assertEquals(1, found.size(), found::toString);
    assertEquals("78,9385", found.get(0).written(), "tinggal kesalahan yang memang ada di dokumen");
    assertEquals("1,4406", cell(4, 4).text());
    assertEquals("1,4906", cell(4, 4).other(), "hasil baca pertama tetap dicatat");
    assertEquals("51,3195", cell(2, 5).text());
    assertTrue(steps.stream().anyMatch(s -> s.contains("salah baca")), steps::toString);
  }

  @Test void theThirdReadingSettlesADisagreement() throws Exception {
    // Pembacaan pertama benar, yang kedua keliru: yang ketiga membenarkan yang pertama.
    qwen.misread(TOTAL, 5, 1.6, "78,9335");
    inspect();
    assertEquals("78,9385", cell(TOTAL, 5).text());
    assertTrue(cell(TOTAL, 5).readings() > 1);
  }

  @Test void threeDifferentReadingsAreLeftToTheUser() throws Exception {
    qwen.misread(TOTAL, 5, 1.6, "78,9335").misread(TOTAL, 5, 2.3, "78,9365");
    Finding f = inspect().get(0);
    assertEquals(Finding.Trust.UNSURE, f.trust());
    assertEquals("78,9335", cell(TOTAL, 5).other());
  }

  @Test void anUnreadableNumberIsReadAgain() throws Exception {
    qwen.misread(5, 3, 1, "2,73I5");
    assertEquals(1, inspect().size());
    assertEquals("2,7315", cell(5, 3).text());
  }

  /** Tanpa rumus pembanding, salah baca tidak akan pernah ketahuan dari hitungan. */
  @Test void numbersWithoutAFormulaAreReadTwice() throws Exception {
    SampleBa.Layout table = SampleBa.plain("NO;URAIAN;BERAT;PANJANG;LEBAR", "1;Besi;120,50;16,00;11,20",
        "2;Kawat;33,75;80,00;20,40", "3;Pipa;45,10;12,00;10,15");
    pdf = SampleBa.scanned(table);
    qwen = new FakeQwen(pdf, GridReaderTest.truth(table));
    qwen.misread(2, 3, 1, "30,00");
    assertTrue(inspect().isEmpty());
    List<Row> rows = doc.tables().get(0).rows;
    assertEquals("80,00", rows.get(1).cell(3).text());
    assertEquals("30,00", rows.get(1).cell(3).other());
    assertTrue(rows.get(0).cell(2).readings() >= 2);
    assertTrue(steps.stream().anyMatch(s -> s.contains("tidak punya rumus pembanding")), steps::toString);
  }

  /** Rumusnya tetap cocok tanpa desimal terakhir, karena batas pembulatannya ikut melonggar. */
  @Test void aLostLastDecimalIsNoticed() throws Exception {
    qwen.misread(4, 3, 1, "19,883");
    assertEquals(1, inspect().size());
    assertEquals("19,8834", cell(4, 3).text());
    assertEquals("19,883", cell(4, 3).other());
  }

  @Test void swappedNeighboursAreUntangled() throws Exception {
    // Model membalik urutan satuan dan volume pada satu baris: jumlah selnya tetap pas dan lebarnya mirip.
    String[][] body = SampleBa.body(false);
    pdf = SampleBa.scan(SampleBa.photocopy(SampleBa.digital(body), 200, 0.5, 5));
    qwen = new FakeQwen(pdf, GridReaderTest.truth(SampleBa.attachment(body)));
    qwen.misread(4, 2, 1, "32,5").misread(4, 3, 1, "m3 lt");
    assertTrue(inspect().isEmpty(), doc.audits().get(0).findings()::toString);
    assertEquals("m3", cell(4, 2).text());
    assertEquals("320,50", cell(4, 3).text());
  }

  @Test void swappedSeparatorsAreMended() throws Exception {
    qwen.misread(2, 2, 1, "62.4150");
    inspect();
    assertEquals(0, new java.math.BigDecimal("62.4150").compareTo(cell(2, 2).number().value()),
        "koma dan titik tertukar tidak mengubah angkanya");
  }

  /** Model yang diberi tahu jawabannya akan "membaca" jawaban itu walaupun yang tercetak berbeda. */
  @Test void qwenIsNeverToldWhatToExpect() throws Exception {
    qwen.misread(4, 4, 1, "1,4906");
    inspect();
    assertTrue(qwen.prompts.size() >= 4);
    for (String p : qwen.prompts) {
      assertFalse(p.contains("77,9385") || p.contains("1,4406") || p.contains("seharusnya"), p);
    }
  }

  @Test void stoppingKeepsWhatIsAlreadyThere() throws Exception {
    Cancel cancel = new Cancel();
    qwen.before = () -> {
      if (qwen.prompts.size() == 1) cancel.cancel();
    };
    assertThrows(Cancel.Cancelled.class, () ->
        new Inspector(qwen, Listener.SILENT, cancel).run(pdf, doc, PageRange.ALL));
    assertEquals(1, doc.pages.size());
  }

  @Test void userCorrectionsAreCheckedAtOnce() throws Exception {
    inspect();
    doc.correct(1, TOTAL - 2, 5, "77,9385");
    assertTrue(doc.audits().get(0).findings().isEmpty());
    assertEquals(Cell.Source.USER, cell(TOTAL, 5).source());
    doc.correct(1, TOTAL - 2, 5, "78,9385");
    assertEquals(1, doc.audits().get(0).findings().size());
    assertThrows(IllegalArgumentException.class, () -> doc.correct(1, 99, 5, "1"));
    assertThrows(IllegalArgumentException.class, () -> doc.correct(9, 0, 0, "1"));
  }

  @Test void onlyTheChosenPagesAreRead() throws Exception {
    new Inspector(qwen, Listener.SILENT, new Cancel()).run(pdf, doc, PageRange.parse("2-4"));
    assertTrue(doc.pages.isEmpty());
    assertTrue(qwen.prompts.isEmpty());
  }

  @Test void explainsUnusableFiles() {
    Inspector none = new Inspector(null, Listener.SILENT, new Cancel());
    assertTrue(assertThrows(BaException.class,
        () -> none.run("bukan pdf".getBytes(), doc, PageRange.ALL)).getMessage().contains("Format tidak dikenali"));
    assertTrue(assertThrows(BaException.class,
        () -> none.run("%PDF-1.4 rusak".getBytes(), doc, PageRange.ALL)).getMessage().contains("rusak"));
    assertTrue(assertThrows(BaException.class,
        () -> none.run(new byte[0], doc, PageRange.ALL)).getMessage().contains("kosong"));
  }
}

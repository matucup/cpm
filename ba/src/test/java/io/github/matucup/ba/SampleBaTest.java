package io.github.matucup.ba;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.matucup.ba.agent.Document;
import io.github.matucup.ba.agent.Inspector;
import io.github.matucup.ba.agent.Listener;
import io.github.matucup.ba.check.Audit;
import io.github.matucup.ba.check.Finding;
import io.github.matucup.ba.read.Cancel;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Berkas contoh yang ikut dibagikan harus menunjukkan persis kesalahan yang ditanam. */
class SampleBaTest {
  private static final Path DIR = Path.of("src/main/resources/contoh");

  @BeforeAll static void rewrite() throws Exception {
    if (!Boolean.getBoolean("tulis.contoh")) return;
    Files.createDirectories(DIR);
    Files.write(DIR.resolve("digital.pdf"), SampleBa.digital(SampleBa.body(true)));
    Files.write(DIR.resolve("pindaian.pdf"), SampleBa.scanned());
  }

  static Document inspect(byte[] pdf) throws Exception {
    Document doc = new Document("contoh.pdf");
    new Inspector(null, Listener.SILENT, new Cancel()).run(pdf, doc, PageRange.ALL);
    return doc;
  }

  @Test void digitalSampleShowsEveryPlantedMistake() throws Exception {
    Document doc = inspect(Files.readAllBytes(DIR.resolve("digital.pdf")));
    assertEquals(1, doc.tables().size());
    assertEquals(14, doc.tables().get(0).rows.size());
    Audit audit = doc.audits().get(0);
    assertEquals(4, audit.findings().size(), audit.findings()::toString);
    assertTrue(audit.checked() > 90, "banyak hubungan yang teruji: " + audit.checked());

    Finding swapped = find(audit, "A.3", 11);
    assertTrue(swapped.reason().contains("tertukar"), swapped.reason());
    assertTrue(swapped.evidence() >= 3, "beberapa hubungan menunjuk ke sel yang sama");
    Finding volume = find(audit, "B.3", 9);
    assertEquals("4,00", volume.written());
    assertEquals("3,00", volume.expected());
    Finding total = find(audit, "TOTAL", 11);
    assertTrue(total.reason().contains("C PEKERJAAN KOMISIONING") && total.reason().contains("tidak ikut dijumlahkan"),
        total.reason());
    assertTrue(total.impact().startsWith("Setara Rp "));
    assertEquals(Finding.Kind.LIMIT, find(audit, "A.2", 9).kind());
  }

  @Test void aCorrectAttachmentRaisesNothing() throws Exception {
    Document doc = inspect(SampleBa.digital(SampleBa.body(false)));
    Audit audit = doc.audits().get(0);
    assertEquals(audit.checked(), audit.matched());
    assertTrue(audit.findings().stream().noneMatch(f -> f.kind() == Finding.Kind.WRONG), audit.findings()::toString);
  }

  @Test void aScanWithoutQwenSaysSo() throws Exception {
    Document doc = inspect(Files.readAllBytes(DIR.resolve("pindaian.pdf")));
    assertTrue(doc.pages.get(0).scanned);
    assertEquals(1, doc.pages.get(0).tables);
    assertTrue(doc.tables().isEmpty());
    assertTrue(doc.notes.get(0).contains("Qwen belum siap"), doc.notes::toString);
  }

  private static Finding find(Audit audit, String row, int column) {
    return audit.findings().stream().filter(f -> f.place().startsWith(row) && f.column() == column).findFirst()
        .orElseThrow(() -> new AssertionError("Tidak ada temuan di " + row + " kolom " + column + ": "
        + audit.findings()));
  }
}

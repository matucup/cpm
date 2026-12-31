package io.github.matucup.ba.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.matucup.ba.PageRange;
import io.github.matucup.ba.SampleBa;
import io.github.matucup.ba.agent.Document;
import io.github.matucup.ba.agent.Inspector;
import io.github.matucup.ba.agent.Listener;
import io.github.matucup.ba.read.Cancel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReportTest {
  private static final String HOSTILE = "</script><script>alert(1)</script>\u0001=1+1";
  private static Document doc;

  @BeforeAll static void inspect() throws Exception {
    doc = new Document(HOSTILE + ".pdf");
    new Inspector(null, Listener.SILENT, new Cancel()).run(SampleBa.digital(SampleBa.body(true)), doc, PageRange.ALL);
    doc.correct(1, 1, 1, HOSTILE);
  }

  private static JsonNode embedded(String html) throws Exception {
    Matcher m = Pattern.compile("<script type=\"application/json\" id=\"data\">(.*?)</script>",
        Pattern.DOTALL).matcher(html);
    assertTrue(m.find());
    return new ObjectMapper().readTree(m.group(1));
  }

  @Test void htmlReportCannotBeInjected() throws Exception {
    String html = HtmlPage.report(Report.of(doc, true));
    assertFalse(html.contains("alert(1)</script>"));
    assertEquals(2, html.split("</script>", -1).length - 1, "hanya blok data dan skrip aplikasi");
    assertEquals(HOSTILE, embedded(html).get("tables").get(0).get("rows").get(1).get("cells").get(1).get("text").asText());
  }

  @Test void nothingIsLoadedFromTheNetwork() {
    String html = HtmlPage.report(Report.of(doc, true));
    assertFalse(Pattern.compile("(src|href)=\"https?:|@import|url\\(\\s*['\"]?https?:").matcher(html).find());
    assertTrue(html.contains("default-src 'none'"));
    assertFalse(html.contains("{{"), "semua penanda template terisi");
  }

  @Test void standaloneReportsCarryTheirEvidence() throws Exception {
    JsonNode data = embedded(HtmlPage.report(Report.of(doc, true)));
    for (JsonNode f : data.get("tables").get(0).get("findings")) {
      String key = "1:" + f.get("row").asInt() + ":" + f.get("column").asInt();
      assertTrue(data.get("evidence").path(key).asText().startsWith("data:image/jpeg;base64,"), key);
    }
    assertTrue(embedded(HtmlPage.app()).isNull());
  }

  @Test void excelKeepsNumbersMarksMistakesAndHasNoFormulas(@TempDir Path dir) throws Exception {
    Path file = Files.write(dir.resolve("uji.xlsx"), ExcelReport.render(Report.of(doc)));
    Map<String, String> parts = new HashMap<>();
    try (ZipFile zip = new ZipFile(file.toFile())) {
      for (ZipEntry e : Collections.list(zip.entries())) parts
          .put(e.getName(), new String(zip.getInputStream(e).readAllBytes(), StandardCharsets.UTF_8));
    }
    for (String sheet : new String[] {"Ringkasan", "Temuan", "Tabel 1 (hal 1)", "Rumus yang diperiksa"}) {
      assertTrue(parts.get("xl/workbook.xml").contains("name=\"" + sheet + "\""), sheet);
    }
    String table = parts.get("xl/worksheets/sheet3.xml");
    assertTrue(table.contains("<v>3666825000.00</v>") || table.contains("<v>3666825000</v>"),
        "rupiah disimpan sebagai angka");
    assertTrue(table.contains("<mergeCell "), "judul bertingkat tetap menyatu");
    assertTrue(parts.keySet().stream().anyMatch(n -> n.contains("comments")), "sel yang salah diberi keterangan");
    assertTrue(parts.values().stream().noneMatch(x -> x.contains("<f>")), "isi dokumen tidak boleh menjadi rumus");
    assertTrue(parts.values().stream().noneMatch(x -> x.indexOf('\u0001') >= 0), "karakter kontrol merusak file Excel");
  }

  @Test void excelReportWorksForDocumentsWithoutTables() throws Exception {
    assertTrue(ExcelReport.render(Report.of(new Document("kosong.pdf"))).length > 1000);
  }
}

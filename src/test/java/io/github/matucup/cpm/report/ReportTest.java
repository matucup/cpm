package io.github.matucup.cpm.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.matucup.cpm.Net;
import io.github.matucup.cpm.dcma.Options;
import io.github.matucup.cpm.model.Task;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReportTest {
  private static final String HOSTILE = "</script><script>alert(1)</script>|[x](javascript:1)\u0001=1+1";

  private static Report hostile() throws Exception {
    Net net = new Net();
    Task a = net.task(HOSTILE, 0, 5);
    Task b = net.task("B & C <i>", 5, 2);
    net.link(a, b);
    net.task("Lepas", 0, 1);
    net.schedule.title = HOSTILE;
    return Analyzer.run(net.schedule, Options.DEFAULT);
  }

  private static String embedded(String html) {
    Matcher m = Pattern.compile("<script type=\"application/json\" id=\"data\">(.*?)</script>", Pattern.DOTALL).matcher(html);
    assertTrue(m.find());
    return m.group(1);
  }

  @Test void htmlReportCannotBeInjected() throws Exception {
    String html = HtmlPage.report(hostile());
    assertFalse(html.contains("alert(1)</script>"));
    assertEquals(2, html.split("</script>", -1).length - 1, "hanya blok data dan skrip aplikasi");
    JsonNode data = new ObjectMapper().readTree(embedded(html));
    assertEquals(HOSTILE, data.get("project").get("title").asText(), "nama tetap utuh setelah dibaca kembali");
  }

  @Test void htmlReportLoadsNothingFromTheNetwork() throws Exception {
    String html = HtmlPage.report(hostile());
    assertFalse(Pattern.compile("(src|href)=\"https?:|@import|url\\(\\s*['\"]?https?:").matcher(html).find());
    assertTrue(html.contains("default-src 'none'"));
    assertFalse(html.contains("{{"), "semua penanda template terisi");
  }

  @Test void appPageHasNoData() {
    assertEquals("null", embedded(HtmlPage.app()));
  }

  @Test void markdownIsNeutralised() throws Exception {
    String md = MarkdownReport.render(hostile());
    assertFalse(md.contains("<script>"));
    assertFalse(Pattern.compile("(?<!\\\\)\\[x\\]\\(").matcher(md).find(), "tautan harus tampil sebagai teks biasa");
    assertFalse(Pattern.compile("(?m)^\\|.*[^\\\\]\\|\\\\\\[x").matcher(md).find(), "garis tegak tidak boleh menambah kolom");
    assertTrue(md.contains("&lt;/script&gt;"));
  }

  @Test void excelHasEverySheetAndNoFormulas(@TempDir Path dir) throws Exception {
    Path file = Files.write(dir.resolve("uji.xlsx"), ExcelReport.render(hostile()));
    Map<String, String> parts = new HashMap<>();
    try (ZipFile zip = new ZipFile(file.toFile())) {
      for (ZipEntry e : Collections.list(zip.entries())) {
        parts.put(e.getName(), new String(zip.getInputStream(e).readAllBytes(), StandardCharsets.UTF_8));
      }
    }
    String book = parts.get("xl/workbook.xml");
    for (String sheet : new String[] {"Ringkasan", "Rencana perbaikan", "Critical path", "Hampir kritis",
        "Beda dengan MS Project", "Temuan DCMA", "Pemeriksaan tambahan"}) {
      assertTrue(book.contains("name=\"" + sheet + "\""), sheet);
    }
    assertTrue(parts.values().stream().noneMatch(x -> x.contains("<f>")), "nama task tidak boleh menjadi rumus");
    assertTrue(parts.values().stream().noneMatch(x -> x.indexOf('\u0001') >= 0), "karakter kontrol merusak file Excel");
  }

  @Test void jsonIsCompleteAndFinite() throws Exception {
    JsonNode r = new ObjectMapper().readTree(Json.write(hostile()));
    assertEquals(14, r.get("checks").size());
    assertFalse(r.toString().contains("Infinity") || r.toString().contains("NaN"));
  }
}

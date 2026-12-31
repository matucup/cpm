package io.github.matucup.ba;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AppTest {
  /** Port tanpa Ollama, supaya hasil uji tidak bergantung pada komputer yang menjalankannya. */
  private static final String NONE = "127.0.0.1:9";

  @Test void writesEveryReport(@TempDir Path dir) throws Exception {
    Path file = Files.write(dir.resolve("BA Juni.pdf"), SampleBa.digital(SampleBa.body(true)));
    Path out = dir.resolve("hasil");
    assertEquals(0, App.run("periksa", file.toString(), "--keluar", out.toString(), "--ollama", NONE));
    for (String ext : new String[] {"html", "xlsx",
        "json"}) assertTrue(Files.size(out.resolve("BA Juni." + ext)) > 1000, ext);
    assertTrue(Files.readString(out.resolve("BA Juni.json")).contains("tidak ikut dijumlahkan"));
  }

  @Test void reportsFailuresThroughTheExitCode(@TempDir Path dir) throws Exception {
    Path bad = Files.writeString(dir.resolve("rusak.pdf"), "bukan pdf");
    assertEquals(1, App.run("periksa", bad.toString(), "--keluar", dir.toString(), "--ollama", NONE));
    assertEquals(1, App.run("periksa", dir.resolve("hilang.pdf").toString(), "--keluar", dir.toString(), "--ollama",
        NONE));
    assertFalse(Files.exists(dir.resolve("rusak.html")));
  }

  @Test void rejectsWrongUsage() {
    assertEquals(2, App.run("periksa"));
    assertEquals(2, App.run("periksa", "a.pdf", "--halaman", "tiga"));
    assertEquals(2, App.run("web", "--port", "delapan"));
    assertEquals(2, App.run("entahlah"));
    assertEquals(0, App.run("--help"));
    assertEquals(0, App.run("--version"));
  }

  @Test void pageRanges() {
    PageRange r = PageRange.parse(" 2, 5-7; 10 ");
    assertTrue(r.test(2) && r.test(5) && r.test(6) && r.test(7) && r.test(10));
    assertFalse(r.test(1) || r.test(4) || r.test(8));
    assertTrue(PageRange.parse("").test(99));
    assertTrue(PageRange.parse("8-6").test(7));
    assertThrows(IllegalArgumentException.class, () -> PageRange.parse("-3"));
  }
}

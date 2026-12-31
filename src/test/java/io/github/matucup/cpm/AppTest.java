package io.github.matucup.cpm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AppTest {
  @Test void writesEveryReport(@TempDir Path dir) throws Exception {
    Path file = Files.write(dir.resolve("Jadwal GI.xml"), SampleSchedule.xml());
    Path out = dir.resolve("hasil");
    assertEquals(0, App.run("evaluasi", file.toString(), "--keluar", out.toString(), "--target", "43",
        "--status-date", "2026-07-31"));
    for (String ext : new String[] {"html", "xlsx", "md", "json"}) {
      assertTrue(Files.size(out.resolve("Jadwal GI." + ext)) > 1000, ext);
    }
    assertTrue(Files.readString(out.resolve("Jadwal GI.md")).contains("Energize"));
  }

  @Test void reportsFailuresThroughTheExitCode(@TempDir Path dir) throws Exception {
    Path bad = Files.writeString(dir.resolve("rusak.mpp"), "ini bukan file mpp");
    assertEquals(1, App.run("evaluasi", bad.toString(), "--keluar", dir.toString()));
    assertEquals(1, App.run("evaluasi", dir.resolve("hilang.mpp").toString(), "--keluar", dir.toString()));
    assertFalse(Files.exists(dir.resolve("rusak.html")));
  }

  @Test void rejectsWrongUsage() {
    assertEquals(2, App.run("evaluasi"));
    assertEquals(2, App.run("evaluasi", "a.mpp", "--status-date", "30/06/2026"));
    assertEquals(2, App.run("entahlah"));
    assertEquals(0, App.run("--help"));
    assertEquals(0, App.run("--version"));
  }
}

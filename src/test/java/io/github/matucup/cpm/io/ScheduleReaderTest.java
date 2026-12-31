package io.github.matucup.cpm.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.matucup.cpm.SampleSchedule;
import io.github.matucup.cpm.model.Constraint;
import io.github.matucup.cpm.model.Schedule;
import io.github.matucup.cpm.model.Task;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ScheduleReaderTest {
  private static final String XML = new String(SampleSchedule.xml(), StandardCharsets.UTF_8);

  private static Schedule read(byte[] data) throws ScheduleException {
    return ScheduleReader.read(data, "uji.xml");
  }

  private static String error(byte[] data) {
    return assertThrows(ScheduleException.class, () -> read(data)).getMessage();
  }

  private static byte[] bytes(String text, Charset charset, int... bom) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (int b : bom) out.write(b);
    out.writeBytes(text.getBytes(charset));
    return out.toByteArray();
  }

  @Test void readsTasksLinksAndSettings() throws Exception {
    Schedule s = read(SampleSchedule.xml());
    Task komisioning = s.tasks.stream().filter(t -> t.id == 41).findFirst().orElseThrow();
    assertEquals(Constraint.MSO, komisioning.constraint);
    assertEquals(2, komisioning.preds.size());
    assertEquals("Pengujian dan komisioning", komisioning.parent.name);
    assertTrue(s.tasks.stream().anyMatch(t -> t.loe && t.id == 48), "LOE dikenali dari namanya");
    assertTrue(s.tasks.stream().anyMatch(t -> t.manual && t.id == 42));
    assertTrue(s.honorConstraints);
    assertEquals(8 * 3600, s.daySeconds);
  }

  @Test void acceptsEveryByteOrderMark() throws Exception {
    int tasks = read(SampleSchedule.xml()).tasks.size();
    assertEquals(tasks, read(bytes(XML, StandardCharsets.UTF_8, 0xEF, 0xBB, 0xBF)).tasks.size());
    assertEquals(tasks, read(bytes(XML.replace("UTF-8", "UTF-16"), StandardCharsets.UTF_16LE, 0xFF, 0xFE)).tasks.size());
  }

  @Test void rejectsOtherFilesWithAClearMessage() {
    assertTrue(error(new byte[0]).contains("kosong"));
    assertTrue(error("ini bukan jadwal sama sekali".getBytes(StandardCharsets.UTF_8)).contains("Format tidak dikenali"));
    assertTrue(error("PK\u0003\u0004 berkas zip lain".getBytes(StandardCharsets.UTF_8)).contains("Format tidak dikenali"));
    assertTrue(error("<catatan>halo</catatan>".getBytes(StandardCharsets.UTF_8)).contains("bukan ekspor"));
    byte[] ole = new byte[2048];
    ole[0] = (byte) 0xD0;
    ole[1] = (byte) 0xCF;
    ole[2] = 0x11;
    ole[3] = (byte) 0xE0;
    assertTrue(error(ole).contains("tidak dapat dibaca"));
  }

  @Test void refusesExternalEntities(@TempDir Path dir) throws Exception {
    Path secret = Files.writeString(dir.resolve("rahasia.txt"), "RAHASIA");
    String attack = XML.replaceFirst("<Project ", "<!DOCTYPE Project [<!ENTITY x SYSTEM \"" + secret.toUri()
        + "\">]><Project ").replaceFirst("<Name>[^<]*</Name>", "<Name>&x;</Name>");
    assertTrue(attack.contains("&x;"));
    assertFalse(error(attack.getBytes(StandardCharsets.UTF_8)).contains("RAHASIA"));
  }
}

package io.github.matucup.ba.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.matucup.ba.SampleBa;
import io.github.matucup.ba.vision.Gray;
import java.util.List;
import org.apache.pdfbox.pdmodel.font.FontMappers;
import org.junit.jupiter.api.Test;

class PdfFileTest {
  /** Contoh digital memakai Helvetica yang tidak tertanam: huruf tetap tergambar tanpa memindai font komputer. */
  @Test void missingFontsAreDrawnWithoutScanningTheSystem() throws Exception {
    PageImage page;
    try (PdfFile file = PdfFile.open(SampleBa.digital(SampleBa.body(true)))) {
      page = file.page(0);
    }
    assertInstanceOf(SubstituteFont.class, FontMappers.instance());
    List<Glyph> letters = page.glyphs().stream().filter(g -> g.text().equals("8")).toList();
    assertTrue(letters.size() > 20);
    assertEquals(0, letters.stream().filter(g -> !inked(page.image(), g)).count());
  }

  private static boolean inked(Gray image, Glyph g) {
    for (int y = (int) (g.y() - g.size()); y <= g.y(); y++) {
      for (int x = (int) g.x(); x <= g.x() + g.width(); x++) {
        if (x >= 0 && y >= 0 && x < image.w && y < image.h && image.at(x, y) < 128) return true;
      }
    }
    return false;
  }
}

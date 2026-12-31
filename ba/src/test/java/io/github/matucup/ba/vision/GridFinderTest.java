package io.github.matucup.ba.vision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.matucup.ba.SampleBa;
import io.github.matucup.ba.table.Box;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class GridFinderTest {
  private static List<Grid> find(Gray g, int dpi, double contrast) {
    return GridFinder.find(Ink.of(g, dpi / 8, contrast), dpi).stream().map(x -> x.splitBands(dpi)).toList();
  }

  /** Letak dan lebar gabungan setiap sel, tanpa isinya. */
  private static Map<String, Boolean> shape(Grid g) {
    return g.slots.stream().collect(Collectors.toMap(s -> s.r0() + "," + s.c0() + "," + s.r1() + "," + s.c1(),
        Grid.Slot::empty));
  }

  private static Map<String, Boolean> shape(SampleBa.Layout t) {
    return t.cells().stream().collect(Collectors.toMap(d -> d.row() + "," + d.col() + "," + (d.row() + d.rowSpan())
        + "," + (d.col() + d.colSpan()),
        d -> d.text().isEmpty()));
  }

  @ParameterizedTest(name = "{0} dpi, miring {1} derajat, derau {2}")
  @CsvSource({"200, 0, 0", "200, 0.9, 5", "200, -2.5, 6", "300, 1.4, 9", "150, 0.4, 3"})
  void findsEveryCellOfAScannedAttachment(int dpi, double tilt, double noise) throws Exception {
    Gray page = Gray.of(SampleBa.photocopy(SampleBa.digital(SampleBa.body(true)), dpi, tilt, noise));
    double angle = Deskew.angle(Ink.of(page, dpi / 8, 0.18));
    assertEquals(-tilt, angle, 0.06, "kemiringan terukur");
    List<Grid> grids = find(page.rotate(angle), dpi, 0.18);
    assertEquals(1, grids.size());
    assertEquals(shape(SampleBa.attachment(SampleBa.body(true))), shape(grids.get(0)),
        "sel, sel gabungan, dan sel kosong sama persis");
    assertFalse(grids.get(0).drawing(dpi));
  }

  /**
   * Pada huruf kecil, deretan angka tebal nyaris menyambung seperti garis dan pernah ikut terhapus bersama garis tabel.
   * Angkanya ditiru dengan balok supaya tidak bergantung pada font yang terpasang: 9 piksel tinta, celah 2 piksel, dan
   * celah 4 piksel di pemisah ribuan.
   */
  @Test void closelyPackedDigitsAreNotErasedAsRules() {
    Gray page = draw(1500, 460, g -> {
      for (int c = 0; c < 6; c++) g.drawLine(40 + 280 * c, 40, 40 + 280 * c, 420);
      for (int r = 0; r < 9; r++) g.drawLine(40, 40 + 47 * r, 1440, 40 + 47 * r);
      for (int r = 0; r < 8; r++) {
        for (int c = 0; c < 5; c++) for (int d = 0, x = 80 + 280 * c; d < 15; d++,
            x += d % 3 == 0 ? 13 : 11) g.fillRect(x, 58 + 47 * r, 9, 12);
      }
    });
    Grid grid = find(page, 300, 0.18).get(0);
    assertEquals(40, grid.slots.stream().filter(s -> s.lines().size() == 1 && s.lines().get(0).height() >= 10).count());
  }

  @Test void findsTheTableInsideALetter() throws Exception {
    Gray page = Gray.of(SampleBa.photocopy(SampleBa.letter(), 200, 0, 5));
    List<Grid> grids = find(page, 200, 0.18);
    assertEquals(1, grids.size());
    assertEquals(shape(SampleBa.simple()), shape(grids.get(0)));
  }

  // ---------------------------------------------------------------- bentuk yang sulit

  private static Gray draw(int w, int h, java.util.function.Consumer<Graphics2D> paint) {
    BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
    Graphics2D g = image.createGraphics();
    g.setColor(Color.WHITE);
    g.fillRect(0, 0, w, h);
    g.setColor(Color.BLACK);
    g.setStroke(new BasicStroke(2));
    g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 24));
    paint.accept(g);
    g.dispose();
    return Gray.of(image);
  }

  /**
   * "S/D BULAN INI" di tengah tiga kolom: huruf I terakhirnya bisa jatuh tepat di batas kolom di bawahnya. Bila dikira
   * garis, kolom terakhir kehilangan judul periodenya. Hurufnya ditiru dengan balok, 19 dari 33 piksel tinggi baris.
   */
  @Test void aLetterStandingOnAColumnBoundaryIsNotARule() {
    Gray page = draw(1000, 330, g -> {
      for (int y : new int[] {40, 73, 140, 210, 280}) g.drawLine(50, y, 950, y);
      for (int x : new int[] {50, 950}) g.drawLine(x, 40, x, 280);
      for (int x : new int[] {350, 650}) g.drawLine(x, 73, x, 280);
      for (int k = 0; k < 9; k++) g.fillRect(480 + 21 * k, 47, 4, 19);
      for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) g.drawString("12,34", 150 + 300 * c, 115 + 70 * r);
    });
    Grid grid = find(page, 300, 0.18).get(0);
    assertEquals(3, grid.cols);
    Grid.Slot title = grid.row(0).get(0);
    assertEquals(3, title.c1(), "judul gabungan tetap satu sel");
    assertTrue(title.lines().get(0).x1() >= 650, "huruf terakhirnya tidak ikut terhapus sebagai garis");
  }

  /** Garis hasil fotokopi sering jauh lebih pudar daripada tulisannya, dan kepekatannya tidak rata. */
  @Test void faintRulesAreFoundWithoutMistakingTextForThem() {
    int[] shades = {204, 222, 212, 230, 208, 226};
    Gray page = draw(1000, 330, g -> {
      for (int y : new int[] {40, 290}) g.drawLine(50, y, 950, y);
      for (int x : new int[] {50, 450, 700, 950}) g.drawLine(x, 40, x, 290);
      for (int r = 1; r < 5; r++) {
        for (int x = 52; x < 950; x += 30) {
          int shade = shades[(x / 30 + r) % shades.length];
          g.setColor(new Color(shade, shade, shade));
          g.fillRect(x, 40 + 50 * r, Math.min(30, 950 - x), 2);
        }
      }
      g.setColor(Color.BLACK);
      for (int r = 0; r < 5; r++) {
        g.drawString("URAIAN PEKERJAAN KE " + r, 60, 74 + 50 * r);
        g.drawString("1.250,00", 520, 74 + 50 * r);
        g.drawString("SELESAI", 780, 74 + 50 * r);
      }
    });
    Grid grid = find(page, 200, 0.18).get(0);
    assertEquals(5, grid.rows);
    assertEquals(15, grid.slots.size(), "tidak ada baris yang menyatu");
    assertTrue(grid.slots.stream().allMatch(s -> s.lines().size() == 1), "sisa garis tidak dikira tulisan");
  }

  /** Bila satu ruas garis nyaris hilang, dua baris data menyatu dan salah satu nilainya hilang diam-diam. */
  @Test void aRuleFadingInOneCellStillSeparatesTheRows() {
    Gray page = draw(1000, 330, g -> {
      for (int y : new int[] {40, 90, 140, 190, 240, 290}) g.drawLine(50, y, 950, y);
      for (int x : new int[] {50, 450, 700, 950}) g.drawLine(x, 40, x, 290);
      g.setColor(Color.WHITE);
      g.fillRect(455, 186, 240, 8);
      g.setColor(new Color(212, 212, 212));
      for (int x = 455; x < 695; x += 30) g.fillRect(x, 189, 22, 2);
      g.setColor(Color.BLACK);
      for (int r = 0; r < 5; r++) for (int c = 0; c < 3; c++) g.drawString("12,34", 100 + 250 * c + (c > 0 ? 130 : 0),
          74 + 50 * r);
    });
    Grid grid = find(page, 200, 0.18).get(0);
    assertEquals(15, grid.slots.size());
  }

  /** Denah dengan kop gambar di kanan; keterangan sudutnya bertanda derajat, yang letaknya di atas seperti koma terbalik. */
  private static void plan(Graphics2D g) {
    g.drawRect(40, 40, 2100, 1400);
    g.drawLine(1700, 40, 1700, 1440);
    for (int y : new int[] {200, 330, 520, 800, 1100, 1300}) g.drawLine(1700, y, 2140, y);
    for (int x : new int[] {1790, 1900, 2040}) g.drawLine(x, 800, x, 1100);
    for (int k = 0; k < 9; k++) {
      g.drawLine(150 + 160 * k, 100 + 37 * k, 150 + 160 * k, 1300 - 53 * k);
      g.drawLine(100 + 41 * k, 150 + 120 * k, 1600 - 67 * k, 150 + 120 * k);
      g.drawLine(200 + 150 * k, 180 + 90 * k, 280 + 150 * k, 260 + 90 * k);
      g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 16 + 9 * (k % 4)));
      g.drawString("B" + k, 170 + 160 * k, 200 + 110 * k);
      g.drawString("PT CONTOH", 1720, 100 + 150 * k);
      g.drawString("120°", 1950, 180 + 150 * k);
    }
  }

  /** Lembar hitungan sering berisi satu tabel kecil di atas denah. */
  @Test void aDrawingDoesNotTurnThePageUpsideDown() {
    Gray page = draw(2200, 1800, g -> {
      for (int y : new int[] {40, 90, 140}) g.drawLine(100, y, 1500, y);
      for (int x : new int[] {100, 200, 900, 1200, 1500}) g.drawLine(x, 40, x, 140);
      String[] text = {"NO", "URAIAN PEKERJAAN", "SATUAN", "VOLUME", "1", "Galian tanah", "m3", "1.234,50"};
      for (int k = 0; k < 8; k++) g.drawString(text[k], new int[] {120, 220, 920, 1220}[k % 4], 74 + 50 * (k / 4));
      g.translate(0, 200);
      plan(g);
    });
    assertEquals(0, Orientation.quarters(page, 200, 0.18));
  }

  @Test void anEngineeringDrawingIsNotATable() {
    Gray page = draw(2200, 1500, GridFinderTest::plan);
    Grid grid = find(page, 200, 0.18).get(0);
    assertTrue(grid.rows >= 3 && grid.cols >= 3 && grid.slots.stream().filter(s -> !s.empty()).count() >= 8,
        "sekilas memang mirip tabel");
    assertTrue(grid.drawing(200));
  }

  /** Lampiran BAPP sering tidak punya garis di antara baris datanya. */
  @Test void rowsWithoutRulesBetweenThemAreSeparated() {
    String[][] text = {{"NO", "URAIAN", "PROGRES", "PARSIAL"}, {"1", "Material", "61,2345", "80,1234"},
        {"2", "Transport", "3,4567", "90,1234"},
        {"3", "Erection", "1,2345", "12,3456"}, {"", "TOTAL", "65,9257", ""}};
    Gray page = draw(1100, 420, g -> {
      for (int x : new int[] {50, 150, 550, 800, 1050}) g.drawLine(x, 40, x, 380);
      for (int y : new int[] {40, 100, 320, 380}) g.drawLine(50, y, 1050, y);
      int[] y = {78, 140, 210, 280, 358};
      int[] x = {75, 170, 600, 850};
      for (int r = 0; r < 5; r++) for (int c = 0; c < 4; c++) g.drawString(text[r][c], x[c], y[r]);
    });
    Grid grid = find(page, 200, 0.18).get(0);
    assertEquals(5, grid.rows);
    assertEquals(4, grid.row(2).stream().filter(s -> !s.empty()).count());
  }

  @Test void aWrappedDescriptionStaysInOneRow() {
    Gray page = draw(1100, 330, g -> {
      for (int x : new int[] {50, 150, 550, 800, 1050}) g.drawLine(x, 40, x, 290);
      for (int y : new int[] {40, 100, 200, 290}) g.drawLine(50, y, 1050, y);
      for (int r = 0; r < 2; r++) {
        g.drawString("" + (r + 1), 80, 158 + 95 * r);
        g.drawString("Pengadaan dan pemasangan", 160, 140 + 95 * r);
        g.drawString("tower beserta aksesorinya", 160, 175 + 95 * r);
        g.drawString("12,50", 650, 158 + 95 * r);
        g.drawString("100,00", 880, 158 + 95 * r);
      }
      for (int c = 0; c < 4; c++) g.drawString("JUDUL", new int[] {60, 200, 600, 850}[c], 78);
    });
    Grid grid = find(page, 200, 0.18).get(0);
    assertEquals(3, grid.rows);
    assertEquals(2, grid.row(1).get(1).lines().size());
  }

  @Test void slightlyBentRulesAreFollowed() {
    // Kertas yang tidak rata membuat garis mendatar melengkung beberapa piksel.
    Gray page = draw(1400, 500, g -> {
      for (int r = 0; r < 6; r++) {
        for (int x = 50; x < 1350; x += 10) {
          int bend = (int) Math.round(7 * Math.sin(Math.PI * (x - 50) / 1300));
          int next = (int) Math.round(7 * Math.sin(Math.PI * (x - 40) / 1300));
          g.drawLine(x, 60 + 70 * r + bend, x + 10, 60 + 70 * r + next);
        }
      }
      for (int c = 0; c < 6; c++) {
        g.drawLine(50 + 260 * c, 60, 50 + 260 * c, 412);
        for (int r = 0; r < 5 && c < 5; r++) g.drawString("12,34", 120 + 260 * c, 108 + 70 * r);
      }
    });
    Grid grid = find(page, 200, 0.18).get(0);
    assertEquals(5, grid.rows);
    assertEquals(5, grid.cols);
    assertTrue(grid.slots.stream().allMatch(s -> s.lines().size() == 1));
  }

  @Test void underlinedTextAndLogosAreNotTables() {
    Gray page = draw(1100, 500, g -> {
      g.drawString("BERITA ACARA PEMERIKSAAN PEKERJAAN", 250, 80);
      g.drawLine(250, 88, 800, 88);
      g.fillRect(900, 30, 120, 90);
      g.drawString("Nomor: 012", 250, 130);
      g.drawLine(250, 138, 420, 138);
    });
    assertEquals(0, find(page, 200, 0.18).size());
  }

  @ParameterizedTest(name = "diputar {0} kali")
  @CsvSource({"0", "1", "2", "3"})
  void sidewaysAndUpsideDownScansAreRighted(int turned) throws Exception {
    Gray wide = Gray.of(SampleBa.photocopy(SampleBa.digital(SampleBa.body(true)), 200, 0.7, 5));
    Gray simple = Gray.of(SampleBa.photocopy(SampleBa.letter(), 200, -0.8, 5));
    for (Gray page : List.of(wide, simple)) assertEquals((4 - turned) % 4,
        Orientation.quarters(page.turn(turned), 200, 0.18));
  }

  @Test void turningFourTimesChangesNothing() {
    Gray g = draw(60, 40, x -> x.fillRect(5, 5, 20, 10));
    assertEquals(g.at(7, 7), g.turn(1).turn(1).turn(2).at(7, 7));
    assertEquals(0, g.turn(1).at(40 - 1 - 7, 7), "searah jarum jam");
    assertEquals(new Box(5, 5, 25, 15), Ink.of(g, 200, 0.18).bounds(new Box(0, 0, 60, 40)));
  }
}

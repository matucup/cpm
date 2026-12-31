package io.github.matucup.ba;

import io.github.matucup.ba.table.NumberStyle;
import io.github.matucup.ba.table.Numbers;
import io.github.matucup.ba.vision.Gray;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Random;
import java.util.TimeZone;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/**
 * Berita acara contoh. Proyek, perusahaan, dan angkanya fiktif. Dipakai uji otomatis dan tombol "Coba dengan contoh".
 *
 * <p>Kesalahan yang sengaja ditanam di berkas digital: volume B.3 salah jumlah, bobot A.3 dengan dua angka tertukar,
 * total bobot bulan ini yang melewatkan komisioning, dan volume A.2 yang melebihi kontrak. Di berkas pindaian: satu
 * angka salah pada totalnya.
 */
public final class SampleBa {
  private static final PDFont PLAIN = new PDType1Font(FontName.HELVETICA);
  private static final PDFont BOLD = new PDType1Font(FontName.HELVETICA_BOLD);

  private SampleBa() {}

  /** Satu sel yang digambar. */
  public record Drawn(int row, int col, int rowSpan, int colSpan, String text, char align, boolean bold) {}

  /** Tabel yang siap digambar; ukuran dalam poin. */
  public record Layout(double x, double y, double[] widths, double[] heights, double size, List<Drawn> cells) {
    double left(int c) {
      double v = x;
      for (int i = 0; i < c; i++) v += widths[i];
      return v;
    }

    double top(int r) {
      double v = y;
      for (int i = 0; i < r; i++) v += heights[i];
      return v;
    }
  }

  // ---------------------------------------------------------------- isi

  private record Item(String number, String name, String unit, String volume, String price, String before,
      String now) {}

  private static final List<Item> ITEMS = List.of(
      new Item("A", "PEKERJAAN SIPIL", "", "", "", "", ""),
      new Item("A.1", "Persiapan dan mobilisasi", "Ls", "1.00", "450000000.00", "0.80", "0.10"),
      new Item("A.2", "Pondasi serandang dan peralatan", "m3", "320.50", "2150000.00", "290.00", "42.00"),
      new Item("A.3", "Gedung kontrol", "m2", "240.00", "7250000.00", "96.00", "60.00"),
      new Item("A.4", "Jalan akses dan drainase", "m2", "1150.00", "685000.00", "230.00", "345.00"),
      new Item("B", "PEKERJAAN ELEKTROMEKANIKAL", "", "", "", "", ""),
      new Item("B.1", "Pemasangan serandang baja", "kg", "48500.00", "31500.00", "36375.00", "4850.00"),
      new Item("B.2", "Pemasangan trafo daya 60 MVA", "unit", "2.00", "1875000000.00", "1.00", "0.00"),
      new Item("B.3", "Pemasangan peralatan 150 kV", "set", "6.00", "640000000.00", "2.00", "1.00"),
      new Item("B.4", "Panel proteksi dan kabel kontrol", "Ls", "1.00", "1280000000.00", "0.25", "0.15"),
      new Item("C", "PEKERJAAN KOMISIONING", "", "", "", "", ""),
      new Item("C.1", "Uji individual", "Ls", "1.00", "325000000.00", "0.00", "0.20"),
      new Item("C.2", "Energize dan serah terima", "Ls", "1.00", "275000000.00", "0.00", "0.00"));

  private static final String[] TOP = {"NO", "URAIAN PEKERJAAN", "SAT", "VOLUME KONTRAK", "HARGA SATUAN (Rp)",
      "JUMLAH HARGA (Rp)", "BOBOT (%)"};
  private static final String[] SPANS = {"S/D BULAN LALU", "BULAN INI", "S/D BULAN INI"};

  /** Isi tabel lampiran digital tanpa header: 13 kolom, 13 baris pekerjaan, dan satu baris total. */
  public static String[][] body(boolean mistakes) {
    List<Item> items = new ArrayList<>(ITEMS);
    // Tanpa kesalahan, volume terpasang A.2 pas sampai 312 dari 320,50 m3.
    if (!mistakes) items.set(2, new Item("A.2", "Pondasi serandang dan peralatan", "m3", "320.50", "2150000.00",
        "290.00", "22.00"));
    int n = items.size();
    BigDecimal[] amount = new BigDecimal[n];
    BigDecimal whole = BigDecimal.ZERO;
    for (int i = 0; i < n; i++) {
      Item it = items.get(i);
      if (it.unit.isEmpty()) continue;
      amount[i] = new BigDecimal(it.volume).multiply(new BigDecimal(it.price)).setScale(2, RoundingMode.HALF_UP);
      whole = whole.add(amount[i]);
    }
    double[][] weight = new double[n + 1][4];
    BigDecimal[] sums = new BigDecimal[n + 1];
    Arrays.fill(sums, BigDecimal.ZERO);
    int section = 0;
    for (int i = 0; i < n; i++) {
      Item it = items.get(i);
      if (it.unit.isEmpty()) {
        section = i;
        continue;
      }
      double volume = Double.parseDouble(it.volume);
      double b = 100 * amount[i].doubleValue() / whole.doubleValue();
      double before = Double.parseDouble(it.before) / volume * b;
      double now = Double.parseDouble(it.now) / volume * b;
      double[] w = {b, before, now, before + now};
      for (int k = 0; k < 4; k++) {
        weight[i][k] = w[k];
        weight[section][k] += w[k];
        weight[n][k] += w[k];
      }
      sums[section] = sums[section].add(amount[i]);
      sums[i] = amount[i];
      sums[n] = sums[n].add(amount[i]);
    }
    String[][] out = new String[n + 1][13];
    for (int i = 0; i <= n; i++) {
      Item it = i < n ? items.get(i) : new Item("", "TOTAL", "", "", "", "", "");
      boolean leaf = !it.unit.isEmpty();
      out[i][0] = it.number;
      out[i][1] = it.name;
      out[i][2] = it.unit;
      out[i][3] = leaf ? id(it.volume, 2) : "";
      out[i][4] = leaf ? id(it.price, 2) : "";
      out[i][5] = Numbers.format(sums[i], 2, NumberStyle.COMMA);
      out[i][6] = Numbers.format(weight[i][0], 4, NumberStyle.COMMA);
      out[i][7] = leaf ? id(it.before, 2) : "";
      out[i][8] = leaf ? id(it.now, 2) : "";
      out[i][9] = leaf ? id(new BigDecimal(it.before).add(new BigDecimal(it.now)).toPlainString(), 2) : "";
      for (int k = 1; k < 4; k++) out[i][9 + k] = Numbers.format(weight[i][k], 4, NumberStyle.COMMA);
    }
    if (mistakes) {
      out[8][9] = "4,00";
      out[3][11] = swap(out[3][11]);
      out[n][11] = Numbers.format(weight[n][2] - weight[10][2], 4, NumberStyle.COMMA);
    }
    return out;
  }

  /** Menukar dua angka bersebelahan yang berbeda di belakang koma, kesalahan ketik yang paling sulit dilihat mata. */
  private static String swap(String s) {
    for (int i = s.indexOf(',') + 1; i + 1 < s.length(); i++) {
      if (s.charAt(i) != s.charAt(i + 1)) return s.substring(0, i) + s.charAt(i + 1) + s.charAt(i) + s.substring(i + 2);
    }
    throw new IllegalStateException("Tidak ada angka yang bisa ditukar di " + s);
  }

  private static String id(String value, int decimals) {
    return Numbers.format(new BigDecimal(value), decimals, NumberStyle.COMMA);
  }

  public static Layout attachment(String[][] body) {
    double[] widths = {26, 142, 24, 48, 66, 78, 42, 50, 46, 50, 46, 46, 46};
    double[] heights = new double[2 + body.length];
    Arrays.fill(heights, 15);
    heights[0] = 16;
    heights[1] = 24;
    List<Drawn> cells = new ArrayList<>();
    for (int c = 0; c < TOP.length; c++) cells.add(new Drawn(0, c, 2, 1, TOP[c], 'c', true));
    cells.add(new Drawn(0, 7, 1, 3, "VOLUME TERPASANG", 'c', true));
    cells.add(new Drawn(0, 10, 1, 3, "PROGRES TERHADAP KONTRAK (%)", 'c', true));
    for (int k = 0; k < 6; k++) cells.add(new Drawn(1, 7 + k, 1, 1, SPANS[k % 3], 'c', true));
    for (int r = 0; r < body.length; r++) {
      boolean total = r == body.length - 1;
      boolean bold = total || body[r][2].isEmpty();
      for (int c = 0; c < body[r].length; c++) {
        if (total && c == 0) continue;
        cells.add(total && c == 1 ? new Drawn(2 + r, 0, 1, 2, body[r][1], 'c', true)
            : new Drawn(2 + r, c, 1, 1, body[r][c], c == 1 ? 'l' : c == 0 || c == 2 ? 'c' : 'r', bold));
      }
    }
    return new Layout(66, 118, widths, heights, 7, cells);
  }

  /** Isi lampiran pindaian; totalnya seharusnya 77,9385. */
  public static final String[][] SCAN = {
      {"1", "Material dan peralatan", "62,4150", "48,2075", "3,1120", "51,3195"},
      {"2", "Transportasi", "2,1840", "1,6210", "0,1185", "1,7395"},
      {"3", "Pekerjaan sipil", "24,7360", "19,8834", "1,4406", "21,3240"},
      {"4", "Pemasangan", "9,1650", "2,7315", "0,8240", "3,5555"},
      {"5", "Komisioning", "1,5000", "0,0000", "0,0000", "0,0000"},
      {"", "TOTAL", "100,0000", "72,4434", "5,4951", "78,9385"}};

  public static Layout simple() {
    return simple(SCAN);
  }

  /** @param body baris seperti {@link #SCAN}; baris terakhir adalah total */
  public static Layout simple(String[][] body) {
    double[] widths = {32, 170, 66, 74, 66, 74};
    double[] heights = {18, 20, 18, 18, 18, 18, 18, 18};
    List<Drawn> cells = new ArrayList<>(List.of(new Drawn(0, 0, 2, 1, "NO", 'c', true),
        new Drawn(0, 1, 2, 1, "URAIAN PEKERJAAN", 'c', true),
        new Drawn(0, 2, 2, 1, "BOBOT (%)", 'c', true), new Drawn(0, 3, 1, 3, "PROGRES (%)", 'c', true)));
    for (int k = 0; k < 3; k++) cells.add(new Drawn(1, 3 + k, 1, 1, SPANS[k], 'c', true));
    for (int r = 0; r < body.length; r++) {
      boolean total = r == body.length - 1;
      for (int c = total ? 1 : 0; c < 6; c++) {
        cells.add(total && c == 1 ? new Drawn(2 + r, 0, 1, 2, "TOTAL", 'c', true)
            : new Drawn(2 + r, c, 1, 1, body[r][c], c == 0 ? 'c' : c == 1 ? 'l' : 'r', total));
      }
    }
    return new Layout(56, 250, widths, heights, 9, cells);
  }

  /** Tabel sederhana dari teks: baris pertama judul, sel dipisah titik koma. Kolom kedua berisi uraian. */
  public static Layout plain(String... rows) {
    int cols = rows[0].split(";", -1).length;
    double[] widths = new double[cols];
    Arrays.fill(widths, 80);
    widths[0] = 32;
    widths[1] = 170;
    double[] heights = new double[rows.length];
    Arrays.fill(heights, 18);
    List<Drawn> cells = new ArrayList<>();
    for (int r = 0; r < rows.length; r++) {
      String[] c = rows[r].split(";", -1);
      for (int k = 0; k < cols; k++) cells.add(new Drawn(r, k, 1, 1, c[k], 'c', r == 0));
    }
    return new Layout(56, 250, widths, heights, 9, cells);
  }

  // ---------------------------------------------------------------- menggambar

  private static void write(PDPageContentStream s, PDFont font, double size, double x, double y,
      String text) throws IOException {
    s.beginText();
    s.setFont(font, (float) size);
    s.newLineAtOffset((float) x, (float) y);
    s.showText(text);
    s.endText();
  }

  private static double width(PDFont font, double size, String text) throws IOException {
    return font.getStringWidth(text) / 1000 * size;
  }

  private static List<String> wrap(PDFont font, double size, String text, double room) throws IOException {
    List<String> lines = new ArrayList<>();
    for (String word : text.split(" ")) {
      int last = lines.size() - 1;
      if (last >= 0 && width(font, size, lines.get(last) + " " + word) <= room) lines.set(last,
          lines.get(last) + " " + word);
      else lines.add(word);
    }
    return lines;
  }

  /** @param pageHeight tinggi halaman; PDF mengukur dari bawah, tata letaknya dari atas */
  public static void draw(PDPageContentStream s, Layout t, double pageHeight) throws IOException {
    s.setLineWidth(0.6f);
    for (Drawn d : t.cells) {
      double x0 = t.left(d.col);
      double x1 = t.left(d.col + d.colSpan);
      double y0 = t.top(d.row);
      double y1 = t.top(d.row + d.rowSpan);
      s.addRect((float) x0, (float) (pageHeight - y1), (float) (x1 - x0), (float) (y1 - y0));
      s.stroke();
      PDFont font = d.bold ? BOLD : PLAIN;
      List<String> lines = d.text.isEmpty() ? List.of() : wrap(font, t.size, d.text, x1 - x0 - 4);
      double y = (y0 + y1) / 2 + t.size * 0.35 - (lines.size() - 1) * t.size * 0.58;
      for (String line : lines) {
        double w = width(font, t.size, line);
        double x = d.align == 'l' ? x0 + 3 : d.align == 'r' ? x1 - 3 - w : (x0 + x1 - w) / 2;
        write(s, font, t.size, x, pageHeight - y, line);
        y += t.size * 1.16;
      }
    }
  }

  private static void centred(PDPageContentStream s, PDFont font, double size, PDRectangle page, double y,
      String text) throws IOException {
    write(s, font, size, (page.getWidth() - width(font, size, text)) / 2, page.getHeight() - y, text);
  }

  private static byte[] save(PDDocument doc) throws IOException {
    // Tanggal tetap supaya berkas contoh tidak berubah setiap kali ditulis ulang.
    Calendar date = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
    date.setTimeInMillis(1_767_225_600_000L);
    doc.getDocumentInformation().setCreationDate(date);
    doc.getDocumentInformation().setTitle("Berita acara contoh (fiktif)");
    doc.setDocumentId(20260101L);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    doc.save(out);
    return out.toByteArray();
  }

  /** Lampiran digital satu halaman mendatar. */
  public static byte[] digital(String[][] body) throws IOException {
    try (PDDocument doc = new PDDocument()) {
      PDRectangle size = new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth());
      PDPage page = new PDPage(size);
      doc.addPage(page);
      try (PDPageContentStream s = new PDPageContentStream(doc, page)) {
        centred(s, BOLD, 12, size, 48, "LAMPIRAN BERITA ACARA KEMAJUAN PEKERJAAN");
        centred(s, PLAIN, 10, size, 64, "Pembangunan Gardu Induk 150 kV Contoh (data fiktif)");
        write(s, PLAIN, 8, 66, size.getHeight() - 88, "Nomor kontrak : 000.PJ/CONTOH/2026");
        write(s, PLAIN, 8, 66, size.getHeight() - 100, "Bulan : Juni 2026");
        draw(s, attachment(body), size.getHeight());
      }
      return save(doc);
    }
  }

  /** Berita acara satu halaman sebelum dipindai. */
  public static byte[] letter() throws IOException {
    return letter(simple());
  }

  private static byte[] letter(Layout table) throws IOException {
    try (PDDocument doc = new PDDocument()) {
      PDPage page = new PDPage(PDRectangle.A4);
      doc.addPage(page);
      PDRectangle size = PDRectangle.A4;
      try (PDPageContentStream s = new PDPageContentStream(doc, page)) {
        centred(s, BOLD, 13, size, 80, "BERITA ACARA PEMERIKSAAN KEMAJUAN PEKERJAAN");
        centred(s, PLAIN, 10, size, 96, "Nomor: 012.BA/CONTOH/2026");
        String[] text = {"Pada hari ini telah dilakukan pemeriksaan atas pekerjaan Pembangunan Gardu Induk 150 kV",
            "Contoh berdasarkan kontrak nomor 000.PJ/CONTOH/2026 (data fiktif).", "",
            "Hasil pemeriksaan menyatakan bahwa pekerjaan tersebut telah mencapai 78,9385 % sampai",
            "dengan bulan Juni 2026, dengan rincian sebagai berikut:"};
        for (int i = 0; i < text.length; i++) write(s, PLAIN, 11, 56, size.getHeight() - 140 - 17 * i, text[i]);
        draw(s, table, size.getHeight());
        write(s, PLAIN, 11, 56, size.getHeight() - 430,
            "Demikian berita acara ini dibuat untuk dipergunakan sebagaimana mestinya.");
        write(s, BOLD, 11, 90, size.getHeight() - 490, "PT Contoh Konstruksi");
        write(s, BOLD, 11, 370, size.getHeight() - 490, "Direksi Pekerjaan");
        s.setLineWidth(1.4f);
        for (double x : new double[] {110, 390}) {
          s.moveTo((float) x, size.getHeight() - 540);
          s.curveTo((float) x + 20, size.getHeight() - 505, (float) x + 30, size.getHeight() - 575, (float) x + 80,
              size.getHeight() - 520);
          s.stroke();
        }
      }
      return save(doc);
    }
  }

  /** Merender halaman pertama seolah-olah keluar dari mesin pindai: miring, berderau, dan terkompresi. */
  public static BufferedImage photocopy(byte[] pdf, int dpi, double degrees, double noise) throws IOException {
    try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(pdf)) {
      Gray clean = Gray.of(new PDFRenderer(doc).renderImageWithDPI(0, dpi, ImageType.GRAY)).rotate(degrees);
      Random random = new Random(7);
      for (int y = 0; y < clean.h; y++) {
        for (int x = 0; x < clean.w; x++) {
          double v = 238 + (clean.at(x, y) - 255) * 0.84 + random.nextGaussian() * noise;
          clean.set(x, y, (int) Math.max(0, Math.min(255, v)));
        }
      }
      return clean.image();
    }
  }

  /** PDF yang hanya berisi gambar, seperti hasil mesin pindai. */
  public static byte[] scan(BufferedImage... images) throws IOException {
    try (PDDocument doc = new PDDocument()) {
      for (BufferedImage image : images) {
        boolean wide = image.getWidth() > image.getHeight();
        PDRectangle size = wide ? new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth())
            : PDRectangle.A4;
        PDPage page = new PDPage(size);
        doc.addPage(page);
        PDImageXObject picture = JPEGFactory.createFromImage(doc, image, 0.55f);
        try (PDPageContentStream s = new PDPageContentStream(doc, page)) {
          s.drawImage(picture, 0, 0, size.getWidth(), size.getHeight());
        }
      }
      return save(doc);
    }
  }

  /** Berkas contoh pindaian yang ikut dibagikan bersama aplikasi. */
  public static byte[] scanned() throws IOException {
    return scanned(simple());
  }

  public static byte[] scanned(Layout table) throws IOException {
    return scan(photocopy(letter(table), 200, -0.8, 5));
  }
}

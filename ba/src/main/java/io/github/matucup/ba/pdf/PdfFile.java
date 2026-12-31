package io.github.matucup.ba.pdf;

import io.github.matucup.ba.vision.Gray;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.contentstream.operator.DrawObject;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.OperatorName;
import org.apache.pdfbox.contentstream.operator.state.Concatenate;
import org.apache.pdfbox.contentstream.operator.state.Restore;
import org.apache.pdfbox.contentstream.operator.state.Save;
import org.apache.pdfbox.contentstream.operator.state.SetMatrix;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.font.FontMappers;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;

/** File BA yang diunggah: PDF, atau foto dan hasil pindai berupa JPG/PNG. */
public final class PdfFile implements Closeable {
  private static final int DIGITAL_DPI = 200;
  private static final int MIN_SCAN_DPI = 150;
  private static final int MAX_SCAN_DPI = 300;
  /** Halaman ukuran A2 ke atas akan memakan memori sangat besar bila dirender penuh. */
  private static final double MAX_PIXELS = 30_000_000;

  static {
    FontMappers.set(new SubstituteFont());
  }

  private final PDDocument document;
  private final Gray picture;

  private PdfFile(PDDocument document, Gray picture) {
    this.document = document;
    this.picture = picture;
  }

  public static PdfFile open(byte[] data) throws BaException {
    if (data.length == 0) throw new BaException("File kosong.");
    if (!looksLikePdf(data)) {
      BufferedImage image = null;
      try {
        image = ImageIO.read(new ByteArrayInputStream(data));
      } catch (IOException | RuntimeException e) {
        // Ditangani di bawah: isinya bukan gambar yang utuh.
      }
      if (image == null) throw new BaException("Format tidak dikenali. Pilih file PDF, atau foto/pindaian JPG dan PNG.");
      return new PdfFile(null, Gray.of(image));
    }
    try {
      return new PdfFile(Loader.loadPDF(data), null);
    } catch (InvalidPasswordException e) {
      throw new BaException("PDF ini dikunci dengan kata sandi. Buka dulu di pembaca PDF, lalu simpan salinannya tanpa sandi.", e);
    } catch (IOException e) {
      throw new BaException("PDF ini rusak atau tidak lengkap, jadi tidak bisa dibuka.", e);
    }
  }

  /** Sebagian mesin pindai menambahkan beberapa byte sebelum penanda PDF. */
  private static boolean looksLikePdf(byte[] data) {
    String head = new String(data, 0, Math.min(1024, data.length), java.nio.charset.StandardCharsets.ISO_8859_1);
    return head.contains("%PDF-");
  }

  public int pages() {
    return document == null ? 1 : document.getNumberOfPages();
  }

  @Override public void close() throws IOException {
    if (document != null) document.close();
  }

  /** Merender halaman ke-{@code index} (mulai dari nol). */
  public PageImage page(int index) throws BaException {
    if (document == null) return photo();
    try {
      PDPage page = document.getPage(index);
      List<Glyph> points = glyphs(index);
      double covered = 0;
      double imageDpi = 0;
      for (Picture p : pictures(page)) {
        covered += p.share;
        if (p.share > 0.3) imageDpi = Math.max(imageDpi, p.dpi);
      }
      boolean scanned = covered > 0.5 && points.size() < 200 || points.isEmpty();
      int dpi = scanned && imageDpi > 0 ? (int) Math.round(Math.max(MIN_SCAN_DPI, Math.min(MAX_SCAN_DPI, imageDpi)))
          : DIGITAL_DPI;
      double area = page.getCropBox().getWidth() / 72.0 * page.getCropBox().getHeight() / 72.0;
      dpi = (int) Math.min(dpi, Math.sqrt(MAX_PIXELS / Math.max(area, 0.01)));
      Gray image = Gray.of(new PDFRenderer(document).renderImageWithDPI(index, dpi, ImageType.GRAY));
      double k = dpi / 72.0;
      List<Glyph> glyphs = scanned ? List.of() : points.stream()
          .map(g -> new Glyph(g.text(), g.x() * k, g.y() * k, g.width() * k, g.size() * k)).toList();
      return new PageImage(index + 1, image, dpi, glyphs, scanned);
    } catch (IOException e) {
      throw new BaException("Halaman " + (index + 1) + " tidak bisa dibaca: " + e.getMessage(), e);
    }
  }

  /** Foto tidak menyimpan ukuran kertas, jadi kerapatannya diperkirakan dengan menganggapnya selembar A4. */
  private PageImage photo() {
    double longest = Math.max(picture.w, picture.h) / 11.7;
    Gray image = longest > MAX_SCAN_DPI ? picture.scale(MAX_SCAN_DPI / longest) : picture;
    int dpi = (int) Math.round(Math.max(72, Math.min(MAX_SCAN_DPI, longest)));
    return new PageImage(1, image, dpi, List.of(), true);
  }

  // ---------------------------------------------------------------- lapisan teks

  private List<Glyph> glyphs(int index) throws IOException {
    Collector c = new Collector();
    c.setStartPage(index + 1);
    c.setEndPage(index + 1);
    c.writeText(document, Writer.nullWriter());
    return readable(c.found) ? c.found : List.of();
  }

  /** Font tanpa peta huruf menghasilkan simbol acak; lebih aman membaca gambarnya. */
  private static boolean readable(List<Glyph> glyphs) {
    long odd = glyphs.stream().filter(g -> g.text().codePoints().anyMatch(
        c -> c == 0xFFFD || c >= 0xE000 && c <= 0xF8FF || c < 0x20)).count();
    return odd * 5 < glyphs.size();
  }

  private static final class Collector extends PDFTextStripper {
    private final List<Glyph> found = new ArrayList<>();
    private final Map<String, List<Glyph>> seen = new HashMap<>();

    @Override protected void processTextPosition(TextPosition t) {
      // Lapisan OCR lama disimpan sebagai teks tak terlihat; isinya sering salah, jadi tidak dipakai.
      RenderingMode mode = getGraphicsState().getTextState().getRenderingMode();
      if (mode == RenderingMode.NEITHER || mode == RenderingMode.NEITHER_CLIP) return;
      String text = t.getUnicode();
      if (text == null || text.isBlank() || t.getDir() != 0) return;
      Glyph g = new Glyph(text, t.getX(), t.getY(), t.getWidth(), Math.max(1, t.getFontSizeInPt()));
      // Huruf tebal kadang dibuat dengan mencetak huruf yang sama dua kali di tempat yang nyaris sama. Batasnya harus
      // jauh lebih kecil daripada lebar huruf, supaya angka kembar seperti "22" tidak ikut terbuang.
      List<Glyph> same = seen.computeIfAbsent(text, k -> new ArrayList<>());
      for (Glyph o : same) {
        if (Math.abs(o.x() - g.x()) < 0.25 * g.width() && Math.abs(o.y() - g.y()) < 0.25 * g.width()) return;
      }
      same.add(g);
      found.add(g);
    }
  }

  // ---------------------------------------------------------------- gambar

  private record Picture(double share, double dpi) {}

  private static List<Picture> pictures(PDPage page) throws IOException {
    PictureFinder f = new PictureFinder(page);
    f.processPage(page);
    return f.found;
  }

  /** Mencari gambar di halaman beserta luas dan kerapatannya. */
  private static final class PictureFinder extends PDFStreamEngine {
    private final double area;
    private final List<Picture> found = new ArrayList<>();

    PictureFinder(PDPage page) {
      area = page.getCropBox().getWidth() * page.getCropBox().getHeight();
      addOperator(new Concatenate(this));
      addOperator(new DrawObject(this));
      addOperator(new Save(this));
      addOperator(new Restore(this));
      addOperator(new SetMatrix(this));
    }

    @Override protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
      if (OperatorName.DRAW_OBJECT.equals(operator.getName()) && !operands.isEmpty()
          && operands.get(0) instanceof COSName name) {
        PDXObject object = getResources().getXObject(name);
        if (object instanceof PDImageXObject image) {
          Matrix m = getGraphicsState().getCurrentTransformationMatrix();
          double w = Math.hypot(m.getScaleX(), m.getShearY());
          double h = Math.hypot(m.getShearX(), m.getScaleY());
          found.add(new Picture(w * h / area, w == 0 ? 0 : image.getWidth() / (w / 72)));
        } else if (object instanceof PDFormXObject form) {
          showForm(form);
        }
      } else {
        super.processOperator(operator, operands);
      }
    }
  }
}

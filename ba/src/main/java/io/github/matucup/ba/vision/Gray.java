package io.github.matucup.ba.vision;

import io.github.matucup.ba.table.Box;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

/** Gambar abu-abu 8 bit; 0 hitam, 255 putih. */
public final class Gray {
  public final int w;
  public final int h;
  final byte[] px;

  public Gray(int w, int h) {
    this(w, h, new byte[w * h]);
    Arrays.fill(px, (byte) 255);
  }

  private Gray(int w, int h, byte[] px) {
    this.w = w;
    this.h = h;
    this.px = px;
  }

  public static Gray of(BufferedImage source) {
    BufferedImage image = source;
    if (source.getType() != BufferedImage.TYPE_BYTE_GRAY) {
      image = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
      Graphics2D g = image.createGraphics();
      g.setColor(Color.WHITE);
      g.fillRect(0, 0, image.getWidth(), image.getHeight());
      g.drawImage(source, 0, 0, null);
      g.dispose();
    }
    int w = image.getWidth();
    int h = image.getHeight();
    byte[] data = ((DataBufferByte) image.getRaster().getDataBuffer()).getData();
    if (data.length == w * h) return new Gray(w, h, data.clone());
    byte[] copy = new byte[w * h];
    image.getRaster().getDataElements(0, 0, w, h, copy);
    return new Gray(w, h, copy);
  }

  public int at(int x, int y) {
    return px[y * w + x] & 0xFF;
  }

  public void set(int x, int y, int v) {
    px[y * w + x] = (byte) v;
  }

  public BufferedImage image() {
    BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
    System.arraycopy(px, 0, ((DataBufferByte) out.getRaster().getDataBuffer()).getData(), 0, px.length);
    return out;
  }

  public Gray crop(Box box) {
    Box b = box.clamp(w, h);
    Gray out = new Gray(Math.max(1, b.width()), Math.max(1, b.height()));
    for (int y = 0; y < b.height(); y++) {
      System.arraycopy(px, (b.y0() + y) * w + b.x0(), out.px, y * out.w, b.width());
    }
    return out;
  }

  public Gray scale(double factor) {
    int nw = Math.max(1, (int) Math.round(w * factor));
    int nh = Math.max(1, (int) Math.round(h * factor));
    if (nw == w && nh == h) return this;
    BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_BYTE_GRAY);
    Graphics2D g = out.createGraphics();
    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, factor < 1
        ? RenderingHints.VALUE_INTERPOLATION_BILINEAR : RenderingHints.VALUE_INTERPOLATION_BICUBIC);
    g.drawImage(factor < 0.5 ? halved().image() : image(), 0, 0, nw, nh, null);
    g.dispose();
    return Gray.of(out);
  }

  /** Rata-rata tiap 2x2 piksel, supaya garis tipis tidak hilang saat gambar diperkecil banyak. */
  private Gray halved() {
    Gray out = new Gray(Math.max(1, w / 2), Math.max(1, h / 2));
    for (int y = 0; y < out.h; y++) {
      for (int x = 0; x < out.w; x++) {
        int x2 = Math.min(w - 1, 2 * x + 1);
        int y2 = Math.min(h - 1, 2 * y + 1);
        out.set(x, y, (at(2 * x, 2 * y) + at(x2, 2 * y) + at(2 * x, y2) + at(x2, y2) + 2) / 4);
      }
    }
    return out;
  }

  /** Memutar searah jarum jam sebanyak {@code quarters} kali 90 derajat. */
  public Gray turn(int quarters) {
    int q = Math.floorMod(quarters, 4);
    if (q == 0) return this;
    Gray out = q == 2 ? new Gray(w, h) : new Gray(h, w);
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        byte v = px[y * w + x];
        int nx = q == 1 ? h - 1 - y : q == 2 ? w - 1 - x : y;
        int ny = q == 1 ? x : q == 2 ? h - 1 - y : w - 1 - x;
        out.px[ny * out.w + nx] = v;
      }
    }
    return out;
  }

  /** Memutar terhadap titik tengah; bagian yang kosong diisi warna latar. */
  public Gray rotate(double degrees) {
    double rad = Math.toRadians(degrees);
    double cos = Math.cos(rad);
    double sin = Math.sin(rad);
    double cx = (w - 1) / 2.0;
    double cy = (h - 1) / 2.0;
    Gray out = new Gray(w, h);
    for (int y = 0; y < h; y++) {
      double dy = y - cy;
      double sx = cx - cx * cos + dy * sin;
      double sy = cy + cx * sin + dy * cos;
      for (int x = 0; x < w; x++, sx += cos, sy -= sin) {
        int ix = (int) Math.floor(sx);
        int iy = (int) Math.floor(sy);
        if (ix < 0 || iy < 0 || ix + 1 >= w || iy + 1 >= h) continue;
        double fx = sx - ix;
        double fy = sy - iy;
        int i = iy * w + ix;
        double top = (px[i] & 0xFF) * (1 - fx) + (px[i + 1] & 0xFF) * fx;
        double bottom = (px[i + w] & 0xFF) * (1 - fx) + (px[i + w + 1] & 0xFF) * fx;
        out.px[y * w + x] = (byte) Math.round(top * (1 - fy) + bottom * fy);
      }
    }
    return out;
  }

  /** Menutup sebuah kotak dengan warna latar di sekelilingnya. */
  public void cover(Box box) {
    Box ring = box.grow(1).clamp(w, h);
    Box inside = box.clamp(w, h);
    long sum = 0;
    int n = 0;
    for (int y = ring.y0(); y < ring.y1(); y++) {
      for (int x = ring.x0(); x < ring.x1(); x++) {
        if (inside.contains(x, y)) continue;
        sum += at(x, y);
        n++;
      }
    }
    int paper = n == 0 ? 255 : (int) (sum / n);
    for (int y = inside.y0(); y < inside.y1(); y++) {
      for (int x = inside.x0(); x < inside.x1(); x++) set(x, y, paper);
    }
  }

  /** Menempelkan gambar lain dengan pojok kiri atas di (x, y). */
  public void paste(Gray g, int x, int y) {
    for (int r = Math.max(0, -y); r < g.h && y + r < h; r++) {
      for (int c = Math.max(0, -x); c < g.w && x + c < w; c++) px[(y + r) * w + x + c] = g.px[r * g.w + c];
    }
  }

  public byte[] png() {
    return write("png", 1);
  }

  public byte[] jpeg(double quality) {
    return write("jpeg", quality);
  }

  private byte[] write(String format, double quality) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ImageWriter writer = ImageIO.getImageWritersByFormatName(format).next();
    try (ImageOutputStream stream = ImageIO.createImageOutputStream(out)) {
      writer.setOutput(stream);
      ImageWriteParam param = writer.getDefaultWriteParam();
      if (quality < 1) {
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality((float) quality);
      }
      writer.write(null, new IIOImage(image(), null, null), param);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } finally {
      writer.dispose();
    }
    return out.toByteArray();
  }
}

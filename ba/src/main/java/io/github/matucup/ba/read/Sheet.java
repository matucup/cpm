package io.github.matucup.ba.read;

import io.github.matucup.ba.vision.Gray;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lembar potongan: beberapa sel dipotong dari halaman lalu disusun ke bawah dengan nomor. Model kecil sering salah
 * menempatkan kolom, tetapi menyalin daftar bernomor hampir selalu tepat.
 */
final class Sheet {
  private static final int LABEL = 64;
  private static final int GAP = 16;
  private static final Pattern COLON = Pattern.compile("^\\W{0,3}(\\d{1,3})\\s*:\\s?(.*)$");
  private static final Pattern OTHER = Pattern.compile("^\\W{0,3}(\\d{1,3})\\s*[.)|\\]-]\\s(.*)$");

  private Sheet() {}

  static Gray compose(List<Gray> pieces) {
    int w = LABEL + 24 + pieces.stream().mapToInt(p -> p.w).max().orElse(1);
    int h = GAP + pieces.stream().mapToInt(p -> Math.max(p.h, 30) + GAP).sum();
    BufferedImage image = new BufferedImage(Math.max(w, 220), h, BufferedImage.TYPE_BYTE_GRAY);
    Graphics2D g = image.createGraphics();
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
    g.setColor(Color.WHITE);
    g.fillRect(0, 0, image.getWidth(), h);
    g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 22));
    int y = GAP;
    for (int i = 0; i < pieces.size(); i++) {
      Gray p = pieces.get(i);
      int row = Math.max(p.h, 30);
      g.setColor(Color.BLACK);
      g.drawString((i + 1) + ":", 8, y + row / 2 + 8);
      g.drawImage(p.image(), LABEL + 12, y + (row - p.h) / 2, null);
      g.setColor(new Color(190, 190, 190));
      g.drawLine(0, y + row + GAP / 2, image.getWidth(), y + row + GAP / 2);
      y += row + GAP;
    }
    g.dispose();
    return Gray.of(image);
  }

  /** Potongan baris tabel yang ditumpuk rapat, masing-masing dengan label B1, B2, dan seterusnya di tepi kiri. */
  static Gray labelled(List<Gray> strips) {
    int w = LABEL + strips.stream().mapToInt(p -> p.w).max().orElse(1);
    int h = strips.stream().mapToInt(p -> Math.max(p.h, 26)).sum();
    BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
    Graphics2D g = image.createGraphics();
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
    g.setColor(Color.WHITE);
    g.fillRect(0, 0, w, h);
    g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 21));
    g.setColor(Color.BLACK);
    int y = 0;
    for (int i = 0; i < strips.size(); i++) {
      Gray p = strips.get(i);
      int row = Math.max(p.h, 26);
      g.drawString("B" + (i + 1), 8, y + row / 2 + 8);
      g.drawImage(p.image(), LABEL, y, null);
      y += row;
    }
    g.dispose();
    return Gray.of(image);
  }

  static String prompt(int n) {
    return "Gambar ini berisi " + n + " potongan teks bernomor 1 sampai " + n
        + ", dipisahkan garis abu-abu. Salin setiap potongan persis seperti "
        + "tertulis, satu baris jawaban per nomor dengan format \"nomor: teks\". Bila satu potongan terdiri atas beberapa baris, gabungkan dengan spasi. "
        + "Jangan mengubah angka, titik, koma, atau tanda persen. Bila potongannya kosong, tulis nomornya saja.";
  }

  /** Jawaban per nomor; nomor yang tidak dijawab tidak ada di hasil. */
  static Map<Integer, String> parse(String answer, int n) {
    Map<Integer, String> out = parse(answer, n, COLON);
    return out.isEmpty() ? parse(answer, n, OTHER) : out;
  }

  private static Map<Integer, String> parse(String answer, int n, Pattern line) {
    Map<Integer, String> out = new TreeMap<>();
    int last = 0;
    for (String raw : answer.split("\\R")) {
      String s = raw.strip();
      Matcher m = line.matcher(s);
      int k = m.matches() ? Integer.parseInt(m.group(1)) : 0;
      if (k > last && k <= n) {
        last = k;
        out.put(k, m.group(2).strip());
      } else if (last > 0 && !s.isEmpty() && !s.startsWith("```")) {
        // Potongan beberapa baris yang tetap dijawab beberapa baris, kadang dengan nomor baru.
        out.merge(last, k > n ? m.group(2).strip() : s, (a, b) -> (a + " " + b).strip());
      }
    }
    return out;
  }
}

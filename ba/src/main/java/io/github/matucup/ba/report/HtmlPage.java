package io.github.matucup.ba.report;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/**
 * Satu halaman untuk dua keperluan: antarmuka web (tanpa data) dan laporan mandiri (data ditanam).
 * Semua CSS dan skrip ditanam sehingga halaman tidak pernah memuat apa pun dari internet.
 */
public final class HtmlPage {
  private static final String TEMPLATE = resource("index.html");
  private static final String STYLE = resource("app.css");
  private static final String SCRIPT = resource("app.js");

  private HtmlPage() {}

  /** Halaman aplikasi yang menunggu file dari pengguna. */
  public static String app() {
    return render("null");
  }

  /** Laporan mandiri yang bisa disimpan dan dikirim sebagai satu file. */
  public static String report(Report report) {
    return render(Json.write(report));
  }

  private static String render(String json) {
    // "<" hanya muncul di dalam string JSON; di-escape supaya isi dokumen tidak bisa menutup tag script.
    String safe = json.replace("<", "\\u003c").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
    return TEMPLATE.replace("{{scriptHash}}", "sha256-" + sha256(SCRIPT))
        .replace("{{style}}", STYLE)
        .replace("{{script}}", SCRIPT)
        .replace("{{data}}", safe);
  }

  private static String sha256(String text) {
    try {
      byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
      return Base64.getEncoder().encodeToString(hash);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String resource(String name) {
    try (InputStream in = HtmlPage.class.getResourceAsStream("/web/" + name)) {
      if (in == null) throw new IllegalStateException("Resource hilang: " + name);
      return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}

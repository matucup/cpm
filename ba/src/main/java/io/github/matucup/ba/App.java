package io.github.matucup.ba;

import io.github.matucup.ba.agent.Claims;
import io.github.matucup.ba.agent.Document;
import io.github.matucup.ba.agent.Inspector;
import io.github.matucup.ba.agent.Listener;
import io.github.matucup.ba.check.Finding;
import io.github.matucup.ba.pdf.BaException;
import io.github.matucup.ba.read.Cancel;
import io.github.matucup.ba.read.Ollama;
import io.github.matucup.ba.report.ExcelReport;
import io.github.matucup.ba.report.HtmlPage;
import io.github.matucup.ba.report.Json;
import io.github.matucup.ba.report.Report;
import io.github.matucup.ba.report.Version;
import io.github.matucup.ba.web.Server;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.BindException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Titik masuk: antarmuka web (bawaan) atau pemeriksaan dari baris perintah. */
public final class App {
  private static final int DEFAULT_PORT = 8090;

  private static final String USAGE = """
      Membaca lampiran progres Berita Acara dan memeriksa perhitungannya. Semua berjalan di komputer ini.

      Pemakaian:
        java -jar cek-ba.jar                        Buka antarmuka web di browser
        java -jar cek-ba.jar web [opsi]             Sama, dengan opsi:
            --port 8090                               Port (bawaan 8090)
            --tanpa-browser                           Jangan buka browser
        java -jar cek-ba.jar periksa <file...>      Tulis laporan HTML, Excel, dan JSON
            --keluar <folder>                         Folder hasil (bawaan: hasil)
            --halaman 1,5-8                           Hanya halaman ini

      Opsi untuk keduanya:
            --model qwen3.5:4b                        Model Qwen di Ollama (bawaan: dipilih otomatis)
            --ollama 127.0.0.1:11434                  Alamat Ollama (bawaan: variabel OLLAMA_HOST)

      PDF digital langsung terbaca. Pindaian dan foto dibaca Qwen lewat Ollama: https://ollama.com/download
      """;

  /** Disimpan supaya setelannya tidak hilang: Java melepas pencatat yang tidak dipegang siapa pun. */
  private static final Logger PDFBOX = Logger.getLogger("org.apache.pdfbox");

  private App() {}

  public static void main(String[] args) {
    // Windows memakai pengodean konsol lama; pastikan huruf dan tanda baca tercetak benar.
    System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
    System.setErr(new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));
    // Tanpa ini Java bisa membuka jendela kosong di macOS saat merender halaman.
    System.setProperty("java.awt.headless", "true");
    // Keluhan PDFBox soal susunan dalam PDF tidak ada gunanya bagi pengguna; yang gagal dibuka dilaporkan aplikasi ini.
    PDFBOX.setLevel(Level.SEVERE);
    System.exit(run(args));
  }

  static int run(String... args) {
    Deque<String> rest = new ArrayDeque<>(List.of(args));
    String command = rest.isEmpty() ? "web" : rest.poll();
    try {
      return switch (command) {
        case "web" -> web(rest);
        case "periksa" -> inspect(rest);
        case "versi", "--version" -> {
          System.out.println("cek-ba " + Version.VALUE);
          yield 0;
        }
        case "bantuan", "--help", "-h" -> {
          System.out.print(USAGE);
          yield 0;
        }
        default -> throw new IllegalArgumentException("Perintah tidak dikenal: " + command);
      };
    } catch (IllegalArgumentException e) {
      System.err.println(e.getMessage() + "\n");
      System.err.print(USAGE);
      return 2;
    } catch (IOException e) {
      System.err.println("Gagal: " + e.getMessage());
      return 1;
    }
  }

  // ---------------------------------------------------------------- web

  private static int web(Deque<String> args) throws IOException {
    int port = DEFAULT_PORT;
    boolean fixedPort = false;
    boolean browser = true;
    String model = null;
    String ollama = System.getenv("OLLAMA_HOST");
    while (!args.isEmpty()) {
      String a = args.poll();
      switch (a) {
        case "--port" -> {
          port = number(a, args.poll());
          fixedPort = true;
        }
        case "--tanpa-browser" -> browser = false;
        case "--model" -> model = value(a, args.poll());
        case "--ollama" -> ollama = value(a, args.poll());
        default -> throw new IllegalArgumentException("Opsi tidak dikenal: " + a);
      }
    }
    Server server = open(port, fixedPort, new Ollama(ollama), model);
    server.start();
    String url = "http://localhost:" + server.port() + "/";
    System.out.println("Aplikasi berjalan di " + url);
    System.out.println("Tekan Ctrl+C atau tutup jendela ini untuk berhenti.");
    if (browser) openBrowser(url);
    try {
      Thread.currentThread().join();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    server.stop();
    return 0;
  }

  /** Bila port bawaan sedang dipakai aplikasi lain, pakai port kosong mana pun. */
  private static Server open(int port, boolean fixedPort, Ollama ollama, String model) throws IOException {
    try {
      return new Server(port, ollama, model);
    } catch (BindException e) {
      if (fixedPort) throw new IOException("port " + port + " sedang dipakai aplikasi lain", e);
      return new Server(0, ollama, model);
    }
  }

  private static void openBrowser(String url) {
    String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    List<String> command = os.contains("win") ? List.of("rundll32", "url.dll,FileProtocolHandler", url)
        : os.contains("mac") ? List.of("open", url) : List.of("xdg-open", url);
    try {
      new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
    } catch (IOException e) {
      System.out.println("Buka alamat di atas lewat browser.");
    }
  }

  // ---------------------------------------------------------------- periksa

  private static int inspect(Deque<String> args) throws IOException {
    List<Path> files = new ArrayList<>();
    Path out = Path.of("hasil");
    String model = null;
    String ollama = System.getenv("OLLAMA_HOST");
    PageRange pages = PageRange.ALL;
    while (!args.isEmpty()) {
      String a = args.poll();
      switch (a) {
        case "--keluar" -> out = Path.of(value(a, args.poll()));
        case "--halaman" -> pages = PageRange.parse(value(a, args.poll()));
        case "--model" -> model = value(a, args.poll());
        case "--ollama" -> ollama = value(a, args.poll());
        default -> {
          if (a.startsWith("--")) throw new IllegalArgumentException("Opsi tidak dikenal: " + a);
          files.add(Path.of(a));
        }
      }
    }
    if (files.isEmpty()) throw new IllegalArgumentException("Sebutkan file BA yang akan diperiksa.");
    Files.createDirectories(out);
    Ollama client = new Ollama(ollama);
    Ollama.Model chosen = choose(client, model);
    int failed = 0;
    for (Path file : files) {
      System.out.println("\n" + file.getFileName());
      try {
        if (!Files.isRegularFile(file)) throw new BaException("file tidak ditemukan.");
        Document doc = new Document(file.getFileName().toString());
        doc.model = chosen == null ? "" : chosen.name();
        new Inspector(chosen == null ? null : client.with(chosen), console(),
            new Cancel()).run(Files.readAllBytes(file), doc, pages);
        Report report = Report.of(doc);
        String name = baseName(file);
        Files.writeString(out.resolve(name + ".html"), HtmlPage.report(Report.of(doc, true)));
        Files.write(out.resolve(name + ".xlsx"), ExcelReport.render(report));
        Files.writeString(out.resolve(name + ".json"), Json.write(report));
        print(doc);
      } catch (BaException e) {
        System.err.println(file + ": " + e.getMessage());
        failed++;
      }
    }
    System.out.println("\nLaporan ada di " + out.toAbsolutePath());
    return failed == 0 ? 0 : 1;
  }

  private static Ollama.Model choose(Ollama client, String name) {
    List<Ollama.Model> models = client.models();
    if (models == null) return null;
    if (name == null) return Ollama.best(models);
    return models.stream().filter(m -> m.name().equals(name) || m.name().equals(name + ":latest")).findFirst()
        .orElseThrow(() -> new IllegalArgumentException("Model " + name + " belum terpasang. Jalankan: ollama pull "
        + name));
  }

  private static Listener console() {
    return new Listener() {
      private long last = System.nanoTime();

      @Override public void step(String message) {
        System.out.println("  " + message);
      }

      @Override public void progress(int done, int total) {
        if (System.nanoTime() - last < 20_000_000_000L) return;
        last = System.nanoTime();
        System.out.println("  … " + done + " dari " + total + " sel terbaca");
      }
    };
  }

  private static void print(Document doc) {
    doc.notes.forEach(n -> System.out.println("  Catatan: " + n));
    for (int i = 0; i < doc.audits().size(); i++) {
      var audit = doc.audits().get(i);
      System.out.println("  Tabel " + (i + 1) + ": " + audit.matched() + " dari " + audit.checked()
          + " hubungan hitung cocok");
      audit.notes().forEach(n -> System.out.println("    Catatan: " + n));
      for (Finding f : audit.findings()) {
        String expected = f.expected().isEmpty() ? ""
            : (f.kind() == Finding.Kind.LIMIT ? ", batasnya " : ", seharusnya ") + f.expected();
        System.out.println("    - " + f.place() + ": tertulis " + f.written() + expected
            + (f.reason().isEmpty() ? "" : ". " + f.reason()));
      }
    }
    Claims.compare(doc).forEach(c -> System.out.println("  " + (c.match() ? "Cocok: " : "TIDAK COCOK: ") + c.note()));
  }

  private static String baseName(Path file) {
    String name = file.getFileName().toString();
    int dot = name.lastIndexOf('.');
    return dot > 0 ? name.substring(0, dot) : name;
  }

  private static String value(String option, String v) {
    if (v == null) throw new IllegalArgumentException("Opsi " + option + " butuh nilai.");
    return v;
  }

  private static int number(String option, String v) {
    try {
      return Integer.parseInt(value(option, v));
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("Opsi " + option + " harus berupa angka.", e);
    }
  }
}

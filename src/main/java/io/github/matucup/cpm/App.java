package io.github.matucup.cpm;

import io.github.matucup.cpm.dcma.Check;
import io.github.matucup.cpm.dcma.Options;
import io.github.matucup.cpm.io.ScheduleException;
import io.github.matucup.cpm.io.ScheduleReader;
import io.github.matucup.cpm.model.Schedule;
import io.github.matucup.cpm.report.Analyzer;
import io.github.matucup.cpm.report.ExcelReport;
import io.github.matucup.cpm.report.HtmlPage;
import io.github.matucup.cpm.report.Json;
import io.github.matucup.cpm.report.MarkdownReport;
import io.github.matucup.cpm.report.Report;
import io.github.matucup.cpm.report.Version;
import io.github.matucup.cpm.web.Server;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.BindException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/** Titik masuk: antarmuka web (bawaan) atau evaluasi dari baris perintah. */
public final class App {
  private static final int DEFAULT_PORT = 8080;

  private static final String USAGE = """
      Evaluasi jadwal Microsoft Project dengan DCMA 14-Point dan critical path sebenarnya.

      Pemakaian:
        java -jar cpm.jar                         Buka antarmuka web di browser
        java -jar cpm.jar web [opsi]              Sama, dengan opsi:
            --port 8080                             Port (bawaan 8080)
            --host 127.0.0.1                        Alamat (bawaan hanya komputer ini)
            --tanpa-browser                         Jangan buka browser
        java -jar cpm.jar evaluasi <file...>      Tulis laporan HTML, Excel, Markdown, dan JSON
            --keluar <folder>                       Folder hasil (bawaan: hasil)
            --status-date 2026-06-30                Pengganti status date di file
            --target <ID>                           ID task yang dijadikan titik selesai
            --hampir-kritis 10                      Batas float jalur hampir kritis (hari kerja)
      """;

  private App() {}

  public static void main(String[] args) {
    // Windows memakai pengodean konsol lama; pastikan huruf dan tanda baca tercetak benar.
    System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
    System.setErr(new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));
    System.exit(run(args));
  }

  static int run(String... args) {
    Deque<String> rest = new ArrayDeque<>(List.of(args));
    String command = rest.isEmpty() ? "web" : rest.poll();
    try {
      return switch (command) {
        case "web" -> web(rest);
        case "evaluasi" -> evaluate(rest);
        case "versi", "--version" -> {
          System.out.println("cpm " + Version.VALUE);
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
    String host = "127.0.0.1";
    boolean browser = true;
    while (!args.isEmpty()) {
      String a = args.poll();
      switch (a) {
        case "--port" -> {
          port = number(a, args.poll()).intValue();
          fixedPort = true;
        }
        case "--host" -> host = value(a, args.poll());
        case "--tanpa-browser" -> browser = false;
        default -> throw new IllegalArgumentException("Opsi tidak dikenal: " + a);
      }
    }
    Server server = open(host, port, fixedPort);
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
  private static Server open(String host, int port, boolean fixedPort) throws IOException {
    try {
      return new Server(host, port);
    } catch (BindException e) {
      if (fixedPort) throw new IOException("port " + port + " sedang dipakai aplikasi lain", e);
      return new Server(host, 0);
    }
  }

  private static void openBrowser(String url) {
    String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    List<String> command = os.contains("win") ? List.of("rundll32", "url.dll,FileProtocolHandler", url)
        : os.contains("mac") ? List.of("open", url) : List.of("xdg-open", url);
    try {
      new ProcessBuilder(command).redirectErrorStream(true)
          .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
    } catch (IOException e) {
      System.out.println("Buka alamat di atas lewat browser.");
    }
  }

  // ---------------------------------------------------------------- evaluasi

  private static int evaluate(Deque<String> args) throws IOException {
    List<Path> files = new ArrayList<>();
    Path out = Path.of("hasil");
    LocalDate statusDate = null;
    Integer targetId = null;
    double near = Options.DEFAULT.nearCriticalDays();
    while (!args.isEmpty()) {
      String a = args.poll();
      switch (a) {
        case "--keluar" -> out = Path.of(value(a, args.poll()));
        case "--status-date" -> statusDate = date(a, args.poll());
        case "--target" -> targetId = number(a, args.poll()).intValue();
        case "--hampir-kritis" -> near = number(a, args.poll());
        default -> {
          if (a.startsWith("--")) throw new IllegalArgumentException("Opsi tidak dikenal: " + a);
          files.add(Path.of(a));
        }
      }
    }
    if (files.isEmpty()) throw new IllegalArgumentException("Sebutkan file jadwal yang akan dievaluasi.");
    Files.createDirectories(out);
    int failed = 0;
    for (Path file : files) {
      try {
        Report report = evaluate(file, statusDate, targetId, near);
        write(report, out, baseName(file));
        print(report);
      } catch (ScheduleException e) {
        System.err.println(file + ": " + e.getMessage());
        failed++;
      }
    }
    System.out.println("Laporan ada di " + out.toAbsolutePath());
    return failed == 0 ? 0 : 1;
  }

  private static Report evaluate(Path file, LocalDate statusDate, Integer targetId, double near)
      throws ScheduleException, IOException {
    if (!Files.isRegularFile(file)) throw new ScheduleException("file tidak ditemukan.");
    Schedule schedule = ScheduleReader.read(file);
    Integer targetUid = null;
    if (targetId != null) {
      targetUid = schedule.tasks.stream().filter(t -> t.id == targetId).map(t -> t.uid).findFirst()
          .orElseThrow(() -> new ScheduleException("tidak ada task dengan ID " + targetId + "."));
    }
    return Analyzer.run(schedule, new Options(statusDate, targetUid, near));
  }

  private static void write(Report report, Path out, String name) throws IOException {
    Files.writeString(out.resolve(name + ".html"), HtmlPage.report(report));
    Files.write(out.resolve(name + ".xlsx"), ExcelReport.render(report));
    Files.writeString(out.resolve(name + ".md"), MarkdownReport.render(report));
    Files.writeString(out.resolve(name + ".json"), Json.write(report));
  }

  private static void print(Report r) {
    System.out.println();
    System.out.println(r.project().file() + " (status date " + r.project().statusDate() + ")");
    for (Check c : r.checks()) {
      String mark = switch (c.status()) {
        case PASS -> "LULUS";
        case FAIL -> "GAGAL";
        case NA -> "-";
      };
      System.out.printf("  %2d  %-28s %16s  %s%n", c.number(), c.name(), c.value(), mark);
    }
    System.out.println("  " + r.path().headline());
    r.path().insights().forEach(i -> System.out.println("  - " + i));
    System.out.println();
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

  private static Double number(String option, String v) {
    try {
      return Double.valueOf(value(option, v));
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("Opsi " + option + " harus berupa angka.", e);
    }
  }

  private static LocalDate date(String option, String v) {
    try {
      return LocalDate.parse(value(option, v));
    } catch (DateTimeParseException e) {
      throw new IllegalArgumentException("Opsi " + option + " harus berformat tahun-bulan-hari, misalnya 2026-06-30.", e);
    }
  }
}

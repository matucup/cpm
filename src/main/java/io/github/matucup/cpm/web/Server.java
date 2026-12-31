package io.github.matucup.cpm.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.matucup.cpm.dcma.Options;
import io.github.matucup.cpm.io.ScheduleException;
import io.github.matucup.cpm.io.ScheduleReader;
import io.github.matucup.cpm.report.Analyzer;
import io.github.matucup.cpm.report.ExcelReport;
import io.github.matucup.cpm.report.HtmlPage;
import io.github.matucup.cpm.report.Json;
import io.github.matucup.cpm.report.Report;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/**
 * Server web kecil tanpa penyimpanan: file jadwal diproses di memori lalu dilupakan. Itulah sebabnya
 * browser mengirim ulang file setiap kali pengaturan diubah atau laporan diunduh.
 */
public final class Server {
  private static final int MAX_BYTES = 200 * 1024 * 1024;
  private static final String SAMPLE = "/contoh/gardu-induk-150kv.xml";

  private final HttpServer http;
  /** Jadwal besar butuh memori ratusan MB; batasi yang diproses bersamaan. */
  private final Semaphore slots = new Semaphore(2);

  public Server(String host, int port) throws IOException {
    http = HttpServer.create(new InetSocketAddress(host, port), 0);
    http.setExecutor(Executors.newFixedThreadPool(8, r -> {
      Thread t = new Thread(r, "cpm-web");
      t.setDaemon(true);
      return t;
    }));
    http.createContext("/", x -> handle(x, "GET", this::page));
    http.createContext("/api/evaluasi", x -> handle(x, "POST", this::evaluate));
    http.createContext("/api/excel", x -> handle(x, "POST", this::excel));
    http.createContext("/api/laporan", x -> handle(x, "POST", this::html));
    http.createContext("/contoh.xml", x -> handle(x, "GET", this::sample));
  }

  public void start() {
    http.start();
  }

  public void stop() {
    http.stop(0);
  }

  public int port() {
    return http.getAddress().getPort();
  }

  private record Response(int status, String type, byte[] body, String fileName) {
    static Response of(String type, byte[] body) {
      return new Response(200, type, body, null);
    }

    static Response error(int status, String message) {
      return new Response(status, "application/json; charset=utf-8",
          Json.write(Map.of("error", message)).getBytes(StandardCharsets.UTF_8), null);
    }
  }

  private interface Action {
    Response run(HttpExchange x) throws IOException, ScheduleException;
  }

  private void handle(HttpExchange x, String method, Action action) throws IOException {
    try (x) {
      Response r;
      if (!x.getRequestMethod().equals(method)) {
        r = Response.error(405, "Metode tidak didukung.");
      } else {
        try {
          r = action.run(x);
        } catch (ScheduleException | IllegalArgumentException e) {
          r = Response.error(422, e.getMessage());
        } catch (OutOfMemoryError e) {
          r = Response.error(507, "Memori tidak cukup untuk jadwal ini. Jalankan ulang dengan java -Xmx4g -jar cpm.jar.");
        } catch (RuntimeException e) {
          e.printStackTrace();
          r = Response.error(500, "Terjadi kesalahan di aplikasi saat mengevaluasi jadwal ini (" + e + ").");
        }
      }
      // Sisa unggahan harus dibaca dulu; bila tidak, koneksi terputus dan pesan galat tidak sampai.
      drain(x.getRequestBody());
      var headers = x.getResponseHeaders();
      headers.set("Content-Type", r.type());
      headers.set("Cache-Control", "no-store");
      headers.set("X-Content-Type-Options", "nosniff");
      headers.set("Referrer-Policy", "no-referrer");
      if (r.fileName() != null) {
        headers.set("Content-Disposition", "attachment; filename=\"" + r.fileName() + "\"");
      }
      x.sendResponseHeaders(r.status(), r.body().length == 0 ? -1 : r.body().length);
      x.getResponseBody().write(r.body());
    }
  }

  /** Dibaca, bukan di-skip: skip() milik server JDK melewati batas isi permintaan lalu menunggu selamanya. */
  private static void drain(InputStream in) throws IOException {
    byte[] buffer = new byte[64 * 1024];
    long left = MAX_BYTES;
    for (int n; left > 0 && (n = in.read(buffer)) >= 0;) left -= n;
  }

  private Response page(HttpExchange x) {
    return x.getRequestURI().getPath().equals("/")
        ? Response.of("text/html; charset=utf-8", HtmlPage.app().getBytes(StandardCharsets.UTF_8))
        : Response.error(404, "Halaman tidak ada.");
  }

  private Response sample(HttpExchange x) throws IOException {
    try (InputStream in = Server.class.getResourceAsStream(SAMPLE)) {
      return Response.of("application/xml", in.readAllBytes());
    }
  }

  private Response evaluate(HttpExchange x) throws IOException, ScheduleException {
    return Response.of("application/json; charset=utf-8", Json.write(analyze(x)).getBytes(StandardCharsets.UTF_8));
  }

  private Response excel(HttpExchange x) throws IOException, ScheduleException {
    return new Response(200, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        ExcelReport.render(analyze(x)), "evaluasi-dcma14.xlsx");
  }

  private Response html(HttpExchange x) throws IOException, ScheduleException {
    return new Response(200, "text/html; charset=utf-8",
        HtmlPage.report(analyze(x)).getBytes(StandardCharsets.UTF_8), "evaluasi-dcma14.html");
  }

  private Report analyze(HttpExchange x) throws IOException, ScheduleException {
    Map<String, String> query = query(x.getRequestURI().getRawQuery());
    Options options = options(query);
    byte[] data = x.getRequestBody().readNBytes(MAX_BYTES + 1);
    if (data.length > MAX_BYTES) {
      throw new ScheduleException("File lebih besar dari " + MAX_BYTES / 1024 / 1024 + " MB.");
    }
    slots.acquireUninterruptibly();
    try {
      return Analyzer.run(ScheduleReader.read(data, query.getOrDefault("nama", "jadwal.mpp")), options);
    } finally {
      slots.release();
    }
  }

  private static Options options(Map<String, String> q) {
    try {
      String date = q.getOrDefault("status", "");
      String target = q.getOrDefault("target", "");
      String near = q.getOrDefault("hampir", "");
      return new Options(date.isEmpty() ? null : LocalDate.parse(date),
          target.isEmpty() ? null : Integer.valueOf(target),
          near.isEmpty() ? Options.DEFAULT.nearCriticalDays() : Math.max(0, Double.parseDouble(near)));
    } catch (DateTimeParseException | NumberFormatException e) {
      throw new IllegalArgumentException("Pengaturan tidak valid: " + e.getMessage(), e);
    }
  }

  private static Map<String, String> query(String raw) {
    Map<String, String> out = new HashMap<>();
    if (raw == null) return out;
    for (String pair : raw.split("&")) {
      int i = pair.indexOf('=');
      if (i > 0) {
        out.put(URLDecoder.decode(pair.substring(0, i), StandardCharsets.UTF_8),
            URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8));
      }
    }
    return out;
  }
}

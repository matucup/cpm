package io.github.matucup.ba.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.matucup.ba.PageRange;
import io.github.matucup.ba.agent.Document;
import io.github.matucup.ba.agent.Inspector;
import io.github.matucup.ba.agent.Page;
import io.github.matucup.ba.pdf.BaException;
import io.github.matucup.ba.read.Cancel;
import io.github.matucup.ba.read.Ollama;
import io.github.matucup.ba.report.ExcelReport;
import io.github.matucup.ba.report.HtmlPage;
import io.github.matucup.ba.report.Json;
import io.github.matucup.ba.report.Report;
import io.github.matucup.ba.table.Box;
import io.github.matucup.ba.table.Role;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Server web kecil yang hanya bisa dibuka dari komputer ini. Dokumen disimpan di memori selama aplikasi terbuka dan
 * tidak pernah ditulis ke disk.
 */
public final class Server {
  private static final int MAX_BYTES = 200 * 1024 * 1024;
  /** Dokumen lama dilupakan supaya memori tidak habis. */
  private static final int MAX_DOCUMENTS = 4;

  private final HttpServer http;
  private final Ollama ollama;
  private final Map<String, Job> jobs = new LinkedHashMap<>();
  /** Qwen memakai seluruh prosesor, jadi dokumen dibaca bergantian. */
  private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> daemon(r, "ba-baca"));
  private volatile String preferred;
  private volatile Download download;

  /** Unduhan model yang sedang atau terakhir berjalan. */
  private record Download(String model, String status, double done, String error, boolean active) {}

  /** @param model model pilihan pengguna, atau null supaya dipilih otomatis */
  public Server(int port, Ollama ollama, String model) throws IOException {
    this.ollama = ollama;
    this.preferred = model;
    http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
    http.setExecutor(Executors.newFixedThreadPool(8, r -> daemon(r, "ba-web")));
    http.createContext("/", x -> handle(x, "GET", this::page));
    http.createContext("/contoh/", x -> handle(x, "GET", this::sample));
    http.createContext("/api/status", x -> handle(x, "GET", this::status));
    http.createContext("/api/model", x -> handle(x, "POST", this::pull));
    http.createContext("/api/dokumen", x -> handle(x, null, this::document));
    http.createContext("/api/gambar", x -> handle(x, "GET", this::image));
    http.createContext("/api/sel", x -> handle(x, "POST", this::cell));
    http.createContext("/api/kolom", x -> handle(x, "POST", this::column));
    http.createContext("/api/berhenti", x -> handle(x, "POST", this::halt));
    http.createContext("/api/excel", x -> handle(x, "GET", this::excel));
    http.createContext("/api/laporan", x -> handle(x, "GET", this::html));
  }

  private static Thread daemon(Runnable r, String name) {
    Thread t = new Thread(r, name);
    t.setDaemon(true);
    return t;
  }

  public void start() {
    http.start();
  }

  public void stop() {
    synchronized (jobs) {
      jobs.values().forEach(j -> j.cancel.cancel());
    }
    worker.shutdownNow();
    http.stop(0);
  }

  public int port() {
    return http.getAddress().getPort();
  }

  // ---------------------------------------------------------------- kerangka

  private record Response(int status, String type, byte[] body, String fileName) {
    static Response of(String type, byte[] body) {
      return new Response(200, type, body, null);
    }

    static Response json(Object value) {
      return of("application/json; charset=utf-8", Json.write(value).getBytes(StandardCharsets.UTF_8));
    }

    static Response error(int status, String message) {
      return new Response(status, "application/json; charset=utf-8",
          Json.write(Map.of("error", message)).getBytes(StandardCharsets.UTF_8), null);
    }
  }

  private interface Action {
    Response run(HttpExchange x) throws IOException, BaException;
  }

  private void handle(HttpExchange x, String method, Action action) throws IOException {
    try (x) {
      Response r;
      if (!trusted(x)) {
        r = Response.error(403, "Permintaan dari situs lain ditolak.");
      } else if (method != null && !x.getRequestMethod().equals(method)) {
        r = Response.error(405, "Metode tidak didukung.");
      } else {
        try {
          r = action.run(x);
        } catch (BaException | IllegalArgumentException e) {
          r = Response.error(422, e.getMessage());
        } catch (OutOfMemoryError e) {
          r = Response.error(507, "Memori tidak cukup untuk dokumen ini. Periksa sebagian halamannya saja.");
        } catch (RuntimeException e) {
          e.printStackTrace();
          r = Response.error(500, "Terjadi kesalahan di aplikasi (" + e + ").");
        }
      }
      // Sisa unggahan harus dibaca dulu; bila tidak, koneksi terputus dan pesan galat tidak sampai.
      drain(x.getRequestBody());
      var headers = x.getResponseHeaders();
      headers.set("Content-Type", r.type());
      headers.set("Cache-Control", "no-store");
      headers.set("X-Content-Type-Options", "nosniff");
      headers.set("Referrer-Policy", "no-referrer");
      headers.set("Cross-Origin-Resource-Policy", "same-origin");
      if (r.fileName() != null) headers.set("Content-Disposition", "attachment; filename=\"" + r.fileName() + "\"");
      x.sendResponseHeaders(r.status(), r.body().length == 0 ? -1 : r.body().length);
      x.getResponseBody().write(r.body());
    }
  }

  /**
   * Situs lain yang sedang terbuka di browser yang sama tidak boleh membaca dokumen lewat server ini, termasuk dengan
   * mengarahkan nama domainnya ke 127.0.0.1.
   */
  private static boolean trusted(HttpExchange x) {
    String host = x.getRequestHeaders().getFirst("Host");
    if (host == null) return false;
    String name = host.replaceFirst(":\\d+$", "").toLowerCase(Locale.ROOT);
    if (!List.of("localhost", "127.0.0.1", "[::1]").contains(name)) return false;
    String origin = x.getRequestHeaders().getFirst("Origin");
    return origin == null || origin.equalsIgnoreCase("http://" + host);
  }

  /** Dibaca, bukan di-skip: skip() milik server JDK melewati batas isi permintaan lalu menunggu selamanya. */
  private static void drain(InputStream in) throws IOException {
    byte[] buffer = new byte[64 * 1024];
    long left = MAX_BYTES;
    for (int n; left > 0 && (n = in.read(buffer)) >= 0;) left -= n;
  }

  private static Map<String, String> query(HttpExchange x) {
    Map<String, String> out = new HashMap<>();
    String raw = x.getRequestURI().getRawQuery();
    if (raw == null) return out;
    for (String pair : raw.split("&")) {
      int i = pair.indexOf('=');
      if (i <= 0) continue;
      out.put(URLDecoder.decode(pair.substring(0, i), StandardCharsets.UTF_8),
          URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8));
    }
    return out;
  }

  private static int number(Map<String, String> q, String name) {
    try {
      return Integer.parseInt(q.getOrDefault(name, ""));
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("Parameter " + name + " harus berupa angka.", e);
    }
  }

  // ---------------------------------------------------------------- halaman dan model

  private Response page(HttpExchange x) {
    return x.getRequestURI().getPath().equals("/")
        ? Response.of("text/html; charset=utf-8", HtmlPage.app().getBytes(StandardCharsets.UTF_8))
        : Response.error(404, "Halaman tidak ada.");
  }

  private Response sample(HttpExchange x) throws IOException {
    String name = x.getRequestURI().getPath().substring("/contoh/".length());
    if (!List.of("digital.pdf", "pindaian.pdf").contains(name)) return Response.error(404, "Contoh tidak ada.");
    try (InputStream in = Server.class.getResourceAsStream("/contoh/" + name)) {
      return Response.of("application/pdf", in.readAllBytes());
    }
  }

  private Response status(HttpExchange x) {
    List<Ollama.Model> models = ollama.models();
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("address", ollama.address());
    out.put("local", ollama.local());
    out.put("running", models != null);
    out.put("models", models == null ? List.of() : models.stream().filter(Ollama.Model::vision).toList());
    Ollama.Model chosen = chosen(models, preferred);
    out.put("chosen", chosen == null ? "" : chosen.name());
    out.put("suggested", Ollama.SUGGESTED);
    out.put("download", download);
    return Response.json(out);
  }

  private static Ollama.Model chosen(List<Ollama.Model> models, String name) {
    if (models == null) return null;
    return models.stream().filter(m -> m.vision() && m.name().equals(name)).findFirst()
        .orElseGet(() -> Ollama.best(models));
  }

  /** Mengunduh model lewat Ollama di latar belakang. */
  private Response pull(HttpExchange x) {
    String name = query(x).getOrDefault("nama", "");
    if (!Ollama.SUGGESTED.contains(name)) throw new IllegalArgumentException("Model itu tidak ada di daftar yang disarankan.");
    synchronized (this) {
      if (download != null && download.active()) {
        throw new IllegalArgumentException("Masih mengunduh " + download.model() + ".");
      }
      download = new Download(name, "Memulai", -1, "", true);
    }
    daemon(() -> {
      try {
        ollama.pull(name, (status, done) -> download = new Download(name, status, done, "", true), new Cancel());
        preferred = name;
        download = new Download(name, "Selesai", 1, "", false);
      } catch (BaException | RuntimeException e) {
        download = new Download(name, "Gagal", -1, e.getMessage(), false);
      }
    }, "ba-unduh").start();
    return status(x);
  }

  // ---------------------------------------------------------------- dokumen

  private Job job(HttpExchange x) {
    synchronized (jobs) {
      Job job = jobs.get(query(x).getOrDefault("id", ""));
      if (job == null) throw new IllegalArgumentException("Dokumen ini sudah tidak ada di memori. Unggah lagi filenya.");
      return job;
    }
  }

  private Response document(HttpExchange x) throws IOException, BaException {
    return switch (x.getRequestMethod()) {
      case "GET" -> Response.json(job(x).view(number(query(x), "versi")));
      case "POST" -> submit(x);
      default -> Response.error(405, "Metode tidak didukung.");
    };
  }

  private Response submit(HttpExchange x) throws IOException, BaException {
    Map<String, String> q = query(x);
    PageRange pages = PageRange.parse(q.get("halaman"));
    byte[] data = x.getRequestBody().readNBytes(MAX_BYTES + 1);
    if (data.length > MAX_BYTES) throw new BaException("File lebih besar dari " + MAX_BYTES / 1024 / 1024 + " MB.");
    String model = q.getOrDefault("model", "");
    if (!model.isEmpty()) preferred = model;
    Job job = new Job(new Document(q.getOrDefault("nama", "dokumen.pdf")));
    synchronized (jobs) {
      jobs.put(job.id, job);
      while (jobs.size() > MAX_DOCUMENTS) {
        Job oldest = jobs.values().iterator().next();
        oldest.cancel.cancel();
        jobs.remove(oldest.id);
      }
    }
    worker.execute(() -> work(job, data, pages));
    return Response.json(Map.of("id", job.id));
  }

  private void work(Job job, byte[] data, PageRange pages) {
    job.begin();
    try {
      job.cancel.check();
      Ollama.Model model = chosen(ollama.models(), preferred);
      job.document.model = model == null ? "" : model.name();
      new Inspector(model == null ? null : ollama.with(model), job, job.cancel).run(data, job.document, pages);
      job.end(Job.State.DONE, "");
    } catch (Cancel.Cancelled e) {
      job.end(Job.State.STOPPED, "");
    } catch (BaException e) {
      job.end(Job.State.FAILED, e.getMessage());
    } catch (OutOfMemoryError e) {
      job.end(Job.State.FAILED, "Memori tidak cukup untuk dokumen ini. Periksa sebagian halamannya saja.");
    } catch (RuntimeException e) {
      e.printStackTrace();
      job.end(Job.State.FAILED, "Terjadi kesalahan di aplikasi saat memeriksa dokumen ini (" + e + ").");
    }
  }

  private Response halt(HttpExchange x) {
    Job job = job(x);
    job.cancel.cancel();
    return Response.json(job.view(-1));
  }

  /** Potongan gambar halaman, atau seluruhnya bila kotaknya tidak disebut. */
  private Response image(HttpExchange x) {
    Map<String, String> q = query(x);
    int number = number(q, "halaman");
    Job job = job(x);
    Page page;
    synchronized (job.document) {
      page = job.document.pages.stream().filter(p -> p.number == number).findFirst()
          .orElseThrow(() -> new IllegalArgumentException("Halaman tidak ada."));
    }
    if (!q.containsKey("x0")) return Response.of("image/jpeg", page.jpeg);
    Box box = new Box(number(q, "x0"), number(q, "y0"), number(q, "x1"), number(q, "y1"));
    return Response.of("image/jpeg", page.image().crop(box).jpeg(0.85));
  }

  private Job settled(HttpExchange x) {
    Job job = job(x);
    if (job.active()) throw new IllegalArgumentException("Tunggu sampai pembacaan selesai, atau hentikan dulu.");
    return job;
  }

  private Response cell(HttpExchange x) throws IOException {
    Map<String, String> q = query(x);
    Job job = settled(x);
    String text = new String(x.getRequestBody().readNBytes(4000), StandardCharsets.UTF_8);
    job.document.correct(number(q, "tabel"), number(q, "baris"), number(q, "kolom"), text);
    job.changed();
    return Response.json(job.view(-1));
  }

  private Response column(HttpExchange x) {
    Map<String, String> q = query(x);
    Job job = settled(x);
    Role role = null;
    if (!q.getOrDefault("ukuran", "").isEmpty()) {
      try {
        role = new Role(Role.Measure.valueOf(q.get("ukuran")), Role.Period.valueOf(q.getOrDefault("periode", "NONE")),
            Role.Basis.valueOf(q.getOrDefault("dasar", "NONE")), q.getOrDefault("versi", ""),
            q.getOrDefault("bagian", ""));
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException("Arti kolom tidak dikenal.", e);
      }
    }
    job.document.assign(number(q, "tabel"), number(q, "kolom"), role);
    job.changed();
    return Response.json(job.view(-1));
  }

  // ---------------------------------------------------------------- unduhan

  private Response excel(HttpExchange x) throws IOException {
    return new Response(200, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        ExcelReport.render(Report.of(job(x).document)), "pemeriksaan-ba.xlsx");
  }

  private Response html(HttpExchange x) {
    return new Response(200, "text/html; charset=utf-8",
        HtmlPage.report(Report.of(job(x).document, true)).getBytes(StandardCharsets.UTF_8),
        "pemeriksaan-ba.html");
  }
}

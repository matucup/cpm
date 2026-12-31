package io.github.matucup.ba.read;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.matucup.ba.pdf.BaException;
import io.github.matucup.ba.vision.Gray;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;

/** Penghubung ke Ollama, program yang menjalankan Qwen di komputer sendiri. */
public final class Ollama {
  /** Model yang disarankan, dari yang paling ringan. */
  public static final List<String> SUGGESTED = List.of("qwen3.5:2b", "qwen3.5:4b", "qwen3.5:9b");

  /**
   * Model yang sudah terpasang.
   *
   * @param vision bisa membaca gambar
   * @param thinking punya mode berpikir, yang harus dimatikan untuk menyalin teks
   */
  public record Model(String name, long bytes, boolean vision, boolean thinking) {
    public boolean qwen() {
      return name.toLowerCase(Locale.ROOT).contains("qwen");
    }
  }

  private static final ObjectMapper JSON = new ObjectMapper();

  private final URI base;
  private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
      .proxy(HttpClient.Builder.NO_PROXY)
      .connectTimeout(Duration.ofSeconds(5)).build();

  public Ollama(String address) {
    base = address(address);
  }

  /** Menerima "11434", "127.0.0.1:11434", "http://...", termasuk 0.0.0.0 yang hanya berlaku untuk sisi server. */
  static URI address(String text) {
    String s = text == null || text.isBlank() ? "127.0.0.1:11434" : text.strip();
    if (s.matches("\\d+")) s = "127.0.0.1:" + s;
    if (!s.contains("://")) s = "http://" + s;
    URI u = URI.create(s.replaceAll("/+$", ""));
    if (u.getHost() == null) throw new IllegalArgumentException("Alamat Ollama tidak valid: " + text);
    String host = u.getHost().equals("0.0.0.0") ? "127.0.0.1" : u.getHost();
    int port = u.getPort() > 0 ? u.getPort() : u.getScheme().equals("https") ? 443 : 11434;
    return URI.create(u.getScheme() + "://" + host + ":" + port);
  }

  public String address() {
    return base.toString();
  }

  /** Benar bila Ollama berjalan di komputer ini, sehingga isi dokumen tidak keluar. */
  public boolean local() {
    String h = base.getHost();
    return h.equals("localhost") || h.startsWith("127.") || h.equals("[::1]");
  }

  // ---------------------------------------------------------------- daftar model

  /** Model yang terpasang, atau null bila Ollama tidak berjalan. */
  public List<Model> models() {
    try {
      HttpResponse<byte[]> r = http.send(request("/api/tags").timeout(Duration.ofSeconds(10)).GET().build(),
          BodyHandlers.ofByteArray());
      if (r.statusCode() != 200) return null;
      List<Model> out = new ArrayList<>();
      for (JsonNode m : JSON.readTree(r.body()).path("models")) {
        String name = m.path("name").asText();
        JsonNode abilities = m.path("capabilities");
        if (!abilities.isArray()) abilities = abilities(name);
        out.add(new Model(name, m.path("size").asLong(), has(abilities, "vision"), has(abilities, "thinking")));
      }
      return out;
    } catch (IOException e) {
      return null;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    }
  }

  /** Ollama versi lama tidak mencantumkan kemampuan model di daftarnya. */
  private JsonNode abilities(String name) throws IOException, InterruptedException {
    ObjectNode body = JSON.createObjectNode().put("model", name);
    HttpResponse<byte[]> r = http.send(post("/api/show", body).timeout(Duration.ofSeconds(10)).build(),
        BodyHandlers.ofByteArray());
    return r.statusCode() == 200 ? JSON.readTree(r.body()).path("capabilities") : JSON.createArrayNode();
  }

  private static boolean has(JsonNode list, String value) {
    for (JsonNode x : list) if (x.asText().equals(value)) return true;
    return false;
  }

  /**
   * Model terbaik di antara yang terpasang, atau null. Qwen didahulukan, lalu yang lebih besar tetapi masih wajar untuk
   * laptop.
   */
  public static Model best(List<Model> models) {
    if (models == null) return null;
    return models.stream().filter(m -> m.vision() && m.qwen()).min(Comparator
        .comparingInt((Model m) -> SUGGESTED.contains(m.name()) ? SUGGESTED.indexOf(m.name()) : SUGGESTED.size())
        .thenComparingLong(Model::bytes)).orElse(null);
  }

  /** Mengunduh model. {@code progress} menerima keterangan dan bagian yang sudah selesai (0 sampai 1, atau -1). */
  public void pull(String name, BiConsumer<String, Double> progress, Cancel cancel) throws BaException {
    stream("/api/pull", JSON.createObjectNode().put("model", name), cancel, line -> {
      long total = line.path("total").asLong();
      progress.accept(line.path("status").asText(), total > 0 ? line.path("completed").asLong() / (double) total : -1);
    });
  }

  // ---------------------------------------------------------------- bertanya

  /** Model tertentu yang siap ditanya. */
  public Vision with(Model model) {
    return (prompt, image, maxTokens, cancel) -> {
      ObjectNode body = JSON.createObjectNode().put("model", model.name()).put("keep_alive", "10m");
      if (model.thinking()) body.put("think", false);
      ObjectNode message = body.putArray("messages").addObject().put("role", "user").put("content", prompt);
      if (image != null) {
        ArrayNode images = message.putArray("images");
        images.add(Base64.getEncoder().encodeToString(image.png()));
      }
      // Bawaan Qwen3.5 menghukum token yang berulang; untuk menyalin "0,000000" itu justru membuat angkanya salah.
      body.putObject("options").put("temperature", 0).put("seed", 1).put("presence_penalty", 0)
          .put("frequency_penalty", 0)
          .put("repeat_penalty", 1).put("num_ctx", 8192).put("num_predict", maxTokens);
      StringBuilder answer = new StringBuilder();
      try {
        stream("/api/chat", body, cancel, line -> {
          answer.append(line.path("message").path("content").asText(""));
          if (looping(answer)) throw new Stuck("jawaban berulang tanpa henti");
        });
      } catch (Stuck e) {
        // Jawaban sejauh ini tetap dikembalikan; pembaca akan melihat bahwa isinya tidak lengkap dan mengulang per
        // bagian.
      }
      return answer.toString();
    };
  }

  /**
   * Apakah ekor jawaban mengulang potongan yang sama jauh lebih sering daripada isi baris tabel mana pun. Tanpa ini,
   * model yang terjebak baru berhenti di batas panjang jawaban, dan di komputer tanpa GPU itu bisa satu menit sendiri.
   */
  static boolean looping(CharSequence s) {
    int n = s.length();
    for (int period = 1; period <= 60; period++) {
      int need = Math.max(240, 12 * period);
      if (n < need + period) return false;
      int i = n - need;
      while (i < n && s.charAt(i) == s.charAt(i - period)) i++;
      if (i == n) return true;
    }
    return false;
  }

  /** Model terjebak mengulang token yang sama dan dihentikan, oleh Ollama atau oleh aplikasi ini. */
  private static final class Stuck extends BaException {
    private static final long serialVersionUID = 1L;

    Stuck(String message) {
      super(message);
    }
  }

  private interface Line {
    void accept(JsonNode line) throws BaException;
  }

  private void stream(String path, ObjectNode body, Cancel cancel, Line each) throws BaException {
    cancel.check();
    body.put("stream", true);
    InputStream[] open = new InputStream[1];
    // Memutus sambungan membuat Ollama berhenti menghitung, bukan terus bekerja di belakang layar.
    Runnable abort = () -> {
      synchronized (open) {
        try {
          if (open[0] != null) open[0].close();
        } catch (IOException e) {
          // Sambungannya memang sedang diputus.
        }
      }
    };
    cancel.on(abort);
    try {
      HttpResponse<InputStream> r = http.send(post(path, body).build(), BodyHandlers.ofInputStream());
      synchronized (open) {
        open[0] = r.body();
      }
      cancel.check();
      try (BufferedReader in = new BufferedReader(new InputStreamReader(r.body(), StandardCharsets.UTF_8))) {
        for (String s; (s = in.readLine()) != null;) {
          if (s.isBlank()) continue;
          JsonNode line = JSON.readTree(s);
          if (line.hasNonNull("error")) throw problem(line.get("error").asText(), body.path("model").asText());
          each.accept(line);
        }
      }
      cancel.check();
    } catch (IOException e) {
      cancel.check();
      throw new BaException("Sambungan ke Ollama terputus (" + base
          + "). Pastikan Ollama masih berjalan, lalu coba lagi.", e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new BaException("Dihentikan.", e);
    } finally {
      cancel.off(abort);
    }
  }

  private static BaException problem(String error, String model) {
    String e = error.toLowerCase(Locale.ROOT);
    if (e.contains("repeat limit")) return new Stuck(error);
    if (e.contains("not found")) {
      return new BaException("Model " + model
          + " belum terpasang di Ollama. Unduh dulu lewat aplikasi ini atau dengan: ollama pull " + model);
    }
    if (e.contains("memory")) {
      return new BaException("Memori komputer tidak cukup untuk " + model
          + ". Tutup aplikasi lain atau pilih model yang lebih kecil.");
    }
    return new BaException("Ollama menolak permintaan: " + error);
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(base.resolve(path)).header("User-Agent", "cek-ba");
  }

  private HttpRequest.Builder post(String path, ObjectNode body) {
    return request(path).header("Content-Type", "application/json").POST(BodyPublishers.ofString(body.toString()));
  }
}

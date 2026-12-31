package io.github.matucup.ba.read;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.matucup.ba.SampleBa;
import io.github.matucup.ba.vision.Gray;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import javax.imageio.ImageIO;

/** Server Ollama tiruan yang menjawab lewat HTTP seperti aslinya, dengan isi jawaban dari {@link Vision} lain. */
public final class FakeOllama implements AutoCloseable {
  private static final ObjectMapper JSON = new ObjectMapper();

  private final HttpServer http;
  public volatile Vision brain;
  /** Daftar model yang dilaporkan terpasang. */
  public volatile List<Map<String, Object>> models = new ArrayList<>(List.of(
      Map.of("name", "llama3:8b", "size", 4_000_000_000L, "capabilities", List.of("completion")),
      Map.of("name", "qwen3.5:4b", "size", 3_300_000_000L, "capabilities", List.of("completion", "vision", "thinking")),
      Map.of("name", "qwen3.5:2b", "size", 2_700_000_000L, "capabilities",
      List.of("completion", "vision", "thinking"))));
  /** Permintaan chat terakhir yang diterima. */
  public volatile JsonNode last;
  /** Galat yang dikirim di tengah jawaban, atau null. */
  public volatile String error;

  public FakeOllama(Vision brain) throws IOException {
    this(brain, 0);
  }

  private FakeOllama(Vision brain, int port) throws IOException {
    this.brain = brain;
    http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
    http.setExecutor(Executors.newCachedThreadPool(r -> {
      Thread t = new Thread(r, "ollama-tiruan");
      t.setDaemon(true);
      return t;
    }));
    http.createContext("/api/tags", x -> reply(x, JSON.writeValueAsBytes(Map.of("models", models))));
    http.createContext("/api/chat", this::chat);
    http.createContext("/api/pull", this::pull);
    http.start();
  }

  /** Menjalankan Ollama tiruan untuk uji browser; hanya bisa membaca berkas contoh pindaian. */
  public static void main(String[] args) throws Exception {
    FakeQwen qwen = new FakeQwen(SampleBa.scanned(), GridReaderTest.truth(SampleBa.simple()));
    qwen.letter = "Hasil pemeriksaan menyatakan bahwa pekerjaan tersebut telah mencapai 78,9385 % sampai dengan bulan Juni 2026.";
    // Satu sel salah baca pada kesempatan pertama, supaya langkah baca ulang ikut teruji.
    qwen.misread(4, 4, 1, "1,4906");
    new FakeOllama(qwen, Integer.parseInt(args[0]));
    System.out.println("Ollama tiruan siap di port " + args[0]);
    Thread.currentThread().join();
  }

  public Ollama client() {
    return new Ollama("127.0.0.1:" + http.getAddress().getPort());
  }

  @Override public void close() {
    http.stop(0);
  }

  private static void reply(HttpExchange x, byte[] body) throws IOException {
    try (x) {
      x.getRequestBody().readAllBytes();
      x.sendResponseHeaders(200, body.length);
      x.getResponseBody().write(body);
    }
  }

  private static void line(OutputStream out, Object value) throws IOException {
    out.write((JSON.writeValueAsString(value) + "\n").getBytes(StandardCharsets.UTF_8));
    out.flush();
  }

  private void chat(HttpExchange x) throws IOException {
    try (x) {
      JsonNode body = JSON.readTree(x.getRequestBody().readAllBytes());
      last = body;
      JsonNode message = body.path("messages").path(0);
      JsonNode image = message.path("images").path(0);
      Gray picture = image.isMissingNode() ? null
          : Gray.of(ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(image.asText()))));
      String answer;
      try {
        answer = brain.ask(message.path("content").asText(), picture, body.path("options").path("num_predict").asInt(),
            new Cancel());
      } catch (Exception e) {
        throw new IOException(e);
      }
      x.sendResponseHeaders(200, 0);
      OutputStream out = x.getResponseBody();
      // Jawaban asli datang sepotong-sepotong, tidak selalu berakhir di batas baris.
      for (int i = 0; i < answer.length(); i += 7) {
        line(out, Map.of("message", Map.of("role", "assistant", "content",
            answer.substring(i, Math.min(answer.length(), i + 7))), "done", false));
      }
      if (error != null) line(out, Map.of("error", error));
      else line(out, Map.of("message", Map.of("role", "assistant", "content", ""), "done", true));
    }
  }

  private void pull(HttpExchange x) throws IOException {
    try (x) {
      String name = JSON.readTree(x.getRequestBody().readAllBytes()).path("model").asText();
      x.sendResponseHeaders(200, 0);
      line(x.getResponseBody(), Map.of("status", "pulling manifest"));
      line(x.getResponseBody(), Map.of("status", "pulling abc", "total", 100, "completed", 40));
      List<Map<String, Object>> more = new ArrayList<>(models);
      more.add(Map.of("name", name, "size", 100, "capabilities", List.of("vision")));
      models = more;
      line(x.getResponseBody(), Map.of("status", "success"));
    }
  }
}

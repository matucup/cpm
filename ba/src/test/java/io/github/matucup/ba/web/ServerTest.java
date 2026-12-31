package io.github.matucup.ba.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.matucup.ba.SampleBa;
import io.github.matucup.ba.read.FakeOllama;
import io.github.matucup.ba.read.FakeQwen;
import io.github.matucup.ba.read.GridReaderTest;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(90)
class ServerTest {
  private static final HttpClient CLIENT = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();

  private byte[] scan;
  private FakeQwen qwen;
  private FakeOllama ollama;
  private Server server;

  @BeforeEach void start() throws Exception {
    scan = SampleBa.scanned();
    qwen = new FakeQwen(scan, GridReaderTest.truth(SampleBa.simple()));
    ollama = new FakeOllama(qwen);
    server = new Server(0, ollama.client(), null);
    server.start();
  }

  @AfterEach void stop() {
    server.stop();
    ollama.close();
  }

  private HttpRequest.Builder to(String path) {
    return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
  }

  private static HttpResponse<byte[]> send(HttpRequest.Builder b) throws Exception {
    return CLIENT.send(b.build(), BodyHandlers.ofByteArray());
  }

  private HttpResponse<byte[]> get(String path) throws Exception {
    return send(to(path));
  }

  private HttpResponse<byte[]> post(String path, byte[] body) throws Exception {
    return send(to(path).POST(BodyPublishers.ofByteArray(body)));
  }

  private static JsonNode json(HttpResponse<byte[]> r) throws IOException {
    return new ObjectMapper().readTree(r.body());
  }

  private String submit(byte[] pdf) throws Exception {
    HttpResponse<byte[]> r = post("/api/dokumen?nama=BA%20uji.pdf", pdf);
    assertEquals(200, r.statusCode(), new String(r.body(), StandardCharsets.UTF_8));
    return json(r).get("id").asText();
  }

  private JsonNode finished(String id) throws Exception {
    for (;;) {
      JsonNode v = json(get("/api/dokumen?versi=0&id=" + id));
      if (!List.of("QUEUED", "RUNNING").contains(v.get("state").asText())) return v;
      Thread.sleep(50);
    }
  }

  // ---------------------------------------------------------------- alur utama

  @Test void aScanIsReadThroughOllamaAndChecked() throws Exception {
    JsonNode v = finished(submit(scan));
    assertEquals("DONE", v.get("state").asText(), v.get("error").asText());
    JsonNode table = v.get("report").get("tables").get(0);
    assertEquals("78,9385", table.get("findings").get(0).get("written").asText());
    assertEquals("qwen3.5:2b", v.get("report").get("model").asText(), "model paling ringan yang disarankan");
    assertEquals(42, v.get("total").asInt());

    JsonNode options = ollama.last.get("options");
    assertEquals(0, options.get("temperature").asInt());
    assertEquals(0, options.get("presence_penalty").asInt(), "bawaan Qwen menghukum angka yang berulang");
    assertFalse(ollama.last.get("think").asBoolean(true));
  }

  @Test void unchangedResultsAreNotSentAgain() throws Exception {
    String id = submit(SampleBa.digital(SampleBa.body(true)));
    int version = finished(id).get("version").asInt();
    assertTrue(json(get("/api/dokumen?versi=" + version + "&id=" + id)).get("report").isNull());
  }

  @Test void cellsAndColumnsCanBeCorrected() throws Exception {
    String id = submit(scan);
    finished(id);
    JsonNode v = json(post("/api/sel?tabel=1&baris=5&kolom=5&id=" + id, "77,9385".getBytes(StandardCharsets.UTF_8)));
    assertEquals(0, v.get("report").get("tables").get(0).get("findings").size());
    v = json(post("/api/kolom?tabel=1&kolom=5&ukuran=OTHER&id=" + id, new byte[0]));
    assertTrue(v.get("report").get("tables").get(0).get("columns").get(5).get("pinned").asBoolean());
    v = json(post("/api/kolom?tabel=1&kolom=5&id=" + id, new byte[0]));
    assertFalse(v.get("report").get("tables").get(0).get("columns").get(5).get("pinned").asBoolean());
    assertEquals(422, post("/api/kolom?tabel=1&kolom=5&ukuran=NGAWUR&id=" + id, new byte[0]).statusCode());
    assertEquals(422, post("/api/sel?tabel=1&baris=99&kolom=5&id=" + id, new byte[0]).statusCode());
  }

  @Test void picturesAndDownloads() throws Exception {
    String id = submit(scan);
    finished(id);
    HttpResponse<byte[]> whole = get("/api/gambar?halaman=1&id=" + id);
    HttpResponse<byte[]> part = get("/api/gambar?halaman=1&x0=100&y0=100&x1=300&y1=160&id=" + id);
    assertEquals("image/jpeg", whole.headers().firstValue("Content-Type").orElse(""));
    assertTrue(part.body().length < whole.body().length / 4);
    assertEquals('P', get("/api/excel?id=" + id).body()[0]);
    String html = new String(get("/api/laporan?id=" + id).body(), StandardCharsets.UTF_8);
    assertTrue(html.contains("data:image/jpeg;base64,"), "potongan bukti ikut disimpan");
    assertEquals(422, get("/api/gambar?halaman=9&id=" + id).statusCode());
  }

  @Test void readingCanBeStopped() throws Exception {
    CountDownLatch asked = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    qwen.before = () -> {
      asked.countDown();
      try {
        release.await();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    };
    String id = submit(scan);
    asked.await();
    assertEquals(422, post("/api/sel?tabel=1&baris=0&kolom=0&id=" + id, new byte[0]).statusCode(),
        "belum boleh diubah selagi dibaca");
    post("/api/berhenti?id=" + id, new byte[0]);
    release.countDown();
    assertEquals("STOPPED", finished(id).get("state").asText());
  }

  // ---------------------------------------------------------------- Ollama

  @Test void digitalFilesWorkWithoutOllama() throws Exception {
    ollama.close();
    JsonNode status = json(get("/api/status"));
    assertFalse(status.get("running").asBoolean());
    JsonNode v = finished(submit(SampleBa.digital(SampleBa.body(true))));
    assertEquals(4, v.get("report").get("tables").get(0).get("findings").size());
    v = finished(submit(scan));
    assertTrue(v.get("report").get("notes").get(0).asText().contains("Qwen belum siap"));
  }

  @Test void onlyModelsThatCanSeeAreOffered() throws Exception {
    JsonNode s = json(get("/api/status"));
    assertEquals(2, s.get("models").size());
    assertEquals("qwen3.5:2b", s.get("chosen").asText());
    assertTrue(s.get("local").asBoolean());
  }

  @Test void missingModelsCanBeDownloaded() throws Exception {
    ollama.models = List.of();
    assertEquals("", json(get("/api/status")).get("chosen").asText());
    assertEquals(422, post("/api/model?nama=model-aneh", new byte[0]).statusCode());
    assertEquals(200, post("/api/model?nama=qwen3.5:2b", new byte[0]).statusCode());
    while (json(get("/api/status")).get("download").get("active").asBoolean()) Thread.sleep(20);
    assertEquals("qwen3.5:2b", json(get("/api/status")).get("chosen").asText());
  }

  @Test void ollamaProblemsAreExplained() throws Exception {
    ollama.error = "model requires more system memory (9.1 GiB) than is available (4.0 GiB)";
    JsonNode v = finished(submit(scan));
    assertEquals("FAILED", v.get("state").asText());
    assertTrue(v.get("error").asText().contains("Memori komputer tidak cukup"), v.get("error").asText());
  }

  @Test void aModelStuckInALoopDoesNotFailTheDocument() throws Exception {
    // Ollama menghentikan model yang mengulang token; jawaban sejauh itu tetap dipakai.
    ollama.error = "prediction aborted, token repeat limit reached";
    assertEquals("DONE", finished(submit(scan)).get("state").asText());
  }

  // ---------------------------------------------------------------- keamanan

  @Test void otherSitesCannotReachTheDocuments() throws Exception {
    String id = submit(SampleBa.digital(SampleBa.body(true)));
    finished(id);
    assertEquals(403, send(to("/api/dokumen?versi=0&id=" + id).header("Origin",
        "https://situs-lain.example")).statusCode());
    assertEquals(403, send(to("/api/berhenti?id=" + id).header("Origin",
        "null").POST(BodyPublishers.noBody())).statusCode());
    assertEquals(200, send(to("/api/dokumen?versi=0&id=" + id).header("Origin",
        "http://127.0.0.1:" + server.port())).statusCode());
    // Host palsu (DNS rebinding) diuji lewat soket langsung karena HttpClient tidak mengizinkannya.
    try (java.net.Socket s = new java.net.Socket("127.0.0.1", server.port())) {
      s.getOutputStream().write(("GET /api/status HTTP/1.1\r\nHost: situs-lain.example\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
      assertTrue(new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8).startsWith("HTTP/1.1 403"));
    }
    assertEquals(422, get("/api/dokumen?versi=0&id=tebakan").statusCode());
  }

  @Test void wrongRequestsGetClearAnswers() throws Exception {
    assertEquals(404, get("/tidak-ada").statusCode());
    assertEquals(404, get("/contoh/lain.pdf").statusCode());
    assertEquals(200, get("/contoh/digital.pdf").statusCode());
    assertEquals(405, get("/api/sel").statusCode());
    HttpResponse<byte[]> range = post("/api/dokumen?halaman=lima", scan);
    assertEquals(422, range.statusCode());
    assertTrue(json(range).get("error").asText().contains("1, 5-8"));
    JsonNode v = finished(submit("bukan pdf".getBytes(StandardCharsets.UTF_8)));
    assertEquals("FAILED", v.get("state").asText());
    assertTrue(v.get("error").asText().contains("Format tidak dikenali"));
  }
}

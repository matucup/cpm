package io.github.matucup.cpm.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.matucup.cpm.SampleSchedule;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(60)
class ServerTest {
  private static Server server;
  private static final HttpClient CLIENT = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();

  @BeforeAll static void start() throws Exception {
    server = new Server("127.0.0.1", 0);
    server.start();
  }

  @AfterAll static void stop() {
    server.stop();
  }

  private static HttpResponse<byte[]> send(String path, byte[] body) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
    return CLIENT.send((body == null ? b.GET() : b.POST(BodyPublishers.ofByteArray(body))).build(),
        BodyHandlers.ofByteArray());
  }

  private static JsonNode json(HttpResponse<byte[]> r) throws Exception {
    return new ObjectMapper().readTree(r.body());
  }

  @Test void servesThePage() throws Exception {
    HttpResponse<byte[]> r = send("/", null);
    assertEquals(200, r.statusCode());
    assertTrue(new String(r.body(), StandardCharsets.UTF_8).contains("Pilih file jadwal"));
    assertEquals(404, send("/tidak-ada", null).statusCode());
    assertEquals(405, send("/api/evaluasi", null).statusCode());
  }

  @Test void evaluatesAnUploadedFile() throws Exception {
    HttpResponse<byte[]> r = send("/api/evaluasi?nama=Jadwal%20A%26B.xml&status=2026-06-30", SampleSchedule.xml());
    assertEquals(200, r.statusCode());
    assertEquals("Jadwal A&B.xml", json(r).get("project").get("file").asText());
    assertEquals("2026-06-30", json(r).get("project").get("statusDate").asText());
  }

  @Test void offersASampleThatWorks() throws Exception {
    byte[] sample = send("/contoh.xml", null).body();
    assertEquals(200, send("/api/evaluasi", sample).statusCode());
  }

  @Test void exportsExcelAndHtml() throws Exception {
    HttpResponse<byte[]> excel = send("/api/excel", SampleSchedule.xml());
    assertEquals('P', excel.body()[0]);
    assertEquals('K', excel.body()[1]);
    assertTrue(excel.headers().firstValue("Content-Disposition").orElse("").contains(".xlsx"));
    assertTrue(new String(send("/api/laporan", SampleSchedule.xml()).body(), StandardCharsets.UTF_8)
        .contains("Serah terima pertama"));
  }

  @Test void explainsWhatIsWrong() throws Exception {
    HttpResponse<byte[]> bad = send("/api/evaluasi", "bukan jadwal sama sekali".getBytes(StandardCharsets.UTF_8));
    assertEquals(422, bad.statusCode());
    assertTrue(json(bad).get("error").asText().contains("Format tidak dikenali"));
    assertEquals(422, send("/api/evaluasi?status=kemarin", SampleSchedule.xml()).statusCode());
    assertEquals(422, send("/api/evaluasi?target=99999", SampleSchedule.xml()).statusCode());
  }
}

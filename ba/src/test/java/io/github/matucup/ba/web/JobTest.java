package io.github.matucup.ba.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.github.matucup.ba.agent.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class JobTest {
  /**
   * Browser berhenti bertanya begitu statusnya selesai, jadi status itu tidak boleh menempel pada hasil yang lebih lama.
   * Kunci dokumen ditahan supaya pemeriksaan selesai tepat saat laporan sementara sedang disusun.
   */
  @Test @Timeout(20) void anOldResultIsNeverLabelledFinished() throws Exception {
    Document document = new Document("BA.pdf");
    Job job = new Job(document);
    job.begin();
    Job.View[] seen = new Job.View[1];
    Thread browser = new Thread(() -> seen[0] = job.view(0));
    synchronized (document) {
      browser.start();
      while (browser.getState() != Thread.State.BLOCKED) Thread.sleep(1);
      job.end(Job.State.DONE, "");
    }
    browser.join();
    assertEquals(Job.State.RUNNING, seen[0].state());
    Job.View last = job.view(seen[0].version());
    assertEquals(Job.State.DONE, last.state());
    assertNotNull(last.report(), "hasil akhirnya tetap terkirim");
  }
}

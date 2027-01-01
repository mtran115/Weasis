/*
 * Copyright (c) 2026 Weasis Team and other contributors.
 *
 * This program and the accompanying materials are made available under the terms of the Eclipse
 * Public License 2.0 which is available at https://www.eclipse.org/legal/epl-2.0, or the Apache
 * License, Version 2.0 which is available at https://www.apache.org/licenses/LICENSE-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0 OR Apache-2.0
 */
package org.weasis.dicom.reportcomposer;

import static org.junit.jupiter.api.Assertions.*;
import static org.weasis.dicom.reportcomposer.AiPacketPlanTest.*;
import static org.weasis.dicom.reportcomposer.AstraQueue.State.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AstraQueueTest {
  @TempDir Path root;
  private final Clock clock = Clock.systemUTC();
  private final ArrayDeque<Runnable> workers = new ArrayDeque<>();
  private final AtomicInteger requests = new AtomicInteger();
  private final AtomicInteger color = new AtomicInteger();
  private final AiPacketSources.Collected loaded = source(3);

  private AiPacketSources.Collected source(int count) {
    var slices =
        IntStream.range(0, count)
            .mapToObj(
                i ->
                    new AiPacketPlan.SourceSlice(
                        AstraEvidenceTest.ref(i, i + 1),
                        () -> {
                          var image = new BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB);
                          image.setRGB(0, 0, color.get());
                          return image;
                        }))
            .toList();
    return new AiPacketSources.Collected(STUDY, List.of(series("2", "T2", slices)));
  }

  private AstraStudy.Approval approval(String key) throws IOException {
    return AstraStudy.prepare(loaded, root, clock, key).approval(key);
  }

  private AstraQueue queue(AstraQueue.Sender sender) {
    return new AstraQueue(root, clock, workers::add, () -> Optional.of("secret-key"), sender);
  }

  private AstraQueue timeout() {
    return queue(
        (study, key) -> {
          requests.incrementAndGet();
          throw new java.net.http.HttpTimeoutException("timeout");
        });
  }

  @Test
  void approvedSnapshotRoundTripsViaLocalServerOnceAndCanBeReviewedOffline() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    var request = new AtomicReference<String>();
    var json = new ObjectMapper();
    server.createContext(
        "/mock",
        exchange -> {
          try (exchange) {
            requests.incrementAndGet();
            request.set(
                new String(
                    exchange.getRequestBody().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8));
            var draft = json.createObjectNode().put("impression", "Synthetic");
            draft.putArray("limitations");
            draft.putArray("key_images");
            draft.putArray("findings").add(AstraReviewTest.finding("L4-L5", "Possible change."));
            var response =
                json.createObjectNode().put("status", "completed").put("id", "test-response");
            response.putObject("usage").put("input_tokens", 10000).put("output_tokens", 1000);
            response
                .putArray("output")
                .addObject()
                .putArray("content")
                .addObject()
                .put("type", "output_text")
                .put("text", draft.toString());
            byte[] data = json.writeValueAsBytes(response);
            exchange.sendResponseHeaders(200, data.length);
            exchange.getResponseBody().write(data);
          }
        });
    server.start();
    var url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mock");
    var a = approval("private-uid");
    try (var q = queue((study, key) -> AstraRead.send(study, key, url, clock))) {
      q.configure(true, 1000);
      q.enqueue(a, null, () -> loaded, "a".repeat(64));
      assertEquals(0, requests.get());
      q.configure(false, 1000);
      workers.remove().run();
      assertEquals(READY, q.prior(a).state());
      var original = q.prior(a);
      q.markReviewed(original, true);
      assertThrows(IOException.class, () -> q.markReviewed(original, true));
      assertEquals(original.updatedAt(), q.prior(a).updatedAt());
      assertEquals(12, q.view().used());
      assertFalse(request.get().contains("private-uid"));
      assertFalse(request.get().contains("private-sop"));
      assertTrue(request.get().contains("data:image/png;base64,"));
      assertThrows(IOException.class, () -> q.enqueue(approval("private-uid"), null, () -> loaded));
    } finally {
      server.stop(0);
    }
    assertEquals(1, requests.get());
    var report = AiReports.forStudy(root, "private-uid").getFirst();
    var review =
        AstraReview.load(
            "private-uid", report, new ReportInstructionHistory(root.resolve("local")));
    try (var q = timeout()) {
      assertTrue(q.prior(a).reviewed());
      assertEquals("a".repeat(64), q.prior(a).job().sourceVersion());
      assertTrue(q.matchesInventory(review, AstraStudy.inventory(loaded), "a".repeat(64)));
      assertFalse(q.matchesInventory(review, AstraStudy.inventory(loaded), "b".repeat(64)));
      q.markReviewed(q.prior(a), false);
      assertFalse(q.prior(a).reviewed());
      assertEquals(12, q.view().used());
      assertTrue(q.matchesInventory(review, AstraStudy.inventory(loaded)));
      assertFalse(q.matchesInventory(review, AstraStudy.inventory(source(4))));
      review.items().getFirst().decide(AstraReview.Decision.ACCEPTED);
      assertTrue(review.acceptedEvidencePresent());
      Files.delete(report.packet().resolve("images/S1-02.png"));
      assertFalse(review.acceptedEvidencePresent());
      assertTrue(workers.isEmpty());
    }
  }

  @Test
  void pausesCancelsLimitsDispatchAcrossStudiesAndReservesBudget() throws Exception {
    try (var q = timeout()) {
      q.configure(true, 0);
      var a = approval("study-a");
      q.enqueue(a, null, () -> loaded);
      long reserve = q.view().used();
      assertTrue(reserve > 0);
      assertThrows(IOException.class, () -> q.enqueue(approval("study-a"), null, () -> loaded));
      q.configure(true, reserve);
      var b = approval("study-b");
      assertThrows(IOException.class, () -> q.enqueue(b, null, () -> loaded));
      assertTrue(workers.isEmpty());
      q.configure(true, reserve * 4);
      q.enqueue(b, null, () -> loaded);
      q.enqueue(approval("study-c"), null, () -> loaded);
      q.enqueue(approval("study-d"), null, () -> loaded);
      q.configure(false, reserve * 4);
      assertEquals(2, workers.size());
      assertEquals(WAITING, q.active("study-c").state());
      q.cancel(q.active("study-d").job().packet());
      assertEquals(reserve * 3, q.view().used());
      workers.remove().run();
      assertEquals(2, workers.size());
      assertEquals(CHECKING, q.active("study-c").state());
      q.cancel(q.active("study-c").job().packet());
      while (!workers.isEmpty()) workers.remove().run();
      assertEquals(2, requests.get());
      assertEquals(UNKNOWN, q.prior(a).state());
      assertEquals(reserve * 2, q.view().used());
    }
  }

  @Test
  void interruptedSubmissionsAndWaitingApprovalsNeverReplayOnRestart() throws Exception {
    Path log = root.resolve("astra-queue.json");
    Path saved = root.resolve("interrupted");
    try (var q =
        queue(
            (study, key) -> {
              Files.copy(log, saved);
              requests.incrementAndGet();
              throw new IOException("connection lost");
            })) {
      q.enqueue(approval("private-uid"), null, () -> loaded);
      q.enqueue(approval("pending"), null, () -> loaded);
      workers.remove().run();
      String journal = Files.readString(saved);
      assertTrue(journal.contains("SENT"));
      assertFalse(journal.contains("private-uid"));
      assertFalse(journal.contains("secret-key"));
      assertFalse(journal.contains("private-sop"));
    }
    workers.clear();
    Files.copy(saved, log, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    try (var q = timeout()) {
      assertNull(q.view().error());
      assertTrue(workers.isEmpty());
      assertEquals(RECHECK, q.view().entries().getFirst().state());
      var repeat = approval("private-uid");
      var previous = q.prior(repeat);
      assertEquals(UNKNOWN, previous.state());
      assertThrows(IOException.class, () -> q.enqueue(repeat, null, () -> loaded));
      assertEquals(1, requests.get());
      q.enqueue(repeat, previous, () -> loaded);
      workers.remove().run();
      assertEquals(2, requests.get());
    }
  }

  @Test
  void stalePacketsSourceChangesAndLateSeriesNeverDispatch() throws Exception {
    try (var q = timeout()) {
      var a = approval("a");
      q.enqueue(a, null, () -> loaded);
      Files.writeString(a.directory().resolve("images/S1-01.png"), "changed");
      workers.remove().run();
      var b = approval("b");
      q.enqueue(b, null, () -> loaded);
      color.incrementAndGet();
      workers.remove().run();
      q.enqueue(approval("c"), null, () -> source(4));
      workers.remove().run();
      var d = approval("d");
      Files.writeString(d.directory().resolve("request.json"), "{}");
      q.enqueue(d, null, () -> loaded);
      workers.remove().run();
      q.enqueue(approval("e"), null, () -> null);
      workers.remove().run();
      var count = new AtomicInteger();
      q.enqueue(approval("f"), null, () -> count.incrementAndGet() == 1 ? loaded : source(4));
      workers.remove().run();
      assertTrue(q.view().entries().stream().allMatch(e -> e.state() == RECHECK));
      assertEquals(0, q.view().used());
      assertEquals(0, requests.get());
    }
  }

  @Test
  void quotaFailurePausesOtherSendsAndMissingKeyReleasesReservation() throws Exception {
    try (var q =
        queue(
            (study, key) -> {
              requests.incrementAndGet();
              throw new AstraRead.QuotaException();
            })) {
      var a = approval("first");
      q.enqueue(a, null, () -> loaded);
      q.enqueue(approval("second"), null, () -> loaded);
      workers.remove().run();
      workers.remove().run();
      assertEquals(QUOTA, q.prior(a).state());
      assertTrue(q.view().paused());
      assertEquals(WAITING, q.active("second").state());
      assertEquals(1, requests.get());
    }
    try (var q = new AstraQueue(root, clock, workers::add, Optional::empty, (s, k) -> fail())) {
      q.configure(false, 0);
      q.enqueue(approval("third"), null, () -> loaded);
      workers.remove().run();
      assertEquals(NO_KEY, q.view().entries().getFirst().state());
      assertEquals(0, q.view().used());
    }
  }

  @Test
  void completedReceiptRecoversAndMissingEvidenceNeverCausesResubmission() throws Exception {
    var a = approval("case");
    Path log = root.resolve("astra-queue.json");
    var saved = root.resolve("post-send");
    try (var q =
        queue(
            (study, key) -> {
              Files.copy(log, saved);
              String result =
                  "{\"estimated_uncached_usd\":1.21,\"draft\":{\"findings\":[],\"limitations\":[],\"impression\":\"Synthetic\"}}";
              var dir = study.directory();
              Files.writeString(dir.resolve("answer-astra.json"), result);
              AstraEvidence.save(study, result);
              Files.writeString(dir.resolve("answer-astra.txt"), "Header\n\nFINDINGS\nSynthetic");
              return 1.21;
            })) {
      q.enqueue(a, null, () -> loaded);
      workers.remove().run();
      assertEquals(READY, q.prior(a).state());
      assertEquals(121, q.view().used());
    }
    Files.copy(saved, log, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    try (var q = timeout()) {
      assertEquals(READY, q.prior(a).state());
      assertEquals(121, q.view().used());
      AiPacketExporter.deleteRecursively(a.directory());
      var again = approval("case");
      assertEquals(MISSING, q.prior(again).state());
      assertThrows(IOException.class, () -> q.enqueue(again, null, () -> loaded));
      assertTrue(workers.isEmpty());
    }
  }

  @Test
  void deniedAndRejectedRequestsPauseDispatchWithoutAutomaticRetries() throws Exception {
    for (int status : List.of(403, 400)) {
      try (var q =
          queue(
              (study, key) -> {
                throw new AstraRead.RejectedException(status);
              })) {
        q.configure(false, 0);
        q.enqueue(approval("case-" + status), null, () -> loaded);
        workers.remove().run();
        assertEquals(status == 403 ? DENIED : REJECTED, q.view().entries().getFirst().state());
        assertTrue(q.view().paused());
        assertEquals(0, q.view().used());
        assertTrue(workers.isEmpty());
      }
    }
  }

  @Test
  void corruptedJournalAndSecondOwnerFailClosed() throws Exception {
    try (var owner = timeout();
        var second = timeout()) {
      assertNull(owner.view().error());
      assertNotNull(second.view().error());
      assertThrows(IOException.class, () -> second.enqueue(approval("case"), null, () -> loaded));
    }
    Files.writeString(root.resolve("astra-queue.json"), "bad");
    try (var q = timeout()) {
      assertThrows(IOException.class, () -> q.enqueue(approval("case"), null, () -> loaded));
      assertEquals("bad", Files.readString(root.resolve("astra-queue.json")));
    }
    assertEquals(1250, AstraQueuePanel.parseLimit("12.50"));
    assertEquals(0, AstraQueuePanel.parseLimit(""));
    for (String invalid : List.of("-5", "zero", "0", "0.005"))
      assertThrows(IOException.class, () -> AstraQueuePanel.parseLimit(invalid));
  }
}

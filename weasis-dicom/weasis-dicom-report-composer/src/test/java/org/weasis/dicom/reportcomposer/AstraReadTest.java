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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.weasis.dicom.reportcomposer.AiPacketPlanTest.STUDY;
import static org.weasis.dicom.reportcomposer.AiPacketPlanTest.axial;
import static org.weasis.dicom.reportcomposer.AiPacketPlanTest.axials;
import static org.weasis.dicom.reportcomposer.AiPacketPlanTest.series;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.weasis.dicom.reportcomposer.AiPacketPlan.SourceSlice;

class AstraReadTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Clock CLOCK = Clock.systemUTC();
  private static final String DRAFT =
      """
      {"findings":[{"location":"Test location","finding":"Test observation","confidence":"low",
      "image_ids":["S1-01"]}],"impression":"Test only","limitations":["Synthetic data"]}
      """;
  @TempDir Path root;

  @Test
  void sendsAll200NativeImagesOnceAndLinksOnlyToOriginalStudy() throws Exception {
    var slices =
        IntStream.range(0, 100)
            .mapToObj(
                i -> {
                  var ref = axial(i).reference();
                  return new SourceSlice(
                      ref, () -> new BufferedImage(200, 200, BufferedImage.TYPE_BYTE_GRAY));
                })
            .toList();
    var metadata =
        new AiPacketPlan.Study(
            STUDY.template(), "PRIVATE NAME", "MR", "PRIVATE AGE", "PRIVATE SEX");
    var study =
        AstraStudy.prepare(
            new AiPacketSources.Collected(
                metadata,
                List.of(
                    series("10", "T2 SAG PRIVATE NAME", slices),
                    series("5", "T1 PRIVATE NAME", slices),
                    series("3", "Scout PRIVATE NAME", slices))),
            root,
            CLOCK,
            "study-a");
    assertEquals(200, study.frames().size());
    assertEquals(1, study.exclusions().size());
    assertTrue(study.overview().contains("T1"));
    assertFalse(Files.readString(study.directory().resolve("manifest.json")).contains("PRIVATE"));
    assertFalse(Files.readString(study.directory().resolve("request.json")).contains("PRIVATE"));
    AiReports.link(root, "study-a", study.directory());
    // A local change after preview cannot substitute another image in the upload.
    Files.writeString(study.directory().resolve("images/S1-001.png"), "PRIVATE");
    var body = respond(study, "completed", DRAFT.replace("S1-01", "S1-001"));
    assertEquals("gpt-6.3-astra", body.path("model").asText());
    assertFalse(body.path("store").asBoolean(true));
    assertEquals("max", body.at("/reasoning/effort").asText());
    assertTrue(body.at("/text/format/strict").asBoolean());
    assertFalse(body.toString().contains("PRIVATE"));
    var content = body.at("/input/0/content");
    assertEquals(401, content.size());
    for (int i = 0; i < 200; i++) {
      var frame = study.frames().get(i);
      assertEquals(frame.label(), content.get(2 * i + 1).path("text").asText());
      var image = content.get(2 * i + 2);
      assertEquals("original", image.path("detail").asText());
      byte[] png = Base64.getDecoder().decode(image.path("image_url").asText().split(",")[1]);
      assertArrayEquals(frame.png(), png);
      assertEquals(200, ImageIO.read(new ByteArrayInputStream(png)).getWidth());
    }
    assertTrue(AiReports.forStudy(root, "study-b").isEmpty());
    var reports = AiReports.forStudy(root, "study-a");
    assertEquals(1, reports.size());
    String result = Files.readString(reports.getFirst().file());
    assertTrue(result.contains("series 5, image 1"));
    assertTrue(result.contains("IMPRESSION"));
    assertTrue(result.contains("Synthetic data"));
    assertTrue(result.contains("800 reasoning"));
    assertTrue(result.contains("RESEARCH ONLY"));
    var saved = JSON.readTree(study.directory().resolve("answer-astra.json").toFile());
    assertEquals(0.12, saved.path("estimated_uncached_usd").asDouble(), 0.0001);
    assertTrue(saved.has("elapsed_seconds"));
    assertEquals(272001 * 16e-6 + 60e-6, AstraRead.cost(272001, 1), 0.000001);
  }

  @Test
  void oneRequestRoundTripsAnEditableTargetButNeverTransmitsTheFrameMap() throws Exception {
    var slices =
        IntStream.range(0, 3)
            .mapToObj(
                i ->
                    new SourceSlice(
                        AstraEvidenceTest.ref(i, i + 1),
                        () -> new BufferedImage(200, 200, BufferedImage.TYPE_BYTE_GRAY)))
            .toList();
    var study = prepare(slices);
    AiReports.link(root, "study-a", study.directory());
    var draft = (com.fasterxml.jackson.databind.node.ObjectNode) JSON.readTree(DRAFT);
    draft.putArray("key_images").add(AstraEvidenceTest.target(1, "S1-01"));
    var body = respond(study, "completed", draft.toString());
    assertEquals(7, body.at("/input/0/content").size());
    assertFalse(body.toString().contains("private-"));
    assertFalse(body.toString().contains(study.bindings().get("S1-01").identity()));
    var report = AiReports.forStudy(root, "study-a").getFirst();
    var review =
        AstraReview.load("study-a", report, new ReportInstructionHistory(root.resolve("history")));
    assertEquals(1, review.proposals().size());
    assertTrue(review.kept().isEmpty());
    assertEquals(
        study.bindings().get("S1-01"),
        review.items().getFirst().source.citations().getFirst().binding());
    assertFalse(Files.readString(report.file()).contains("Tendon insertion"));
  }

  @Test
  void rejectsUncitedOrUnknownImagesAndIncompleteResults() throws Exception {
    var study = prepare(axials(1, 2, 3));
    for (String draft :
        List.of(DRAFT.replace("S1-01", "S2-01"), DRAFT.replace("\"S1-01\"", ""), "{}")) {
      assertThrows(IOException.class, () -> AstraRead.format(study, JSON.readTree(draft)));
    }
    assertThrows(IOException.class, () -> respond(study, "incomplete", DRAFT));
    assertFalse(Files.exists(study.directory().resolve("answer-astra.txt")));
    assertThrows(
        IOException.class, () -> respond(study, "completed", DRAFT.replace("S1-01", "fake")));
    assertFalse(Files.exists(study.directory().resolve("answer-astra.txt")));
  }

  @Test
  void failsClosedOnMissingPixelsBadGeometryOrOversizeStudy() throws Exception {
    var broken =
        new SourceSlice(
            axial(2).reference(),
            () -> {
              throw new IllegalStateException();
            });
    assertThrows(IOException.class, () -> prepare(List.of(axial(3), broken, axial(1))));
    var bad = new SourceSlice(new ImageReference("s", "i", "1", "", "1", 1, 3), () -> null);
    assertThrows(IOException.class, () -> prepare(List.of(axial(3), bad, axial(1))));
    var oversize = java.util.Collections.nCopies(1501, axial(1));
    assertTrue(
        assertThrows(IOException.class, () -> prepare(oversize)).getMessage().contains("Too many"));
    try (var files = Files.list(root)) {
      assertTrue(files.findAny().isEmpty());
    }
  }

  @Test
  void highSensitivityIsOptInAndPreservesUncertaintyAndCitationOrder() throws Exception {
    var slices =
        IntStream.range(0, 3)
            .mapToObj(
                i ->
                    new SourceSlice(
                        AstraEvidenceTest.ref(i, i + 1),
                        () -> new BufferedImage(200, 200, BufferedImage.TYPE_BYTE_GRAY)))
            .toList();
    var loaded = new AiPacketSources.Collected(STUDY, List.of(series("1", "T2", slices)));
    var standard = AstraStudy.prepare(loaded, root, CLOCK, "study-a");
    var sensitive = AstraStudy.prepare(loaded, root, CLOCK, "study-a", AstraRead.Mode.SENSITIVE);
    assertFalse(
        Files.readString(standard.directory().resolve("request.json")).contains("review_group"));
    assertFalse(standard.fingerprint().equals(sensitive.fingerprint()));
    var draft = JSON.createObjectNode().put("impression", "Synthetic");
    draft.putArray("limitations");
    var subtle =
        AstraReviewTest.finding("L4–L5", "Possible right-sided change.")
            .put("review_group", "also_check");
    var main = AstraReviewTest.finding("L1–L2", "Test observation.").put("review_group", "main");
    draft.putArray("findings").add(subtle).add(main);
    draft.putArray("key_images").add(AstraEvidenceTest.target(1, "S1-02"));
    AiReports.link(root, "study-a", sensitive.directory());
    var request = respond(sensitive, "completed", draft.toString());
    assertTrue(request.path("instructions").asText().contains("plausible subtle"));
    assertTrue(
        request
            .at("/text/format/schema/properties/findings/items/properties/review_group")
            .isObject());
    var report = AiReports.forStudy(root, "study-a").getFirst();
    assertTrue(report.model().contains("High sensitivity"));
    var review =
        AstraReview.load("study-a", report, new ReportInstructionHistory(root.resolve("history")));
    assertFalse(review.items().getFirst().source.alsoCheck());
    var candidate = review.items().getLast();
    assertTrue(candidate.source.alsoCheck());
    assertTrue(candidate.wording().contains("Possible right-sided"));
    assertEquals(review.proposals().getFirst(), candidate.source.citations().getFirst().proposal());
    assertEquals(AstraReview.Decision.PENDING, candidate.decision());
    assertTrue(review.fullRead().contains("Also check"));
    assertThrows(IOException.class, () -> respond(sensitive, "completed", DRAFT));
  }

  private AstraStudy prepare(List<SourceSlice> slices) throws IOException {
    return AstraStudy.prepare(
        new AiPacketSources.Collected(STUDY, List.of(series("1", "T2", slices))),
        root,
        CLOCK,
        "study-a");
  }

  static JsonNode respond(AstraStudy study, String status, String draft)
      throws IOException, InterruptedException {
    var request = new AtomicReference<JsonNode>();
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/v1/responses",
        exchange -> {
          try (exchange) {
            request.set(JSON.readTree(exchange.getRequestBody()));
            var reply = JSON.createObjectNode().put("status", status);
            reply
                .putArray("output")
                .addObject()
                .putArray("content")
                .addObject()
                .put("type", "output_text")
                .put("text", draft);
            reply
                .putObject("usage")
                .put("input_tokens", 10000)
                .put("output_tokens", 1000)
                .putObject("output_tokens_details")
                .put("reasoning_tokens", 800);
            byte[] response = JSON.writeValueAsBytes(reply);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
          }
        });
    server.start();
    try {
      AstraRead.send(
          study,
          "synthetic-key",
          URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/responses"),
          CLOCK);
      return Objects.requireNonNull(request.get());
    } finally {
      server.stop(0);
    }
  }
}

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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.weasis.dicom.reportcomposer.AstraReview.Decision;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

class AstraEvidenceTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  @TempDir Path root;

  static ImageReference ref(int frame, int display) {
    return new ImageReference(
        "private-series",
        "private-sop",
        "2",
        "PRIVATE",
        "12",
        display,
        3,
        frame,
        "file:///PRIVATE",
        axial(frame).reference().geometry());
  }

  static ObjectNode target(int n, String id) {
    return JSON.createObjectNode()
        .put("finding_number", n)
        .put("image_id", id)
        .put("reason", "Tendon insertion")
        .put("x", .25)
        .put("y", .5);
  }

  static AiReports.Report packet(Path root) throws Exception {
    var report = AstraReviewTest.shoulder(root);
    var answer = report.packet().resolve("answer-astra.json");
    var node = JSON.readTree(answer.toFile());
    ((ObjectNode) node.path("draft")).putArray("key_images").add(target(1, "S1-02"));
    String raw = JSON.writeValueAsString(node);
    Files.writeString(answer, raw);
    String manifest = Files.readString(report.packet().resolve("manifest.json"));
    byte[] png = AstraStudy.png(new BufferedImage(200, 200, BufferedImage.TYPE_BYTE_GRAY));
    Files.write(
        Files.createDirectories(report.packet().resolve("images")).resolve("S1-02.png"), png);
    AstraEvidence.save(
        new AstraStudy(
            report.packet(),
            "",
            List.of(),
            List.of(),
            0,
            AiReports.hash(manifest),
            Map.of("S1-02", AstraEvidence.bind("study", "S1-02", ref(1, 2), png)),
            AstraRead.Mode.STANDARD,
            "",
            ""),
        raw);
    return report;
  }

  private AstraReview load(AiReports.Report report) throws Exception {
    return AstraReview.load("study", report, new ReportInstructionHistory(root.resolve("history")));
  }

  @Test
  void nativeFrameBindingExcludesDisplayOrderAndPrivateFieldsFromPacket() throws Exception {
    var source =
        List.of(2, 1, 0).stream()
            .map(
                i ->
                    new AiPacketPlan.SourceSlice(
                        ref(i, 3 - i),
                        () -> new BufferedImage(200, 200, BufferedImage.TYPE_BYTE_GRAY)))
            .toList();
    var study =
        AstraStudy.prepare(
            new AiPacketSources.Collected(STUDY, List.of(series("2", "T2", source))),
            root,
            Clock.systemUTC(),
            "private-study");
    assertEquals(3, study.bindings().size());
    String request = AstraRead.request(study.overview(), study.frames(), true).toString();
    assertTrue(request.contains("key_images"));
    assertTrue(request.contains("finding_number"));
    for (var text :
        List.of(
            request,
            Files.readString(study.directory().resolve("manifest.json")),
            JSON.writeValueAsString(study.bindings()))) {
      assertFalse(text.toLowerCase().contains("private"));
    }
    String id = "S1-02";
    var b = study.bindings().get(id);
    assertNotNull(b);
    assertTrue(b.matches("private-study", id, ref(1, 3)));
    assertFalse(b.matches("other", id, ref(1, 3)));
    assertFalse(b.matches("private-study", id, ref(0, 2)));
    assertFalse(b.matches("private-study", "S1-01", ref(1, 2)));
    var resliced =
        new ImageReference(
            "private-series", "private-sop", "2", "", "12", 2, 3, 1, "", ref(2, 2).geometry());
    assertFalse(b.matches("private-study", id, resliced));
    assertTrue(b.verifies(study.frames().get(1).png()));
    assertFalse(b.verifies(new byte[] {0, 1, 2}));
    assertNull(AstraEvidence.bind("study", id, axial(1).reference(), new byte[0]));
    assertFalse(request.contains(b.identity()));
    assertFalse(request.contains(b.png()));
  }

  @Test
  void onlyBoundCitedInRangeTargetsWithPreferenceForDistinctFindings() {
    var b = AstraEvidence.bind("study", "one", ref(1, 1), new byte[] {1});
    var bindings = Map.of("one", b, "two", b, "three", b, "four", b, "five", b);
    var draft = JSON.createObjectNode();
    var findings = draft.putArray("findings");
    findings.addObject().putArray("image_ids").add("one").add("two").add("three").add("four");
    findings.addObject().putArray("image_ids").add("five");
    var keys = draft.putArray("key_images");
    keys.add(target(1, "one").put("x", -0.01))
        .add(target(1, "two").put("y", 1.001))
        .add(target(1, "three").put("x", Double.NaN))
        .add(target(1, "four").put("y", "0.2"))
        .add(target(2, "one"))
        .add(target(0, "two"))
        .add(target(3, "five"))
        .add(target(1, "unknown"));
    assertTrue(AstraEvidence.targets(draft, bindings).isEmpty());
    keys.add(target(1, "one"))
        .add(target(1, "one"))
        .add(target(1, "two"))
        .add(target(1, "three"))
        .add(target(1, "four"))
        .add(target(2, "five"));
    assertEquals(
        List.of("one", "five", "two", "three"),
        AstraEvidence.targets(draft, bindings).stream().map(AstraEvidence.Target::id).toList());
  }

  @Test
  void textOnlyApprovalNeverStagesAnImageAndEditsRevokeImageApproval() throws Exception {
    var report = packet(root);
    var read = load(report);
    var first = read.items().getFirst();
    var p = read.proposals().getFirst();
    assertSame(p, first.source.citations().getFirst().proposal());
    assertNull(read.items().getLast().source.citations().getFirst().proposal());
    var corrected = List.of(new ArrowPlacement(0, .1, .4, 1));
    p.keep(first, corrected);
    assertTrue(read.kept().isEmpty());
    first.decide(Decision.ACCEPTED);
    assertTrue(read.kept().isEmpty());
    p.keep(first, corrected);
    var saved = JSON.createObjectNode();
    read.save(saved);
    var resumed = load(report);
    resumed.restore(saved);
    var kept = resumed.kept().getFirst();
    assertEquals(corrected, kept.arrows);
    var key =
        AstraNavigation.capture(
            kept, ref(1, 2), new BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB));
    assertEquals(2, key.reference().sourceFrameNumber());
    assertEquals(79.6, key.sourceArrows().getFirst().tipX(), .0001);
    assertEquals(199, key.sourceArrows().getFirst().tipY(), .0001);
    assertTrue(key.sourceArrows().getFirst().tipInsideImage());
    assertEquals(first.wording(), key.caption());
    kept.owner.edit("Reworded");
    assertTrue(resumed.kept().isEmpty());
    first.decide(Decision.REJECTED);
    first.decide(Decision.ACCEPTED);
    assertTrue(read.kept().isEmpty());
    p.keep(first, List.of());
    assertTrue(p.kept());
    first.decide(Decision.DEFERRED);
    assertTrue(read.kept().isEmpty());
  }

  @Test
  void changedAnswerOrManifestDisablesNavigationAndLegacyReadStillOpens() throws Exception {
    var report = packet(root);
    var read = load(report);
    assertEquals(1, read.proposals().size());
    var path = report.packet().resolve("answer-astra.json");
    var answer = Files.readString(path);
    Files.writeString(path, answer + " ");
    assertFalse(read.stillCurrent(root, "study", ExamTemplate.SHOULDER));
    assertTrue(load(report).proposals().isEmpty());
    Files.writeString(path, answer);
    var manifest = report.packet().resolve("manifest.json");
    Files.writeString(manifest, Files.readString(manifest) + " ");
    assertNull(load(report).items().getFirst().source.citations().getFirst().binding());
    assertEquals(3, load(AstraReviewTest.shoulder(root)).items().size());
  }

  @Test
  void normalizedTargetsUseLastSourcePixelAndRetainSubpixelPrecision() {
    var g = new ImageGeometry(1024, 512, List.of(), List.of(), List.of(2., 1.), "");
    var p = new AstraReview.Proposal(new AstraEvidence.Target(0, "S1-01", "detail", .25, 1));
    var source = AstraNavigation.sourceArrows(p, g).getFirst();
    assertEquals(127.75, source.tipX());
    assertEquals(1023, source.tipY());
    var arrow = AstraNavigation.initial(p, g.columns(), g.rows()).getFirst();
    assertEquals(source.tipX(), arrow.tipX() * 511);
    assertEquals(source.tipY(), arrow.tipY() * 1023);
  }
}

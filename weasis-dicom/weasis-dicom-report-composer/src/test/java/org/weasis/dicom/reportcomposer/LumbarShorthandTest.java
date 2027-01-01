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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

class LumbarShorthandTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final LumbarShorthand.Style STYLE = LumbarShorthand.Style.learn(Set.of());
  @TempDir Path root;

  @Test
  void confirmedRulesKeepSidesMeasurementsAndUncertainty() {
    assertEquals("Disc bulge.", STYLE.phrase("Shallow posterior disc bulge."));
    assertEquals("Disc bulge.", STYLE.phrase("Shallow posterior bulging"));
    assertEquals("3 mm disc bulge.", STYLE.phrase("3 mm disc bulge"));
    assertEquals(
        "Mild bl NF stenosis.", STYLE.phrase("Mild bilateral neural foraminal narrowing."));
    assertEquals("Mild bl NF stenosis.", STYLE.phrase("mild bl NF stenosis"));
    assertEquals(
        "Moderate left and mild right NF stenosis.",
        STYLE.phrase("Moderate left and mild right neural foraminal stenosis."));
    assertEquals("Anterolisthesis.", STYLE.phrase("Grade 1 anterolisthesis."));
    assertEquals("Anterolisthesis.", STYLE.phrase("Anterolisthesis (grade II)"));
    assertEquals("Possible anterolisthesis.", STYLE.phrase("Possible grade I anterolisthesis"));
    assertEquals(
        "Possible R eccentric disc bulge.",
        STYLE.phrase("Possible shallow right-eccentric posterior bulge"));
    assertEquals("No definite NF stenosis.", STYLE.phrase("No definite foraminal narrowing"));
  }

  @Test
  void distinctLumbarInstructionsVoteOnlyOnKnownSpellings() throws Exception {
    Path file = root.resolve("history");
    var history = new ReportInstructionHistory(file);
    for (int i = 0; i < 10; i++) {
      history.record(ExamTemplate.LUMBAR_SPINE, "Hyperint lesion");
      history.record(ExamTemplate.CERVICAL_SPINE, "Nonspec " + i);
      history.record(ExamTemplate.LUMBAR_SPINE, "Reactive endp changes " + i);
    }
    Files.writeString(file, "truncated", StandardOpenOption.APPEND);
    var style = history.lumbarStyle();
    assertEquals(
        "Hyperintense nonspecific endp lesion.",
        style.phrase("Hyperintense nonspecific endplate lesion."));
    assertEquals(1, style.aliases().size());
    assertEquals(
        "Nonspec endplate lesion.",
        history.spineStyle(ExamTemplate.CERVICAL_SPINE).phrase("Nonspecific endplate lesion"));
    assertTrue(history.spineStyle(ExamTemplate.THORACIC_SPINE).aliases().isEmpty());
  }

  @Test
  void lumbarOnlyRequestsPhrasesInTheSameResponse() {
    var other = AstraRead.request("Knee MRI • 1", List.of(), false);
    var lumbar = AstraRead.request("Lumbar spine MRI • 1", List.of(), false);
    String path = "/text/format/schema/properties/findings/items/";
    assertTrue(other.at(path + "properties/phrases").isMissingNode());
    assertTrue(lumbar.at(path + "properties/phrases/items/properties/level/enum").isArray());
    assertTrue(lumbar.at(path + "required").toString().contains("phrases"));
    assertFalse(lumbar.path("instructions").asText().contains("endp changes"));
  }

  @Test
  void scratchViewUsesTheSameOverviewOnceAndFlagsItForReview() {
    var answer = JSON.createObjectNode();
    var findings = answer.putArray("findings");
    findings.add(AstraReviewTest.finding("L3-4", "Mild disc desiccation."));
    findings.add(AstraReviewTest.finding("L4-5", "Disc T2 signal loss."));
    var draft = LumbarShorthand.format(answer, STYLE);
    assertEquals("Spondylosis.", draft.text());
    assertEquals(List.of(1, 2), draft.review());
  }

  @Test
  void groupsSortsAndDeduplicatesWhileKeepingDetailedFindings() {
    var answer = JSON.createObjectNode();
    var findings = answer.putArray("findings");
    var phrases = findings.addObject().put("finding", "Original detail").putArray("phrases");
    phrases.addObject().put("level", "L4-5").put("text", "Mild bilateral foraminal narrowing");
    phrases.addObject().put("level", "L4-5").put("text", "Grade 1 anterolisthesis");
    phrases.addObject().put("level", "L4-5").put("text", "Small disc bulge");
    phrases.addObject().put("level", "L4-5").put("text", "Disc bulge");
    phrases.addObject().put("level", "T12-L1").put("text", "Disc bulge");
    findings
        .addObject()
        .putArray("phrases")
        .addObject()
        .put("level", "unknown")
        .put("text", "skip");
    answer.putArray("limitations").add("Numbering is provisional");
    String original = answer.toString();
    var draft = LumbarShorthand.format(answer, STYLE);
    assertEquals(
        "T12-L1: Disc bulge.\nL4-5: Anterolisthesis. Disc bulge. Mild bl NF stenosis.",
        draft.text());
    assertTrue(draft.checkNumbering());
    assertFalse(draft.legacy());
    assertEquals(List.of(2), draft.review());
    assertEquals(original, answer.toString());
  }

  @Test
  void withholdsContradictoryLevelAndFlagsUncertainty() {
    var answer = JSON.createObjectNode();
    var findings = answer.putArray("findings");
    findings
        .addObject()
        .put("location", "L4–L5")
        .putArray("phrases")
        .addObject()
        .put("level", "L5-S1")
        .put("text", "Disc bulge");
    findings
        .addObject()
        .put("location", "L3–L4")
        .put("finding", "Possible protrusion")
        .putArray("phrases")
        .addObject()
        .put("level", "L3-4")
        .put("text", "Possible protrusion");
    answer.putArray("limitations").add("Artifact").add("Numbering is provisional.");
    var result = LumbarShorthand.format(answer, STYLE);
    assertEquals("L3-4: Possible protrusion.", result.text());
    assertEquals(List.of(1, 2), result.review());
    assertEquals("Numbering is provisional.", LumbarShorthand.numberingNote(answer));
  }

  @Test
  void opensEarlierPacketWithoutSendingOrRewritingIt() throws Exception {
    Path file = root.resolve("answer-astra.txt");
    Path data = root.resolve("answer-astra.json");
    Path manifest = root.resolve("manifest.json");
    Files.writeString(file, "Full read");
    String original =
        """
        {"draft":{"findings":[
          {"location":"L4–L5","finding":"Grade 1 anterolisthesis with bilateral facet arthropathy. Shallow posterior bulging."},
          {"location":"L4–L5 foramina","finding":"Mild bilateral neural foraminal narrowing."},
          {"location":"L3–L4","finding":"No disc bulge and mild bilateral foraminal stenosis."},
          {"location":"L2–L3","finding":"Possible disc bulge."},
          {"location":"L1-2 and L2-3","finding":"Disc bulge."}],
          "limitations":["Suspected transitional anatomy"]}}
        """;
    Files.writeString(data, original);
    Files.writeString(manifest, "{\"overview\":\"Lumbar spine MRI • 48\"}");
    var report = new AiReports.Report(file, root, "OpenAI", "astra", LocalDateTime.now());
    var history = new ReportInstructionHistory(root.resolve("missing"));
    var result = LumbarReview.load(report, history).orElseThrow().draft();
    assertTrue(result.legacy());
    assertTrue(result.checkNumbering());
    assertEquals(
        "L4-5: Anterolisthesis. Disc bulge. bl facet arthrosis. Mild bl NF stenosis.",
        result.text());
    assertEquals(original, Files.readString(data));
    assertEquals("Full read", Files.readString(file));
    Files.writeString(manifest, "{\"overview\":\"Knee MRI • 48\"}");
    assertTrue(LumbarReview.load(report, history).isEmpty());
    Files.writeString(manifest, "invalid");
    assertTrue(LumbarReview.load(report, history).isEmpty());
  }
}

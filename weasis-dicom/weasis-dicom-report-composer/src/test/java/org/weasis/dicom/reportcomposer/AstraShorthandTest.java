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
import static org.weasis.dicom.reportcomposer.AstraReviewTest.*;
import static org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.weasis.dicom.reportcomposer.AstraReview.Decision;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

class AstraShorthandTest {
  @TempDir Path root;

  private AstraReview read(ExamTemplate exam, ObjectNode... findings) throws Exception {
    return AstraReview.load(
        "study",
        packet(root, exam, List.of(findings)),
        new ReportInstructionHistory(root.resolve("history")));
  }

  private static ObjectNode spine(String site, String level, String original, String... phrases) {
    var f = finding(site, original);
    var list = f.putArray("phrases");
    for (var p : phrases) list.addObject().put("level", level).put("text", p);
    return f;
  }

  @Test
  void structuredLevelsMatchEachSpineTemplate() {
    for (var exam : List.of(CERVICAL_SPINE, THORACIC_SPINE, LUMBAR_SPINE)) {
      var req = AstraRead.request(exam + " • Example", List.of(), false);
      String levels =
          req.at(
                  "/text/format/schema/properties/findings/items/properties/phrases/items/properties/level/enum")
              .toString();
      assertEquals(exam == CERVICAL_SPINE, levels.contains("C7-T1"));
      assertEquals(exam == LUMBAR_SPINE, levels.contains("L5-S1"));
      assertEquals(exam == THORACIC_SPINE, levels.contains("T10-11"));
      assertFalse(req.toString().contains("bl NF"));
    }
  }

  @Test
  void overviewUsesOnlyPositiveLevelsAndEveryChangeRequiresApproval() throws Exception {
    var discs =
        finding(
            "C3-4 through C6-7 intervertebral discs",
            "Mild reduction in disc T2 signal, greatest at C4-5 and C5-6, consistent with early disc desiccation. Disc heights are maintained. The C7-T1 discs retain preserved signal and contour.");
    var list = discs.putArray("phrases");
    for (String level : List.of("C3-4", "C4-5", "C5-6", "C6-7"))
      list.addObject().put("level", level).put("text", "Mild disc desiccation");
    var report =
        packet(
            root,
            CERVICAL_SPINE,
            List.of(discs, spine("C5-6", "C5-6", "Disc bulge.", "Disc bulge")));
    var history = new ReportInstructionHistory(root.resolve("history"));
    var read = AstraReview.load("study", report, history);
    assertEquals(
        List.of("Spondylosis.", "C5-6: Disc bulge."),
        read.items().stream().map(AstraReview.Item::wording).toList());
    var overview = read.items().getFirst();
    assertEquals(discs.path("finding").asText(), overview.source.detail());
    assertFalse(overview.source.citations().isEmpty());
    assertTrue(read.fullRead().contains("C7-T1"));
    assertEquals(Decision.PENDING, overview.decision());
    var draft = new ReportDraft(new CaseContext("study", "", "", "", "", "", "Cervical spine MRI"));
    overview.decide(Decision.ACCEPTED);
    assertEquals("Spondylosis.", read.preview(draft.snapshot()).addition());
    overview.toggleLevels();
    assertTrue(read.preview(draft.snapshot()).addition().isEmpty());
    assertEquals("Spondylosis at C3-4 through C6-7.", overview.wording());
    overview.decide(Decision.ACCEPTED);
    var state = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
    read.save(state);
    var reopened = AstraReview.load("study", report, history);
    reopened.restore(state);
    assertEquals(overview.wording(), reopened.preview(draft.snapshot()).addition());
    overview.toggleLevels();
    assertEquals("Spondylosis.", overview.wording());
    assertEquals(Decision.PENDING, overview.decision());
    overview.edit("Manual wording");
    overview.toggleLevels();
    assertEquals("Manual wording", overview.wording());
    overview.reset();
    overview.decide(Decision.ACCEPTED);
    draft.setReportInstructions("Cervical spondylosis.");
    assertTrue(read.preview(draft.snapshot()).addition().isEmpty());
  }

  @Test
  void repeatedOverviewsMergeOnceAndNeverSwallowFocalRows() throws Exception {
    var read =
        read(
            LUMBAR_SPINE,
            spine(
                "L3–L4",
                "L3-4",
                "Mild disc desiccation with shallow disc bulge.",
                "Mild disc desiccation",
                "Shallow disc bulge"),
            finding("L4-5", "T2 disc signal loss."),
            finding("L5-S1", "Decreased disc T2 signal."));
    assertEquals(
        List.of("Spondylosis.", "L3-4: Disc bulge.", "Spondylosis.", "Spondylosis."),
        read.items().stream().map(AstraReview.Item::wording).toList());
    read.items().forEach(row -> row.decide(Decision.ACCEPTED));
    var draft = new ReportDraft(new CaseContext("study", "", "", "", "", "", "Lumbar spine MRI"));
    assertEquals("Spondylosis.\nL3-4: Disc bulge.", read.preview(draft.snapshot()).addition());
    var thoracic = read(THORACIC_SPINE, finding("Thoracic discs", "Multilevel disc desiccation."));
    assertEquals("Spondylosis.", thoracic.items().getFirst().wording());
    assertFalse(thoracic.items().getFirst().canToggleLevels());
    var cervical =
        read(
            CERVICAL_SPINE,
            finding("Cervical discs", "Mild T2 signal loss at C4-5 and C5-6."),
            finding("Cervical cord", "Mild T2 signal loss at C4-5 and C5-6."));
    assertEquals("Spondylosis at C4-5 and C5-6.", cervical.items().getFirst().withLevels);
    assertTrue(cervical.items().getLast().wording().contains("T2 signal loss"));
  }

  @Test
  void overviewDoesNotGeneralizeAmbiguousOrAdditionalFindings() throws Exception {
    var read =
        read(
            CERVICAL_SPINE,
            finding("C3-4", "No disc desiccation."),
            finding("C3-4", "Possible mild disc desiccation."),
            finding("C3-4", "Mild disc desiccation. Axial coverage is limited."),
            finding("C3-4", "Severe disc desiccation."),
            finding("C3-4", "Disc desiccation with a 3 mm left protrusion."),
            finding("C3-4", "Disc desiccation at C4-5."),
            finding("C3-4", "Disc desiccation. Mild left foraminal narrowing."),
            finding("C3-4", "Disc desiccation.").put("confidence", "low"),
            finding("C3-4", "Disc desiccation.").put("review_group", "also_check"),
            finding("Cord", "T2 signal loss."),
            finding("Lumbar discs", "Disc desiccation."));
    for (var row : read.items()) {
      assertFalse(row.canToggleLevels());
      assertTrue(row.wording().contains(row.source.detail()));
    }
  }

  @Test
  void approvedItemsGroupByLevelWithoutChangingEditsOrAddingDuplicates() throws Exception {
    var review =
        read(
            CERVICAL_SPINE,
            spine("C7–T1", "C7-T1", "Grade I anterolisthesis.", "Grade I anterolisthesis"),
            spine(
                "C5–C6",
                "C5-6",
                "Mild bilateral foraminal narrowing and shallow posterior disc bulge.",
                "Mild bilateral foraminal narrowing",
                "Shallow posterior disc bulge"),
            spine("C5–C6", "C5-6", "Facet arthropathy.", "Facet arthropathy"),
            spine("C4–C5", "C4-5", "Disc protrusion.", "Disc protrusion"));
    assertEquals(5, review.items().size());
    review.items().getLast().edit("My wording");
    review.items().forEach(item -> item.decide(Decision.ACCEPTED));
    review.items().get(3).decide(Decision.REJECTED);
    var draft = new ReportDraft(new CaseContext("study", "", "", "", "", "", "Cervical spine MRI"));
    var merge = review.preview(draft.snapshot());
    assertEquals(
        "My wording\nC5-6: Disc bulge. Mild bl NF stenosis.\nC7-T1: Anterolisthesis.",
        merge.addition());
    draft.setReportInstructions(merge.addition());
    assertEquals("", review.preview(draft.snapshot()).addition());
    assertTrue(review.fullRead().contains("Grade I"));
    assertTrue(review.fullRead().contains("shallow posterior"));
  }

  @Test
  void preserveQualificationOrFallBackToTheCompleteObservation() throws Exception {
    var review =
        read(
            THORACIC_SPINE,
            spine("T10–T11", "T10-11", "Shallow disc bulge.", "Shallow disc bulge"),
            spine("T11–T12", "T11-12", "3 mm right disc protrusion.", "Right disc protrusion"),
            spine("T11–T12", "T11-12", "Left disc protrusion.", "Right disc protrusion"),
            spine("T11–T12", "T11-12", "No left disc protrusion.", "Left disc protrusion"),
            spine("T11–T12", "T11-12", "Possible disc protrusion.", "Disc protrusion"),
            spine("T11–T12", "general", "Disc protrusion.", "Disc protrusion"),
            spine("T11–T12", "T11-12", "Disc bulge.", "Disc bulge")
                .put("review_group", "also_check"));
    assertEquals("T10-11: Disc bulge.", review.items().getFirst().wording());
    for (var item : review.items().subList(1, review.items().size())) {
      assertEquals("T11–T12 — " + item.source.detail(), item.wording());
      assertEquals(Decision.PENDING, item.decision());
    }
  }

  @Test
  void mixedSpineObservationsUseSourceWordingAndKeepTheOriginalEvidence() throws Exception {
    var read =
        read(
            CERVICAL_SPINE,
            spine(
                "C4–C5",
                "C4-5",
                "Shallow posterior disc bulge. No significant canal stenosis.",
                "Disc bulge",
                "Severe canal stenosis"),
            spine(
                "C6-7",
                "C6-7",
                "Mild bilateral neural foraminal narrowing. No canal stenosis.",
                "Right foraminal stenosis"),
            spine(
                "Cervical alignment",
                "general",
                "Straightening of the normal cervical lordosis. No spondylolisthesis.",
                "Straightening"),
            spine(
                "C3-4",
                "C3-4",
                "There is a 2.5 mm disc bulge left of midline. No definite foraminal narrowing.",
                "Disc bulge"));
    assertEquals(
        List.of(
            "C4-5: Disc bulge.",
            "C6-7: Mild bl NF stenosis.",
            "Straightening of the cervical lordosis.",
            "C3-4: 2.5 mm disc bulge L of midline."),
        read.items().stream().map(AstraReview.Item::wording).toList());
    var first = read.items().getFirst();
    assertTrue(first.source.detail().contains("No significant canal stenosis"));
    assertFalse(first.source.citations().isEmpty());
    assertTrue(read.items().stream().allMatch(i -> i.decision() == Decision.PENDING));
    first.decide(Decision.ACCEPTED);
    read.items().get(1).decide(Decision.REJECTED);
    var draft = new ReportDraft(new CaseContext("study", "", "", "", "", "", "Cervical spine MRI"));
    assertEquals("C4-5: Disc bulge.", read.preview(draft.snapshot()).addition());
    first.edit("My wording");
    assertTrue(read.preview(draft.snapshot()).addition().isEmpty());
    first.reset();
    assertEquals("C4-5: Disc bulge.", first.wording());
  }

  @Test
  void mixedSpineWordingNeverDropsAmbiguityOtherFindingsOrLimitations() throws Exception {
    var read =
        read(
            CERVICAL_SPINE,
            spine("C4-5", "C4-5", "No disc bulge. No canal stenosis.", "Disc bulge"),
            spine("C4-5", "C4-5", "Possible disc bulge. No canal stenosis.", "Disc bulge"),
            spine(
                "C4-5",
                "C4-5",
                "Disc bulge. No canal stenosis, but mild left foraminal narrowing.",
                "Disc bulge"),
            spine(
                "C4-5", "C4-5", "Disc bulge. No canal stenosis. Limited by motion.", "Disc bulge"),
            spine("C4-5", "C4-5", "Disc bulge at C6-7. No canal stenosis.", "Disc bulge"),
            spine("C4-5", "C4-5", "Disc bulge. No canal stenosis.", "Disc bulge")
                .put("confidence", "low"),
            spine("C4-5", "C4-5", "Disc bulge. No canal stenosis.", "Disc bulge")
                .put("review_group", "also_check"));
    for (var row : read.items()) assertEquals("C4-5 — " + row.source.detail(), row.wording());
  }

  @Test
  void shoulderAndKneeUseLocalWordingWithExplicitConfirmationForSeverity() throws Exception {
    var shoulder =
        read(
            SHOULDER,
            finding(
                "Supraspinatus tendon", "There is mild tendinosis of the supraspinatus tendon."),
            finding("Rotator cuff", "Possible tendinosis of the supraspinatus."),
            finding("Left shoulder", "Moderate tendinosis of the infraspinatus."),
            finding("Bursa", "There is no fluid."));
    assertEquals("Mild supraspinatus tendinosis.", shoulder.items().getFirst().wording());
    var possible = shoulder.items().get(1);
    assertTrue(possible.wording().contains("Possible"));
    assertFalse(possible.wording().contains("Mild"));
    assertTrue(possible.canConfirmMild());
    assertEquals(
        "Left shoulder — Moderate infraspinatus tendinosis.", shoulder.items().get(2).wording());
    assertEquals("Bursa — There is no fluid.", shoulder.items().getLast().wording());
    var knee =
        read(
            KNEE,
            finding("Knee joint", "There is a small knee joint effusion."),
            finding("Left knee", "There is a 4 mm cyst."));
    assertEquals("Small joint effusion.", knee.items().getFirst().wording());
    assertEquals("Left knee — 4 mm cyst.", knee.items().getLast().wording());
  }

  @Test
  void obsoleteDecisionsNeverShiftToLaterFindingsWhenGuardCollapsesARow() throws Exception {
    var read =
        read(
            LUMBAR_SPINE,
            spine(
                "L3-4",
                "L3-4",
                "Left disc protrusion without canal stenosis.",
                "Disc protrusion",
                "Canal stenosis"),
            spine("L4-5", "L4-5", "Disc bulge.", "Disc bulge"));
    assertEquals(2, read.items().size());
    var state = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
    state
        .putObject(read.version())
        .putObject("1")
        .put("wording", "Old wording")
        .put("decision", "ACCEPTED");
    read.restore(state);
    assertEquals(Decision.PENDING, read.items().getLast().decision());
    assertEquals("L4-5: Disc bulge.", read.items().getLast().wording());
    read.items().getLast().decide(Decision.ACCEPTED);
    read.save(state);
    read.items().getLast().reset();
    read.restore(state);
    assertEquals(Decision.ACCEPTED, read.items().getLast().decision());
  }
}

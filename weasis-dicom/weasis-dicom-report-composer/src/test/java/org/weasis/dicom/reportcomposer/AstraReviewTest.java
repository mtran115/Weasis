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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.event.ActionEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipFile;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.weasis.dicom.reportcomposer.AstraReview.Decision;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

class AstraReviewTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  @TempDir Path root;

  static ObjectNode finding(String location, String detail) {
    var node =
        JSON.createObjectNode()
            .put("location", location)
            .put("finding", detail)
            .put("confidence", "medium");
    node.putArray("image_ids").add("S1-02");
    return node;
  }

  static AiReports.Report shoulder(Path root) throws IOException {
    return packet(
        root,
        ExamTemplate.SHOULDER,
        List.of(
            finding("Supraspinatus", "Possible tendinosis of the supraspinatus."),
            finding("AC joint", "Mild AC joint osteoarthrosis."),
            finding("Bursa", "Trace fluid.")));
  }

  static AiReports.Report packet(Path root, ExamTemplate exam, List<ObjectNode> observations)
      throws IOException {
    var path = Files.createDirectories(root.resolve("ai-packet-" + exam.name()));
    var manifest = JSON.createObjectNode().put("overview", exam + " • 3 native matrix PNGs");
    manifest.putArray("images").addObject().put("id", "S1-02").put("source", "series 2, image 12");
    manifest.putArray("excluded_series").add("Series 1 — scout");
    JSON.writeValue(path.resolve("manifest.json").toFile(), manifest);
    var answer = JSON.createObjectNode();
    var draft = answer.putObject("draft").put("impression", "Original impression.");
    draft.putArray("findings").addAll(observations);
    draft
        .putArray("limitations")
        .add(exam == ExamTemplate.LUMBAR_SPINE ? "Numbering is provisional." : "Limited coverage.");
    JSON.writeValue(path.resolve("answer-astra.json").toFile(), answer);
    Files.writeString(path.resolve("answer-astra.txt"), "OpenAI · Astra (max) · 2026-12-30 18:32");
    AiReports.link(root, "study", path);
    return AiReports.forStudy(root, "study").stream()
        .filter(r -> r.packet().equals(path))
        .findFirst()
        .orElseThrow();
  }

  private AstraReview load(AiReports.Report report) throws IOException {
    return AstraReview.load("study", report, new ReportInstructionHistory(root.resolve("history")));
  }

  private static ReportDraft draft(String id) {
    return new ReportDraft(new CaseContext(id, "", "", "", "", "", "Shoulder MRI"));
  }

  @Test
  void firstRevealLocksOneLocalIndependentReadAcrossModesWithoutExport() throws Exception {
    var report = shoulder(root);
    var review = load(report);
    var draft = draft("study");
    var editor = JSON.createObjectNode();
    var pilot = editor.putObject("pilot");
    assertFalse(AstraPilot.independent(pilot, " "));
    assertTrue(AstraPilot.independent(pilot, "Private comparison notes"));
    AstraPilot.revealed(pilot, review);
    var first = pilot.path("firstReveal").asText();
    assertFalse(AstraPilot.independent(pilot, "After reveal"));
    assertTrue(pilot.has(review.version()));
    AstraPilot.revealed(pilot, null);
    assertEquals(first, pilot.path("firstReveal").asText());
    review.items().getFirst().decide(Decision.ACCEPTED);
    review.save(editor);
    assertEquals("Private comparison notes", editor.at("/pilot/independent").asText());
    assertFalse(review.preview(draft.snapshot()).addition().contains("Private comparison"));
    assertFalse(
        Files.readString(report.packet().resolve("answer-astra.json"))
            .contains("Private comparison"));
  }

  @Test
  void individualDecisionsNeverApplyByThemselvesAndEditsRequireAcceptance() throws Exception {
    var report = shoulder(root);
    var saved = Files.readString(report.packet().resolve("answer-astra.json"));
    var review = load(report);
    var draft = draft("study");
    assertTrue(review.fullRead().contains("Series 1 — scout"));
    assertTrue(review.fullRead().contains("Limited coverage."));
    var cuff = review.items().getFirst();
    assertEquals("Possible tendinosis of the supraspinatus.", cuff.wording());
    assertEquals("series 2, image 12", cuff.source.citations().getFirst().source());
    cuff.decide(Decision.ACCEPTED);
    assertTrue(review.preview(draft.snapshot()).addition().startsWith("Possible"));
    cuff.confirmMild();
    review.items().get(1).decide(Decision.REJECTED);
    review.items().get(2).decide(Decision.DEFERRED);
    assertTrue(draft.snapshot().isEmpty());
    assertEquals(
        "Mild tendinosis of the supraspinatus.", review.preview(draft.snapshot()).addition());
    cuff.edit("Edited by reader");
    assertEquals(Decision.PENDING, cuff.decision());
    assertEquals("", review.preview(draft.snapshot()).addition());
    assertFalse(cuff.canConfirmMild());
    cuff.decide(Decision.ACCEPTED);
    assertEquals("Edited by reader", review.preview(draft.snapshot()).addition());
    cuff.edit(" ");
    cuff.decide(Decision.ACCEPTED);
    assertEquals(Decision.PENDING, cuff.decision());
    assertEquals(saved, Files.readString(report.packet().resolve("answer-astra.json")));
  }

  @Test
  void lumbarPhrasesHaveIndependentDecisionsAndUncertainOrMismatchedFindingsKeepTheirSource()
      throws Exception {
    var level =
        finding("L4–L5", "Grade I anterolisthesis with mild bilateral foraminal narrowing.");
    var phrases = level.putArray("phrases");
    phrases
        .addObject()
        .put("level", "L4-5")
        .put("text", "Mild bilateral neural foraminal narrowing");
    phrases.addObject().put("level", "L4-5").put("text", "Grade I anterolisthesis");
    var possible = finding("L2–L3", "Possible disc bulge.");
    possible.putArray("phrases").addObject().put("level", "L2-3").put("text", "Disc bulge");
    var mismatch = finding("L1–L2", "Small bulge.");
    mismatch.putArray("phrases").addObject().put("level", "L4-5").put("text", "Disc bulge");
    var read =
        load(
            packet(
                root,
                ExamTemplate.LUMBAR_SPINE,
                List.of(
                    level, possible, mismatch, finding("L3–L4", "Shallow posterior disc bulge."))));
    assertTrue(read.verifyNumbering());
    assertEquals("Numbering is provisional.", read.numberingNote());
    assertEquals(
        List.of(
            "L4-5: Anterolisthesis.",
            "L4-5: Mild bl NF stenosis.",
            "L2–L3 — Possible disc bulge.",
            "L1–L2 — Small bulge.",
            "L3-4: Disc bulge."),
        read.items().stream().map(AstraReview.Item::wording).toList());
    read.items().getFirst().decide(Decision.REJECTED);
    read.items().get(1).decide(Decision.ACCEPTED);
    assertEquals("L4-5: Mild bl NF stenosis.", read.preview(draft("study").snapshot()).addition());
  }

  @Test
  void currentStudyTemplateAndExactSnapshotAreRequired() throws Exception {
    var report = shoulder(root);
    var review = load(report);
    assertTrue(review.stillCurrent(root, "study", ExamTemplate.SHOULDER));
    assertFalse(review.stillCurrent(root, "other", ExamTemplate.SHOULDER));
    assertFalse(review.stillCurrent(root, "study", ExamTemplate.KNEE));
    assertThrows(IllegalArgumentException.class, () -> review.preview(draft("other").snapshot()));
    Path answer = report.packet().resolve("answer-astra.json");
    String saved = Files.readString(answer);
    Files.writeString(answer, saved.replace("Possible", "Probable"));
    assertFalse(review.stillCurrent(root, "study", ExamTemplate.SHOULDER));
    Files.writeString(answer, saved.replace("S1-02", "S2-99"));
    assertThrows(IOException.class, () -> load(report));
    Files.delete(answer);
    assertFalse(review.stillCurrent(root, "study", ExamTemplate.SHOULDER));
    assertThrows(IOException.class, () -> load(report));
  }

  @Test
  void localDecisionsRestoreOnlyForSameStudyAndPacketAndNeverEnterExport() throws Exception {
    var report = shoulder(root);
    var review = load(report);
    review.items().getFirst().edit("Unapplied edit");
    review.items().getFirst().decide(Decision.ACCEPTED);
    review.items().get(1).decide(Decision.REJECTED);
    review.items().getLast().decide(Decision.DEFERRED);
    var state = JSON.createObjectNode();
    review.save(state.putObject("astraReviews"));
    var store = new TrainingCaseStore(root.resolve("local"));
    var draft = draft("study");
    draft.setReportInstructions("Original");
    store.save(TrainingCaseSnapshot.capture(draft, "SHOULDER", state));
    var loaded = store.load("study").orElseThrow();
    assertEquals("Original", loaded.draft().snapshot().reportText());
    var restored = load(report);
    var values = loaded.editorState().path("astraReviews");
    restored.restore(values);
    assertEquals(
        List.of(Decision.ACCEPTED, Decision.REJECTED, Decision.DEFERRED),
        restored.items().stream().map(AstraReview.Item::decision).toList());
    assertEquals("Unapplied edit", restored.preview(draft.snapshot()).addition());
    var other =
        AstraReview.load("other", report, new ReportInstructionHistory(root.resolve("history")));
    other.restore(values);
    assertEquals(Decision.PENDING, other.items().getFirst().decision());
    var file = report.packet().resolve("answer-astra.json");
    Files.writeString(file, Files.readString(file).replace("Possible", "Probable"));
    var changed = load(report);
    changed.restore(values);
    assertEquals(Decision.PENDING, changed.items().getFirst().decision());
  }

  @Test
  void appendKeepsManualWorkSkipsDuplicatesAndUndoesOnlyTheBatch() throws Exception {
    var review = load(shoulder(root));
    var draft = draft("study");
    draft.addFinding(FindingEntry.create("Mild AC joint osteoarthrosis", "", false));
    draft.setReportInstructions("Already here.\nOriginal");
    review.items().forEach(item -> item.decide(Decision.ACCEPTED));
    review.items().getLast().edit("already here");
    review.items().getLast().decide(Decision.ACCEPTED);
    var merge = review.preview(draft.snapshot());
    assertEquals(2, merge.skipped());
    assertEquals("Possible tendinosis of the supraspinatus.", merge.addition());
    SwingUtilities.invokeAndWait(
        () -> {
          JTextArea text = ComposerTextEditing.install(new JTextArea());
          text.append(draft.reportInstructions());
          merge.appendTo(text);
          assertEquals("Already here.\nOriginal\n" + merge.addition(), text.getText());
          draft.setReportInstructions(text.getText());
          assertTrue(review.preview(draft.snapshot()).addition().isEmpty());
          text.getActionMap()
              .get("composer-undo")
              .actionPerformed(new ActionEvent(text, 0, "undo"));
          assertEquals("Already here.\nOriginal", text.getText());
        });
  }

  @Test
  void onlyAppliedWordingAppearsInTextAndWordExports() throws Exception {
    var review = load(shoulder(root));
    var draft = draft("study");
    draft.setReportInstructions("My original text");
    review.items().getFirst().confirmMild();
    review.items().get(1).decide(Decision.REJECTED);
    review.items().getLast().decide(Decision.DEFERRED);
    for (boolean apply : List.of(false, true)) {
      if (apply) {
        var change = review.preview(draft.snapshot());
        SwingUtilities.invokeAndWait(
            () -> {
              var instructions = new JTextArea(draft.reportInstructions());
              change.appendTo(instructions);
              draft.setReportInstructions(instructions.getText());
            });
      }
      var folder =
          new CasePacketExporter().export(draft.snapshot(), root.resolve("export")).caseDirectory();
      try (var zip = new ZipFile(folder.resolve("TRANSCRIPTION_INSTRUCTIONS.docx").toFile())) {
        String document =
            new String(
                zip.getInputStream(zip.getEntry("word/document.xml")).readAllBytes(),
                StandardCharsets.UTF_8);
        for (String output :
            List.of(document, Files.readString(folder.resolve("REPORT_TEXT.txt")))) {
          assertTrue(output.contains("My original text"));
          assertEquals(apply, output.contains("Mild tendinosis of the supraspinatus."));
          for (String excluded :
              List.of(
                  "Possible tendinosis",
                  "AC joint",
                  "Trace fluid",
                  "Original impression",
                  "Limited coverage",
                  "S1-02",
                  "confidence")) {
            assertFalse(output.contains(excluded));
          }
        }
      }
    }
  }

  @Test
  void neverDropsLateralityForMildShortcutAndNeverInfersNormalFromEmptyResults() throws Exception {
    var sided =
        load(
            packet(
                root,
                ExamTemplate.SHOULDER,
                List.of(finding("Right supraspinatus", "Possible supraspinatus tendinosis."))));
    var item = sided.items().getFirst();
    assertFalse(item.canConfirmMild());
    item.confirmMild();
    assertEquals(Decision.PENDING, item.decision());
    assertTrue(item.wording().contains("Right"));
    var empty = load(packet(root, ExamTemplate.BRAIN, List.of()));
    assertTrue(empty.items().isEmpty());
    assertTrue(empty.preview(draft("study").snapshot()).addition().isEmpty());
  }
}

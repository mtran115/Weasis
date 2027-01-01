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

import java.awt.Container;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.weasis.dicom.reportcomposer.AstraFeedback.Outcome;
import org.weasis.dicom.reportcomposer.AstraReview.Decision;

class AstraFeedbackTest {
  @TempDir Path root;
  private ReportInstructionHistory history;
  private AstraFeedback feedback;
  private AstraReview read;
  private AstraFeedback.Session session;
  private static final String EDIT = "Mild AC OA.";

  @BeforeEach
  void setup() throws Exception {
    history = new ReportInstructionHistory(root.resolve("history"));
    feedback = history.feedback();
    read = AstraReview.load("study", AstraEvidenceTest.packet(root), history);
    session = feedback.new Session(read, () -> fail("Feedback write failed"));
  }

  private AstraFeedback.Summary summary() throws Exception {
    return feedback.summary().get(10, TimeUnit.SECONDS);
  }

  private String raw() throws IOException {
    return Files.readString(
        root.resolve("astra-feedback").resolve(AiReports.hash(read.version()) + ".json"));
  }

  private void acceptEdit() {
    var row = read.items().get(1);
    row.edit(EDIT);
    row.decide(Decision.ACCEPTED);
    session.changed();
  }

  @Test
  void acceptedEditsStayPendingUntilExplicitPromotion() throws Exception {
    var row = read.items().get(1);
    row.edit("unfinished sensitive draft");
    session.changed();
    assertTrue(summary().reads().isEmpty());
    acceptEdit();
    session.changed();
    read.items().getFirst().decide(Decision.REJECTED);
    read.items().getLast().decide(Decision.ACCEPTED);
    session.changed();
    var review = summary();
    assertEquals(1, review.candidates().size());
    assertEquals(1, review.reads().size());
    var rows = review.reads().getFirst().rows();
    assertEquals(Outcome.REJECTED, rows.get(0).outcome());
    assertEquals(Outcome.REWRITTEN, rows.get(1).outcome());
    assertEquals(Outcome.UNCHANGED, rows.get(2).outcome());
    assertFalse(raw().contains("unfinished"));
    assertFalse(raw().contains(read.items().getFirst().source.detail()));
    assertFalse(raw().contains("S1-02"));
    assertFalse(raw().contains("study"));
    assertTrue(history.mappings().read().isEmpty());
    var pair = review.candidates().keySet().iterator().next();
    assertEquals(1, review.candidates().get(pair));
    assertEquals(row.mappingKey(), pair.key());
    assertEquals(EDIT, pair.wording());
    var approved = "Mild AC joint OA.";
    assertTrue(feedback.resolve(pair, approved).get().candidates().isEmpty());
    assertFalse(raw().contains(EDIT));
    assertFalse(raw().contains(row.source.detail()));
    var loaded = AstraReview.load("study", read.report(), history).items().get(1);
    assertEquals(approved, loaded.suggestion());
    assertEquals(Decision.PENDING, loaded.decision());
    assertEquals(EDIT, row.wording());
    assertEquals(Decision.ACCEPTED, row.decision());
    assertTrue(feedback.clear().get().reads().isEmpty());
    assertEquals(approved, history.mappings().read().get(row.mappingKey()));
  }

  @Test
  void resetDismissExpiryAndLibraryConflictsCannotSilentlyTeach() throws Exception {
    acceptEdit();
    var candidate = summary().candidates().keySet().iterator().next();
    read.items().get(1).reset();
    session.changed();
    assertTrue(summary().reads().isEmpty());
    assertThrows(ExecutionException.class, () -> feedback.resolve(candidate, EDIT).get());
    acceptEdit();
    assertTrue(feedback.resolve(candidate, null).get().candidates().isEmpty());
    assertFalse(raw().contains(EDIT));
    read.items().getFirst().confirmMild();
    session.changed();
    var current = summary();
    assertEquals(Outcome.SEVERITY, current.reads().getFirst().rows().get(0).outcome());
    assertTrue(current.candidates().isEmpty());
    read.items().get(1).decide(Decision.DEFERRED);
    session.changed();
    acceptEdit();
    history.mappings().replace(candidate.key(), null, "Existing");
    assertThrows(ExecutionException.class, () -> feedback.resolve(candidate, EDIT).get());
    assertEquals("Existing", history.mappings().read().get(candidate.key()));
    var later =
        new AstraFeedback(
            root.resolve("astra-feedback"),
            history.mappings(),
            Clock.offset(Clock.systemUTC(), Duration.ofDays(6)));
    var expired = later.summary().get();
    assertTrue(expired.candidates().isEmpty());
    assertEquals(2, expired.reads().getFirst().rows().size());
    assertFalse(raw().contains(EDIT));
  }

  @Test
  void imageChangesAreIndependentAndDoNotCopyDicomOrText() throws Exception {
    var p = read.proposals().getFirst();
    var item = read.items().getFirst();
    item.decide(Decision.ACCEPTED);
    p.keep(item, AstraNavigation.initial(p, 200, 200));
    session.changed();
    assertEquals("Tip kept", summary().reads().getFirst().images().get(0).action());
    var arrows = List.of(new ArrowPlacement(.1, .2, .38, .6));
    p.keep(item, arrows);
    session.changed();
    var record = summary().reads().getFirst();
    assertEquals(1, record.images().size());
    var image = record.images().get(0);
    assertEquals("Tip moved", image.action());
    assertEquals(.25, image.tip().x());
    assertEquals(arrows, image.arrows());
    assertEquals("2/12", image.selected());
    assertFalse(raw().contains("private"));
    assertFalse(raw().contains(item.source.detail()));
    assertFalse(raw().contains(item.wording()));
    p.toggleSkipped();
    session.changed();
    assertEquals("Rejected", summary().reads().getFirst().images().get(0).action());
    assertEquals(Decision.ACCEPTED, item.decision());
    p.toggleSkipped();
    session.changed();
    assertTrue(summary().reads().getFirst().images().isEmpty());
  }

  @Test
  void repeatedExamplesGroupAcrossReadsAndDismissTogether() throws Exception {
    acceptEdit();
    var second = AstraReview.load("another-study", read.report(), history);
    var other = feedback.new Session(second, () -> fail());
    second.items().get(1).edit(EDIT);
    second.items().get(1).decide(Decision.ACCEPTED);
    other.changed();
    var data = summary();
    assertEquals(2, data.reads().size());
    assertEquals(1, data.candidates().size());
    assertEquals(2, data.candidates().values().iterator().next());
    SwingUtilities.invokeAndWait(
        () -> {
          var panel = new AstraFeedbackDialog(feedback);
          panel.render(data, "");
          panel.setSize(panel.getPreferredSize());
          layout(panel);
          var image =
              new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_RGB);
          var g = image.createGraphics();
          panel.printAll(g);
          g.dispose();
          if (Boolean.getBoolean("astra.feedback.preview")) {
            try {
              ImageIO.write(image, "png", Path.of("target/feedback-preview.png").toFile());
            } catch (IOException e) {
              fail(e);
            }
          }
          panel.render(new AstraFeedback.Summary(List.of(), java.util.Map.of(), 0), "");
        });
    assertTrue(
        feedback
            .resolve(data.candidates().keySet().iterator().next(), null)
            .get()
            .candidates()
            .isEmpty());
    assertTrue(history.mappings().read().isEmpty());
  }

  private static void layout(Container c) {
    c.doLayout();
    for (var child : c.getComponents()) if (child instanceof Container nested) layout(nested);
  }
}

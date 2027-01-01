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
import static org.weasis.dicom.reportcomposer.AstraQueue.State.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.weasis.dicom.reportcomposer.AstraQueue.Entry;
import org.weasis.dicom.reportcomposer.AstraWorklist.Filter;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

class AstraWorklistTest {
  private static final String VERSION = "a".repeat(64);
  private static final String A = AiReports.hash("study");
  private static final String B = A.substring(0, 10) + "b".repeat(54);
  @TempDir Path root;

  private static Entry job(String hash, int id, AstraQueue.State state, String version) {
    var mode = id % 2 == 0 ? AstraRead.Mode.SENSITIVE : AstraRead.Mode.STANDARD;
    var job =
        new AstraQueue.Job(
            "ai-packet-20261231-010101-%06x".formatted(id),
            hash,
            "Shoulder",
            mode,
            VERSION,
            VERSION,
            200,
            id,
            version);
    return new Entry(job, state, id, 90);
  }

  private static AstraInbox.View inbox(AstraInbox.State state) {
    return new AstraInbox.View(
        List.of(
            new AstraInbox.Study(A, VERSION, ExamTemplate.SHOULDER, 3, 82, state, Instant.EPOCH)),
        0,
        0);
  }

  private static AstraQueue.View queue(Entry... entries) {
    return new AstraQueue.View(false, 0, 0, List.of(entries), null);
  }

  @Test
  void mergesFullStudyIdentityAndKeepsBothModesWhileLatestDeterminesNext() {
    var old = job(A, 1, READY, VERSION);
    var latest = job(A, 3, SENT, VERSION);
    var other = job(B, 2, READY, "");
    var rows =
        AstraWorklist.rows(inbox(AstraInbox.State.IMPORTED), queue(latest, other, old), h -> false);
    assertEquals(2, rows.size());
    var row = rows.getFirst();
    assertEquals(List.of(latest, old), row.attempts());
    assertTrue(row.saved(old));
    assertTrue(row.matches(Filter.ACTIVE));
    assertFalse(row.matches(Filter.READY));
    assertEquals(B, AstraWorklist.next(rows, A, h -> true).hash());
    assertNull(AstraWorklist.next(rows, B, h -> true));
    assertNull(AstraWorklist.next(List.of(), A, h -> true));
    var ready = AstraWorklist.rows(inbox(AstraInbox.State.IMPORTED), queue(other, old), h -> false);
    assertEquals(A, AstraWorklist.next(ready, "", A::equals).hash());
    assertEquals(B, AstraWorklist.next(ready, A, h -> true).hash());
    assertNull(AstraWorklist.next(ready, A, A::equals));
    var failed =
        AstraWorklist.rows(
                inbox(AstraInbox.State.IMPORTED),
                queue(job(A, 4, UNKNOWN, VERSION), old),
                h -> false)
            .getFirst();
    assertTrue(failed.matches(Filter.ATTENTION));
    assertFalse(failed.ready());
    assertTrue(failed.saved(old));
  }

  @Test
  void neverAdvancesToChangedMissingUnverifiedOrIncompleteSources() {
    var old = job(A, 1, READY, "c".repeat(64));
    var changed =
        AstraWorklist.rows(inbox(AstraInbox.State.UPDATED), queue(old), h -> false).getFirst();
    assertTrue(changed.matches(Filter.IMPORT));
    assertTrue(changed.matches(Filter.ATTENTION));
    assertFalse(changed.saved(old));
    assertEquals("Earlier version", changed.status(old));
    var imported = inbox(AstraInbox.State.IMPORTED);
    assertFalse(AstraWorklist.rows(imported, queue(old), h -> false).getFirst().ready());
    var good = job(A, 2, READY, VERSION);
    assertTrue(AstraWorklist.rows(imported, queue(good), h -> false).getFirst().ready());
    var legacy = AstraWorklist.rows(imported, queue(job(A, 3, READY, "")), h -> false).getFirst();
    assertFalse(legacy.ready());
    assertTrue(legacy.matches(Filter.ATTENTION));
    for (var state :
        List.of(AstraInbox.State.WAITING, AstraInbox.State.INCOMPLETE, AstraInbox.State.CONFLICT)) {
      var row = AstraWorklist.rows(inbox(state), queue(good), h -> false).getFirst();
      assertTrue(row.held());
      assertFalse(row.saved(good));
    }
    var missing =
        AstraWorklist.rows(new AstraInbox.View(List.of(), 0, 0), queue(good), h -> true).getFirst();
    assertTrue(missing.held());
    assertFalse(missing.ready());
    assertTrue(missing.matches(Filter.ATTENTION));
    assertTrue(
        AstraWorklist.rows(inbox(AstraInbox.State.READY), queue(), h -> false)
            .getFirst()
            .needsImport());
  }

  private <T extends Component> T find(Container c, Class<T> type, String label) {
    for (var child : c.getComponents()) {
      if (type.isInstance(child)
          && (label == null || child instanceof AbstractButton b && b.getText().equals(label)))
        return type.cast(child);
      if (child instanceof Container nested) {
        var result = find(nested, type, label);
        if (result != null) return result;
      }
    }
    return null;
  }

  @Test
  void historySelectionSurvivesRefreshAndMarkingDoesNotAffectAnotherRead() throws Exception {
    var old = job(A, 1, READY, "");
    var other = job(B, 2, READY, "");
    var latest = job(A, 3, READY, "");
    var jobs = List.of(old, other, latest);
    for (var e : jobs) {
      var dir = root.resolve(e.job().packet());
      Files.createDirectories(dir.resolve("images"));
      for (var name : List.of("answer-astra.json", "answer-astra.txt", "manifest.json"))
        Files.createFile(dir.resolve(name));
    }
    var mapper = new ObjectMapper();
    var journal = mapper.valueToTree(new AstraQueue.Journal(1, true, 0, jobs));
    for (var entry : journal.path("entries")) {
      ((com.fasterxml.jackson.databind.node.ObjectNode) entry).remove("reviewed");
      ((com.fasterxml.jackson.databind.node.ObjectNode) entry.path("job")).remove("sourceVersion");
    }
    mapper.writeValue(root.resolve("astra-queue.json").toFile(), journal);
    try (var q =
        new AstraQueue(root, Clock.systemUTC(), r -> fail(), Optional::empty, (a, b) -> fail())) {
      assertNull(q.view().error());
      var opened = new AtomicReference<Entry>();
      var batchParent = new AtomicReference<Component>();
      SwingUtilities.invokeAndWait(
          () -> {
            var panel =
                new AstraWorklistPanel(
                    new AstraInboxMonitor(),
                    q,
                    "study",
                    new AstraWorklistPanel.Actions() {
                      public void load(
                          AstraInbox.Import staged, Consumer<Boolean> done, Entry read) {
                        fail();
                      }

                      public void loadQuietly(AstraInbox.Import staged, Consumer<Boolean> done) {
                        fail();
                      }

                      public void batch(Component parent, List<AstraInbox.Study> imported) {
                        assertTrue(imported.isEmpty());
                        batchParent.set(parent);
                      }

                      public java.util.Set<String> loadedStudies() {
                        return java.util.Set.of(A, B);
                      }

                      public void open(String hash, Entry read) {
                        assertEquals(hash, read.job().studyHash());
                        opened.set(read);
                      }
                    });
            find(panel, JButton.class, "Prepare batch…").doClick(0);
            assertSame(panel, batchParent.get());
            var history = find(panel, JComboBox.class, null);
            assertEquals(2, history.getItemCount());
            history.setSelectedIndex(1);
            find(panel, JButton.class, "Mark reviewed").doClick(0);
            assertEquals(1, history.getSelectedIndex());
            assertTrue(q.view().entries().getLast().reviewed());
            assertFalse(q.view().entries().getFirst().reviewed());
            find(panel, JButton.class, "Open for review").doClick(0);
            assertEquals(old.job(), opened.get().job());
            find(panel, JButton.class, "Open next ready").doClick(0);
            assertEquals(other, opened.get());
            history.setSelectedIndex(0);
            find(panel, JButton.class, "Mark reviewed").doClick(0);
            find(panel, JToggleButton.class, "Reviewed  1").doClick(0);
            assertEquals(1, find(panel, JTable.class, null).getRowCount());
            find(panel, JButton.class, "Mark unreviewed").doClick(0);
            assertEquals(0, find(panel, JTable.class, null).getRowCount());
          });
    }
  }

  @Test
  void selectingASavedPacketWaitsForExactReadAndNeverRevealsFindings() throws Exception {
    var report = AstraReviewTest.shoulder(root);
    var sample = job(A, 1, READY, "");
    var exact =
        new Entry(
            new AstraQueue.Job(
                report.packet().getFileName().toString(),
                A,
                "Shoulder",
                AstraRead.Mode.STANDARD,
                VERSION,
                VERSION,
                0,
                1,
                ""),
            READY,
            1,
            0);
    SwingUtilities.invokeAndWait(
        () -> {
          var panel =
              new AstraReviewPanel(
                  new ReportInstructionHistory(root.resolve("history")), () -> {}, r -> fail());
          panel.study("study", ExamTemplate.SHOULDER, null);
          panel.selectRead(sample);
          panel.reports(List.of(report));
          var reveal = find(panel, JButton.class, "Show findings");
          assertFalse(reveal.isEnabled());
          panel.selectRead(exact);
          assertTrue(reveal.isEnabled());
          assertTrue(panel.state().isEmpty());
        });
  }
}

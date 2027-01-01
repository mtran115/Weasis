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
import static org.weasis.dicom.reportcomposer.AstraRead.Mode.*;

import java.awt.Component;
import java.awt.Container;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.swing.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class AstraBatchTest {
  @TempDir Path root;
  private final ArrayDeque<Runnable> workers = new ArrayDeque<>();
  private final AtomicInteger calls = new AtomicInteger();
  private final AiPacketSources.Collected images =
      new AiPacketSources.Collected(
          STUDY,
          List.of(
              series("1", "T2 SAG", sagittals(-2, 0, 2)), series("2", "Scout", axials(-1, 0, 1))));
  private final AtomicReference<AiPacketSources.Collected> source = new AtomicReference<>(images);
  private AstraQueue queue;
  private AstraBatch batch;

  @BeforeEach
  void start() throws Exception {
    queue =
        new AstraQueue(
            root,
            Clock.systemUTC(),
            workers::add,
            () -> Optional.of("test"),
            (study, key) -> {
              calls.incrementAndGet();
              return 1;
            });
    queue.configure(true, 0);
    batch = new AstraBatch(root, new AstraImageHistory(root.resolve("history")), queue);
  }

  @AfterEach
  void close() throws Exception {
    queue.close();
  }

  private AstraBatch.Target target(String key) {
    return new AstraBatch.Target(
        key,
        STUDY.template(),
        AiReports.hash(key + "-version"),
        6,
        () -> {
          assertTrue(SwingUtilities.isEventDispatchThread());
          return source.get();
        });
  }

  @Test
  void changedFrameCountOrWrongTemplateCannotCreateAPacket() throws Exception {
    var stale = new AstraBatch.Target("id", STUDY.template(), "", 5, () -> images);
    var wrongExam =
        new AstraBatch.Target("id", MriFindingCatalog.ExamTemplate.SHOULDER, "", 6, () -> images);
    for (var invalid : List.of(stale, wrongExam)) {
      assertThrows(AstraStudy.PreparationIssue.class, () -> batch.prepare(invalid, STANDARD));
    }
    try (var files = Files.list(root)) {
      assertFalse(files.anyMatch(p -> Files.isDirectory(p)));
    }
    assertTrue(queue.view().entries().isEmpty());
  }

  @Test
  void preparationAndKeepLocalNeverReserveOrEnqueueAndEachApprovalChecksBudget() throws Exception {
    var a = batch.prepare(target("a"), SENSITIVE);
    var b = batch.prepare(target("b"), STANDARD);
    assertEquals(3, a.images());
    assertEquals(1, a.excluded());
    assertEquals(SENSITIVE, a.snapshot().mode());
    assertNotEquals(a.snapshot().directory(), b.snapshot().directory());
    var first = batch.open(a);
    var second = batch.open(b);
    assertFalse(batch.review(a, first, (t, s, p, q) -> false));
    assertTrue(queue.view().entries().isEmpty());
    assertEquals(0, queue.view().used());
    assertThrows(IOException.class, () -> batch.review(a, second, (t, s, p, q) -> fail()));
    queue.configure(true, a.reserve());
    assertTrue(batch.review(a, first, (t, s, p, q) -> true));
    assertEquals(a.reserve(), queue.view().used());
    assertEquals(a.target().version(), queue.active("a").job().sourceVersion());
    assertThrows(IOException.class, () -> batch.prepare(target("a"), STANDARD));
    assertThrows(IOException.class, () -> batch.review(b, second, (t, s, p, q) -> true));
    assertEquals(1, queue.view().entries().size());
    assertNull(queue.active("b"));
    assertTrue(workers.isEmpty());
    assertEquals(0, calls.get());
  }

  @Test
  void staleSourceIsBlockedBeforePreviewAfterConfirmationAndBeforeDispatch() throws Exception {
    var packet = batch.prepare(target("a"), STANDARD);
    var study = batch.open(packet);
    source.set(null);
    assertThrows(IOException.class, () -> batch.open(packet));
    assertThrows(IOException.class, () -> batch.review(packet, study, (t, s, p, q) -> fail()));
    source.set(images);
    assertThrows(
        IOException.class,
        () ->
            batch.review(
                packet,
                study,
                (t, s, p, q) -> {
                  source.set(
                      new AiPacketSources.Collected(STUDY, List.of(images.series().getFirst())));
                  return true;
                }));
    assertTrue(queue.view().entries().isEmpty());
    source.set(images);
    assertTrue(batch.review(packet, study, (t, s, p, q) -> true));
    source.set(null);
    queue.configure(false, 0);
    workers.remove().run();
    assertEquals(AstraQueue.State.RECHECK, queue.view().entries().getFirst().state());
    assertEquals(0, calls.get());
    assertEquals(0, queue.view().used());
  }

  @Test
  void repeatWarningsStayBoundToTheOriginalModeAndChangedFilesBlockPreview() throws Exception {
    var packet = batch.prepare(target("a"), STANDARD);
    assertTrue(batch.review(packet, batch.open(packet), (t, s, p, q) -> true));
    queue.configure(false, 0);
    workers.remove().run();
    assertEquals(1, calls.get());
    var again = batch.prepare(target("a"), STANDARD);
    var sensitive = batch.prepare(target("a"), SENSITIVE);
    assertFalse(
        batch.review(
            again,
            batch.open(again),
            (t, s, p, q) -> {
              assertNotNull(p);
              return false;
            }));
    assertFalse(
        batch.review(
            sensitive,
            batch.open(sensitive),
            (t, s, p, q) -> {
              assertNull(p);
              return false;
            }));
    Files.writeString(again.snapshot().directory().resolve("manifest.json"), "{}");
    assertThrows(IOException.class, () -> batch.open(again));
    assertEquals(1, calls.get());
  }

  private static <T extends Component> T find(Container c, Class<T> type, String name) {
    for (Component child : c.getComponents()) {
      if (type.isInstance(child)
          && (name == null || child instanceof JButton b && name.equals(b.getText())))
        return type.cast(child);
      if (child instanceof Container nested) {
        T result = find(nested, type, name);
        if (result != null) return result;
      }
    }
    return null;
  }

  private AstraBatchPanel panel;
  private JTable table;

  private JButton button(String text) {
    return find(panel, JButton.class, text);
  }

  private void await(BooleanSupplier condition) throws Exception {
    var done = new CountDownLatch(1);
    SwingUtilities.invokeAndWait(
        () -> {
          if (condition.getAsBoolean()) done.countDown();
          else
            table
                .getModel()
                .addTableModelListener(
                    e ->
                        SwingUtilities.invokeLater(
                            () -> {
                              if (condition.getAsBoolean()) done.countDown();
                            }));
        });
    assertTrue(done.await(10, TimeUnit.SECONDS));
  }

  @Test
  void mixedBatchSkipsFailureAdvancesOnePreviewAtATimeAndKeepsUncheckedStudyOut() throws Exception {
    var previews = new AtomicInteger();
    SwingUtilities.invokeAndWait(
        () -> {
          var bad = new AstraBatch.Target("bad", STUDY.template(), "", 0, () -> null);
          panel =
              new AstraBatchPanel(
                  batch,
                  List.of(target("a"), bad, target("b"), target("unselected")),
                  SENSITIVE,
                  queue,
                  (t, s, p, q) -> {
                    previews.incrementAndGet();
                    return t.key().equals("b");
                  });
          table = find(panel, JTable.class, null);
          assertFalse(button("Prepare locally").isEnabled());
          for (int i = 0; i < 3; i++) table.setValueAt(true, i, 0);
          button("Prepare locally").doClick(0);
          assertFalse(button("Preview selected…").isEnabled());
        });
    await(() -> button("Preview selected…").isEnabled());
    SwingUtilities.invokeAndWait(
        () -> {
          assertEquals("Ready to preview", table.getValueAt(0, 5));
          assertEquals("Check study", table.getValueAt(1, 5));
          assertEquals("High sensitivity", table.getValueAt(2, 6));
          assertEquals("Available", table.getValueAt(3, 5));
          assertEquals(0, previews.get());
          assertTrue(queue.view().entries().isEmpty());
          button("Preview selected…").doClick(0);
        });
    await(() -> "Kept local".equals(table.getValueAt(0, 5)));
    SwingUtilities.invokeAndWait(
        () -> {
          assertEquals(2, table.getSelectedRow());
          assertTrue(queue.view().entries().isEmpty());
          button("Preview selected…").doClick(0);
        });
    await(() -> "Approved".equals(table.getValueAt(2, 5)));
    SwingUtilities.invokeAndWait(
        () -> {
          assertEquals(2, previews.get());
          assertEquals(1, queue.view().entries().size());
          assertNotNull(queue.active("b"));
          assertFalse(button("Preview selected…").isEnabled());
          panel.close();
        });
    assertEquals(0, calls.get());
  }

  @Test
  void stoppingAfterCurrentRetainsOtherChecksAndCannotGrantApproval() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          panel =
              new AstraBatchPanel(
                  batch,
                  List.of(target("a"), target("b")),
                  STANDARD,
                  queue,
                  (t, s, p, q) -> fail());
          table = find(panel, JTable.class, null);
          table.setValueAt(true, 0, 0);
          table.setValueAt(true, 1, 0);
          button("Prepare locally").doClick(0);
          button("Stop after current").doClick(0);
        });
    await(() -> button("Preview selected…").isEnabled());
    SwingUtilities.invokeAndWait(
        () -> {
          assertTrue((Boolean) table.getValueAt(1, 0));
          assertEquals("Available", table.getValueAt(1, 5));
          assertTrue(button("Prepare locally").isEnabled());
          panel.close();
        });
    assertTrue(queue.view().entries().isEmpty());
    assertEquals(0, calls.get());
  }
}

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
import static org.weasis.dicom.reportcomposer.AstraInboxTest.dicom;

import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.swing.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AstraImportPanelTest {
  @TempDir Path root;
  private final Instant start = Instant.parse("2026-12-01T00:00:00Z");
  private final AtomicReference<Instant> time = new AtomicReference<>(start);
  private AstraInboxMonitor monitor;
  private AstraImportPanel panel;
  private JTable table;
  private final LinkedBlockingQueue<Load> loads = new LinkedBlockingQueue<>();
  private final LinkedBlockingQueue<AstraInbox.View> scans = new LinkedBlockingQueue<>();

  private record Load(AstraInbox.Import staged, Consumer<Boolean> finish) {}

  private static <T extends Component> T find(Container c, Class<T> type, String text) {
    for (Component child : c.getComponents()) {
      if (type.isInstance(child)
          && (text == null || child instanceof JButton b && b.getText().equals(text)))
        return type.cast(child);
      if (child instanceof Container nested) {
        var result = find(nested, type, text);
        if (result != null) return result;
      }
    }
    return null;
  }

  private JButton button(String name) {
    return find(panel, JButton.class, name);
  }

  private void watch(int count) throws Exception {
    var directory = Files.createDirectory(root.resolve("watch"));
    try (var zip = new ZipOutputStream(Files.newOutputStream(directory.resolve("studies.zip")))) {
      for (int i = 1; i <= count; i++) {
        zip.putNextEntry(new ZipEntry("dir/" + i + ".dcm"));
        zip.write(dicom(i, 1, 1, "MRI Lumbar Spine", "SYNTHETIC" + i, i));
        zip.closeEntry();
      }
    }
    monitor = new AstraInboxMonitor(time::get, root);
    SwingUtilities.invokeAndWait(
        () -> {
          monitor.listen(
              () -> {
                if (monitor.root() != null && !monitor.busy()) scans.add(monitor.view());
              });
          monitor.start(directory, true);
        });
    assertEquals(1, scan().waiting());
    time.set(start.plusSeconds(31));
    SwingUtilities.invokeAndWait(monitor::scan);
    assertEquals(count, scan().studies().size());
    SwingUtilities.invokeAndWait(
        () -> {
          var folders = new AstraInboxPanel(monitor, () -> fail());
          assertTrue(find(folders, JButton.class, "Import batch…").isEnabled());
          panel =
              new AstraImportPanel(monitor, (staged, done) -> loads.add(new Load(staged, done)));
          table = find(panel, JTable.class, null);
          assertEquals(count, table.getRowCount());
          assertFalse(button("Import selected").isEnabled());
          assertFalse(button("Prepare imported…").isEnabled());
        });
  }

  private AstraInbox.View scan() throws Exception {
    var result = scans.poll(5, TimeUnit.SECONDS);
    assertNotNull(result);
    return result;
  }

  private Load next() throws Exception {
    var load = loads.poll(5, TimeUnit.SECONDS);
    assertNotNull(load);
    try (var files = Files.list(load.staged().folder())) {
      assertEquals(1, files.count());
    }
    assertEquals(1, load.staged().framesBySop().size());
    return load;
  }

  private void finish(Load load, boolean success) throws Exception {
    SwingUtilities.invokeAndWait(() -> load.finish().accept(success));
    scan();
  }

  @AfterEach
  void close() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          if (panel != null) panel.close();
          if (monitor != null) monitor.stop();
        });
  }

  @Test
  void importsOnlyCheckedStudiesInOrderAndHandsOffOnlyVerifiedVersions() throws Exception {
    watch(4);
    SwingUtilities.invokeAndWait(
        () -> {
          button("Select all ready").doClick(0);
          button("Clear").doClick(0);
          assertFalse(button("Import selected").isEnabled());
          button("Select all ready").doClick(0);
          table.setValueAt(false, 3, 0);
          button("Import selected").doClick(0);
          assertFalse(button("Import selected").isEnabled());
          assertFalse(table.isCellEditable(1, 0));
        });
    var first = next();
    assertTrue(loads.isEmpty());
    finish(first, true);
    var failed = next();
    assertNotEquals(first.staged().study().hash(), failed.staged().study().hash());
    SwingUtilities.invokeAndWait(
        () -> {
          assertFalse(button("Prepare imported…").isEnabled());
          first.finish().accept(true); // A stale callback cannot advance this load.
          assertTrue(monitor.busy());
        });
    finish(failed, false);
    var last = next();
    finish(last, true);
    SwingUtilities.invokeAndWait(
        () -> {
          assertEquals("Verified", table.getValueAt(0, 5));
          assertEquals("Check import", table.getValueAt(1, 5));
          assertEquals("Verified", table.getValueAt(2, 5));
          assertEquals("Ready to import", table.getValueAt(3, 5));
          assertEquals(
              List.of(first.staged().study(), last.staged().study()), panel.verifiedStudies());
          assertFalse(table.isCellEditable(0, 0));
          assertTrue(table.isCellEditable(1, 0));
          assertTrue(button("Prepare imported…").isEnabled());
          assertTrue(loads.isEmpty());
          assertEquals(2, monitor.ready());
          var s = first.staged().study();
          String key = "1.2.3." + s.frames();
          var match =
              new AstraBatch.Target(key, s.exam(), s.version(), (int) s.frames(), () -> fail());
          var unrelated =
              new AstraBatch.Target("other", s.exam(), s.version(), (int) s.frames(), () -> fail());
          var wrongVersion =
              new AstraBatch.Target(key, s.exam(), "other", (int) s.frames(), () -> fail());
          var wrongFrames = new AstraBatch.Target(key, s.exam(), s.version(), 99, () -> fail());
          assertEquals(
              List.of(match),
              AstraBatch.importedTargets(
                  List.of(unrelated, wrongVersion, match, wrongFrames), panel.verifiedStudies()));
        });
  }

  @Test
  void stopAfterCurrentLeavesOtherChoicesAndClosingDoesNotStartAnotherLoad() throws Exception {
    watch(3);
    SwingUtilities.invokeAndWait(
        () -> {
          button("Select all ready").doClick(0);
          button("Import selected").doClick(0);
        });
    var first = next();
    SwingUtilities.invokeAndWait(() -> button("Stop after current").doClick(0));
    finish(first, true);
    SwingUtilities.invokeAndWait(
        () -> {
          assertTrue(loads.isEmpty());
          assertTrue((Boolean) table.getValueAt(1, 0));
          assertTrue((Boolean) table.getValueAt(2, 0));
          assertTrue(button("Import selected").isEnabled());
          button("Import selected").doClick(0);
        });
    var second = next();
    SwingUtilities.invokeAndWait(panel::close);
    finish(second, true);
    SwingUtilities.invokeAndWait(
        () -> {
          assertFalse(monitor.busy());
          assertEquals(1, monitor.ready());
          assertTrue(loads.isEmpty());
        });
  }

  @Test
  void changedDeliveryDuringLoadBlocksItsHandoffAndRemainingSelections() throws Exception {
    watch(2);
    SwingUtilities.invokeAndWait(
        () -> {
          button("Select all ready").doClick(0);
          button("Import selected").doClick(0);
        });
    var first = next();
    Files.write(root.resolve("watch/new.dcm"), dicom(3, 1, 1, "MRI Lumbar Spine", "SYNTHETIC3", 1));
    finish(first, true);
    SwingUtilities.invokeAndWait(
        () -> {
          assertTrue(panel.verifiedStudies().isEmpty());
          assertEquals("Source changed", table.getValueAt(0, 5));
          assertEquals("Source changed", table.getValueAt(1, 5));
          assertFalse(button("Prepare imported…").isEnabled());
          assertFalse(monitor.busy());
          assertTrue(loads.isEmpty());
        });
    time.set(start.plusSeconds(70));
    SwingUtilities.invokeAndWait(monitor::scan);
    assertEquals(3, scan().studies().size());
    SwingUtilities.invokeAndWait(
        () -> {
          assertEquals(2, table.getRowCount());
          assertTrue(panel.verifiedStudies().isEmpty());
          assertFalse(button("Prepare imported…").isEnabled());
          assertTrue(loads.isEmpty());
        });
  }

  @Test
  void stoppingMonitorInvalidatesPendingCallbacksAndDoesNotReviveTheBatch() throws Exception {
    watch(2);
    SwingUtilities.invokeAndWait(
        () -> {
          button("Select all ready").doClick(0);
          button("Import selected").doClick(0);
        });
    var first = next();
    SwingUtilities.invokeAndWait(
        () -> {
          monitor.stop();
          first.finish().accept(true);
          assertFalse(monitor.busy());
          assertTrue(panel.verifiedStudies().isEmpty());
          assertFalse(button("Import selected").isEnabled());
          assertFalse(button("Prepare imported…").isEnabled());
          assertTrue(loads.isEmpty());
        });
  }
}

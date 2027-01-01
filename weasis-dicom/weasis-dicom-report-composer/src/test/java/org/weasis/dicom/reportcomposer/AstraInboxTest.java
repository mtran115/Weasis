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
import static org.weasis.dicom.reportcomposer.AstraInbox.State.*;
import static org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.swing.SwingUtilities;
import org.dcm4che3.data.Attributes;
import org.dcm4che3.data.Tag;
import org.dcm4che3.data.UID;
import org.dcm4che3.data.VR;
import org.dcm4che3.io.DicomOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AstraInboxTest {
  @TempDir Path root;
  Path watch;
  AstraInbox inbox;
  final Instant start = Instant.parse("2026-01-01T00:00:00Z");

  @BeforeEach
  void setup() throws IOException {
    watch = Files.createDirectory(root.resolve("downloads"));
    inbox = new AstraInbox(watch, true);
  }

  static byte[] dicom(int study, int series, int instance, String title, String patient, int frames)
      throws IOException {
    var a = new Attributes();
    a.setString(Tag.Modality, VR.CS, study == 0 ? "CT" : "MR");
    a.setString(Tag.PatientID, VR.LO, patient);
    a.setString(Tag.StudyDescription, VR.LO, title);
    a.setString(Tag.BodyPartExamined, VR.CS, "LSPINE");
    a.setString(Tag.StudyInstanceUID, VR.UI, "1.2.3." + study);
    a.setString(Tag.SeriesInstanceUID, VR.UI, "1.2.3." + study + "." + series);
    a.setString(Tag.SOPInstanceUID, VR.UI, "1.2.3." + study + "." + series + "." + instance);
    a.setString(
        Tag.SOPClassUID,
        VR.UI,
        study == 0
            ? UID.CTImageStorage
            : frames == 1 ? UID.MRImageStorage : UID.EnhancedMRImageStorage);
    a.setInt(Tag.NumberOfFrames, VR.IS, frames);
    a.setInt(Tag.Rows, VR.US, 2);
    a.setInt(Tag.Columns, VR.US, 2);
    a.setInt(Tag.BitsAllocated, VR.US, 16);
    a.setBytes(Tag.PixelData, VR.OW, new byte[8 * frames]);
    var out = new ByteArrayOutputStream();
    try (var dcm = new DicomOutputStream(out, UID.ExplicitVRLittleEndian)) {
      dcm.writeDataset(a.createFileMetaInformation(UID.ExplicitVRLittleEndian), a);
    }
    return out.toByteArray();
  }

  private static byte[] image(int n) throws IOException {
    return dicom(1, 1, n, "MRI Lumbar Spine", "PRIVATE", 1);
  }

  private Path zip(String file, Map<String, byte[]> contents) throws IOException {
    Path dest = watch.resolve(file);
    try (var zip = new ZipOutputStream(Files.newOutputStream(dest))) {
      for (var e : contents.entrySet()) {
        zip.putNextEntry(new ZipEntry(e.getKey()));
        zip.write(e.getValue());
        zip.closeEntry();
      }
    }
    return dest;
  }

  private AstraInbox.View poll(long seconds) throws IOException {
    return inbox.scan(start.plusSeconds(seconds));
  }

  @Test
  void newOnlyHandlesChangingFilesAndPartialRenamesWithoutBackfill() throws Exception {
    inbox = new AstraInbox(watch, false);
    Files.write(watch.resolve("old.dcm"), image(1));
    assertTrue(poll(0).studies().isEmpty());
    var temp = Files.write(watch.resolve("source.zip.part"), new byte[] {1});
    var source = Files.write(watch.resolve("one.dcm"), new byte[] {1});
    assertEquals(2, poll(1).waiting());
    Files.write(source, image(2));
    assertEquals(2, poll(29).waiting());
    assertTrue(poll(58).studies().isEmpty());
    assertEquals(WAITING, poll(59).studies().getFirst().state());
    Files.delete(temp);
    var row = poll(61).studies().getFirst();
    assertEquals(1, row.frames());
    assertEquals(READY, row.state());
    assertEquals(LUMBAR_SPINE, row.exam());
    assertFalse(row.toString().contains("PRIVATE"));
    assertFalse(row.toString().contains("1.2.3."));
  }

  @Test
  void mixedZipAndLooseCopiesStageOnlySelectedInstancesAndKeepSource() throws Exception {
    var loose = Files.createDirectories(watch.resolve("nested/images")).resolve("001");
    Files.write(loose, image(1));
    var path =
        zip(
            "bundle.ZIP",
            Map.of(
                "nested/a.dcm",
                image(1),
                "nested/b.IMA",
                image(2),
                "second/3",
                dicom(2, 1, 1, "MR Shoulder", "OTHER", 4),
                "another.dcm",
                dicom(0, 1, 1, "CT", "OTHER", 1),
                "README.txt",
                new byte[] {5}));
    var original = Files.readAllBytes(path);
    poll(0);
    var rows = poll(30).studies();
    assertEquals(2, rows.size());
    var one = rows.stream().filter(s -> s.exam() == LUMBAR_SPINE).findFirst().orElseThrow();
    assertEquals(1, one.series());
    assertEquals(2, one.frames());
    var two = rows.stream().filter(s -> s.exam() == SHOULDER).findFirst().orElseThrow();
    assertEquals(4, two.frames());
    var selection = inbox.stage(two, root, start.plusSeconds(32));
    assertEquals(watch, selection.origin());
    assertEquals(List.of(4), List.copyOf(selection.framesBySop().values()));
    try (var staged = Files.list(selection.folder())) {
      assertEquals(List.of("1.dcm"), staged.map(p -> p.getFileName().toString()).toList());
    }
    assertEquals(
        two.hash(),
        AstraInboxFiles.inspect(selection.folder().resolve("1.dcm")).getFirst().study());
    assertArrayEquals(original, Files.readAllBytes(path));
    assertArrayEquals(image(1), Files.readAllBytes(loose));
  }

  @Test
  void lateSeriesAndRemovalChangeReadinessWithoutReimportingIdenticalCopies() throws Exception {
    Files.write(watch.resolve("1.dcm"), image(1));
    poll(0);
    var one = poll(30).studies().getFirst();
    inbox.imported(one);
    zip("copy.zip", Map.of("img", image(1)));
    poll(32);
    assertEquals(IMPORTED, poll(62).studies().getFirst().state());
    var late =
        Files.write(watch.resolve("late.dcm"), dicom(1, 2, 4, "MRI Lumbar Spine", "PRIVATE", 1));
    assertEquals(WAITING, poll(65).studies().getFirst().state());
    var next = poll(95).studies().getFirst();
    assertEquals(UPDATED, next.state());
    assertEquals(2, next.series());
    Files.delete(late);
    assertThrows(IOException.class, () -> inbox.stage(next, root, start.plusSeconds(96)));
    assertEquals(INCOMPLETE, poll(126).studies().getFirst().state());
  }

  @Test
  void conflictsAndMalformedArchivesCannotStage() throws Exception {
    Files.write(watch.resolve("1.dcm"), image(1));
    Files.write(watch.resolve("2.dcm"), dicom(1, 1, 1, "MRI Lumbar Spine", "DIFFERENT", 1));
    Files.write(watch.resolve("partial.zip"), new byte[] {1, 2, 3});
    zip("escape.zip", Map.of("../escape.dcm", image(3)));
    zip("nested.zip", Map.of("other.zip", image(4)));
    Files.write(watch.resolve("truncated.dcm"), Arrays.copyOf(image(5), image(5).length - 4));
    poll(0);
    var result = poll(31);
    assertEquals(4, result.unreadable());
    assertEquals(CONFLICT, result.studies().getFirst().state());
    assertThrows(
        IOException.class,
        () -> inbox.stage(result.studies().getFirst(), root, start.plusSeconds(45)));
    assertFalse(Files.exists(root.resolve("escape.dcm")));
  }

  @Test
  void failedStagingRechecksItsOwnDeliveryWhileIndependentStudiesRemainReady() throws Exception {
    var first = Files.createDirectory(watch.resolve("first")).resolve("1.dcm");
    Files.write(first, image(1));
    var stamp = Files.getLastModifiedTime(first);
    var second = Files.createDirectory(watch.resolve("second")).resolve("2.dcm");
    Files.write(second, dicom(2, 1, 1, "MRI Shoulder", "OTHER", 1));
    poll(0);
    var ready = poll(31).studies();
    var selected =
        ready.stream()
            .filter(s -> s.hash().equals(AiReports.hash("1.2.3.1")))
            .findFirst()
            .orElseThrow();
    var other = ready.stream().filter(s -> !s.equals(selected)).findFirst().orElseThrow();
    Files.write(first, image(2));
    Files.setLastModifiedTime(first, stamp);
    assertThrows(IOException.class, () -> inbox.stage(selected, root, start.plusSeconds(32)));
    var after = poll(33);
    assertEquals(1, after.waiting());
    assertEquals(List.of(other), after.studies());
    assertEquals(other, inbox.stage(other, root, start.plusSeconds(34)).study());
  }

  @Test
  void changesEvenWithIdenticalSizeAndTimestampCannotSubstituteAnotherStudy() throws Exception {
    Path file = Files.write(watch.resolve("1.dcm"), image(1));
    var stamp = Files.getLastModifiedTime(file);
    poll(0);
    var approved = poll(30).studies().getFirst();
    Files.write(file, image(2));
    Files.setLastModifiedTime(file, stamp);
    assertThrows(IOException.class, () -> inbox.stage(approved, root, start.plusSeconds(31)));
    try (var children = Files.list(root)) {
      assertEquals(1, children.count());
    }
  }

  @Test
  void skipsReportsSymlinksAndUnsupportedModalitiesAndInfersFallbackTemplate() throws Exception {
    Files.write(Files.createDirectory(watch.resolve("r")).resolve("old.dcm"), image(3));
    Files.write(watch.resolve("REPORT_TEXT.docx"), image(4));
    Files.write(watch.resolve("ct.dcm"), dicom(0, 1, 1, "CT", "PRIVATE", 1));
    Files.createSymbolicLink(
        watch.resolve("shortcut.dcm"), Files.write(root.resolve("other.dcm"), image(5)));
    Files.write(watch.resolve("unknown.dcm"), dicom(1, 1, 7, "", "PRIVATE", 1));
    poll(0);
    var study = poll(30).studies().getFirst();
    assertEquals(1, study.frames());
    assertEquals(LUMBAR_SPINE, study.exam());
  }

  @Test
  void monitoringIsOptInAndStopsWithoutOpeningAnything() throws Exception {
    var monitor = new AstraInboxMonitor();
    var scanned = new CountDownLatch(1);
    Files.write(watch.resolve("source.dcm"), image(1));
    SwingUtilities.invokeAndWait(
        () -> {
          assertNull(monitor.root());
          new AstraInboxPanel(monitor, () -> fail());
          monitor.listen(
              () -> {
                if (!monitor.busy() && monitor.view().waiting() == 1) scanned.countDown();
              });
          monitor.start(watch, true);
        });
    try {
      assertTrue(scanned.await(5, TimeUnit.SECONDS));
    } finally {
      SwingUtilities.invokeAndWait(monitor::stop);
    }
    assertNull(monitor.root());
    assertTrue(monitor.view().studies().isEmpty());
  }

  @Test
  void sharedPanelAndSelectedImportStayLocalAndWaitForVerification() throws Exception {
    var time = new java.util.concurrent.atomic.AtomicReference<>(start);
    var service = new AstraInboxMonitor(time::get, root);
    var results = new java.util.concurrent.LinkedBlockingQueue<AstraInbox.View>();
    var callback =
        new java.util.concurrent.CompletableFuture<java.util.function.Consumer<Boolean>>();
    zip("study.zip", Map.of("series/1", image(1), "series/2", image(2)));
    SwingUtilities.invokeAndWait(
        () -> {
          assertEquals(0, AstraInboxMonitor.SHARED.ready());
          new AstraInboxPanel(AstraInboxMonitor.SHARED, () -> fail());
          service.listen(
              () -> {
                if (!service.busy() && service.root() != null) results.offer(service.view());
              });
          service.start(watch, true);
        });
    try {
      assertEquals(1, results.poll(5, TimeUnit.SECONDS).waiting());
      time.set(start.plusSeconds(31));
      SwingUtilities.invokeAndWait(service::scan);
      var one = results.poll(5, TimeUnit.SECONDS).studies().getFirst();
      SwingUtilities.invokeAndWait(
          () ->
              service.open(
                  one,
                  (staged, done) -> {
                    if (staged.framesBySop().size() == 2 && staged.study().equals(one))
                      callback.complete(done);
                  }));
      var done = callback.get(5, TimeUnit.SECONDS);
      SwingUtilities.invokeAndWait(
          () -> {
            assertTrue(service.needsCheck("1.2.3.1"));
            assertFalse(service.needsCheck("unrelated"));
            assertNull(service.batchVersion("1.2.3.1"));
            assertEquals("", service.batchVersion("unrelated"));
            done.accept(true);
          });
      assertEquals(IMPORTED, results.poll(5, TimeUnit.SECONDS).studies().getFirst().state());
      SwingUtilities.invokeAndWait(
          () -> {
            assertFalse(service.needsCheck("1.2.3.1"));
            assertEquals(one.version(), service.importedVersion("1.2.3.1"));
            assertEquals(one.version(), service.batchVersion("1.2.3.1"));
            assertEquals("", service.importedVersion("unrelated"));
            service.open(one, (staged, finish) -> fail("must not import a stale row"));
            assertFalse(service.busy());
          });
      Files.write(watch.resolve("new.dcm"), image(3));
      time.set(start.plusSeconds(45));
      SwingUtilities.invokeAndWait(service::scan);
      assertEquals(WAITING, results.poll(5, TimeUnit.SECONDS).studies().getFirst().state());
      SwingUtilities.invokeAndWait(
          () -> {
            assertTrue(service.needsCheck("1.2.3.1"));
            assertEquals("", service.importedVersion("1.2.3.1"));
            assertFalse(service.missing(one.hash()));
            assertNull(service.batchVersion("1.2.3.1"));
          });
    } finally {
      SwingUtilities.invokeAndWait(service::stop);
    }
  }

  @Test
  void unrelatedDownloadsDoNotBlockOtherFoldersButSiblingSeriesSettleTogether() throws Exception {
    var a = Files.createDirectories(watch.resolve("first/series1"));
    Files.write(a.resolve("1.dcm"), image(1));
    poll(0);
    assertTrue(poll(30).studies().getFirst().available());
    var b = Files.createDirectories(watch.resolve("second/series1"));
    Files.write(b.resolve("2.dcm"), dicom(2, 1, 1, "MR Shoulder", "OTHER", 1));
    assertTrue(poll(31).studies().getFirst().available());
    var c = Files.createDirectories(watch.resolve("first/series2"));
    Files.write(c.resolve("3.dcm.part"), image(2));
    assertEquals(WAITING, poll(32).studies().getFirst().state());
    var rows = poll(62).studies();
    assertEquals(2, rows.size());
    assertEquals(
        List.of(SHOULDER),
        rows.stream().filter(AstraInbox.Study::available).map(AstraInbox.Study::exam).toList());
  }
}

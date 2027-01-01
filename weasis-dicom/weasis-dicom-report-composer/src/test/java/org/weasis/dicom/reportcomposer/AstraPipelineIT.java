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
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.Container;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JButton;
import javax.swing.SwingUtilities;
import org.dcm4che3.data.Attributes;
import org.dcm4che3.data.Tag;
import org.dcm4che3.data.UID;
import org.dcm4che3.data.VR;
import org.dcm4che3.io.DicomOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.weasis.dicom.codec.DicomSeries;
import org.weasis.dicom.codec.utils.PatientComparator;
import org.weasis.dicom.explorer.DicomModel;
import org.weasis.dicom.explorer.HangingProtocols.OpeningViewer;
import org.weasis.dicom.explorer.LoadLocalDicom;
import org.weasis.dicom.explorer.PluginOpeningStrategy;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;
import org.weasis.dicom.viewer2d.View2d;

/**
 * Opt-in native integration. Real DICOM import, OpenCV rendering, queue and evidence resolution.
 * The viewer shell and preferences are stand-ins. All HTTP traffic terminates on loopback.
 */
class AstraPipelineIT {
  @TempDir Path root;
  private static final String UID_ROOT = "1.2.826.0.1.3680043.10.999.";
  private final List<String> requests = new ArrayList<>();

  private static void write(Path file, String uid, int n, String exam) throws IOException {
    var a = new Attributes();
    a.setString(Tag.PatientID, VR.LO, "TEST" + uid);
    a.setString(Tag.PatientName, VR.PN, "SYNTHETIC^TEST");
    a.setString(Tag.StudyInstanceUID, VR.UI, uid);
    a.setString(Tag.StudyDescription, VR.LO, exam);
    a.setString(Tag.Modality, VR.CS, "MR");
    a.setString(Tag.SeriesInstanceUID, VR.UI, uid + ".1");
    a.setString(Tag.SeriesDescription, VR.LO, "T2 TSE");
    a.setString(Tag.SOPClassUID, VR.UI, UID.MRImageStorage);
    a.setString(Tag.SOPInstanceUID, VR.UI, uid + ".1." + n);
    a.setString(Tag.FrameOfReferenceUID, VR.UI, uid + ".2");
    a.setInt(Tag.SeriesNumber, VR.IS, 1);
    a.setInt(Tag.InstanceNumber, VR.IS, n);
    a.setInt(Tag.Rows, VR.US, 128);
    a.setInt(Tag.Columns, VR.US, 128);
    a.setDouble(Tag.ImageOrientationPatient, VR.DS, 1, 0, 0, 0, 1, 0);
    a.setDouble(Tag.ImagePositionPatient, VR.DS, 0, 0, 2 * n);
    a.setDouble(Tag.PixelSpacing, VR.DS, 1, 1);
    a.setString(Tag.PhotometricInterpretation, VR.CS, "MONOCHROME2");
    a.setInt(Tag.SamplesPerPixel, VR.US, 1);
    a.setInt(Tag.PixelRepresentation, VR.US, 0);
    a.setInt(Tag.BitsAllocated, VR.US, 16);
    a.setInt(Tag.BitsStored, VR.US, 12);
    a.setInt(Tag.HighBit, VR.US, 11);
    var data = new byte[128 * 128 * 2];
    for (int i = 0; i < data.length; i += 2)
      data[i] = (byte) (i / 2 + n * (uid.endsWith(".1") ? 1 : 17));
    a.setBytes(Tag.PixelData, VR.OW, data);
    try (var out = new DicomOutputStream(file.toFile())) {
      out.writeDataset(a.createFileMetaInformation(UID.ExplicitVRLittleEndian), a);
    }
  }

  private static final class Importer extends LoadLocalDicom {
    Importer(AstraInbox.Import staged, DicomModel model) {
      super(
          new File[] {staged.folder().toFile()},
          true,
          model,
          new PluginOpeningStrategy(OpeningViewer.NONE, false),
          false);
      setImportDirectory(staged.origin());
    }

    void load() throws Exception {
      assertTrue(doInBackground());
      assertEquals(0, errors.get());
      assertEquals(0, unsupported.get());
    }
  }

  private double respond(AstraStudy study, String ignored)
      throws IOException, InterruptedException {
    var draft = new ObjectMapper().createObjectNode().put("impression", "Synthetic");
    draft.putArray("limitations");
    var main = AstraReviewTest.finding("Site A", "Synthetic observation A.");
    main.withArray("image_ids").add("S1-03");
    var extra = AstraReviewTest.finding("Site B", "Synthetic observation B.");
    if (study.mode() == AstraRead.Mode.SENSITIVE) {
      main.put("review_group", "main");
      extra.put("review_group", "also_check");
    }
    draft.putArray("findings").add(main).add(extra);
    draft.putArray("key_images").add(AstraEvidenceTest.target(1, "S1-02"));
    var body = AstraReadTest.respond(study, "completed", draft.toString());
    assertFalse(body.path("store").asBoolean(true));
    assertEquals(9, body.at("/input/0/content").size());
    assertFalse(body.toString().contains(UID_ROOT));
    assertFalse(body.toString().contains("SYNTHETIC^TEST"));
    assertFalse(body.toString().contains(root.toString()));
    requests.add(body.at("/input/0/content/0/text").asText());
    return AstraRead.cost(10000, 1000);
  }

  private record Loaded(AstraBatch.Target target, DicomContextReader.Selection anchor) {}

  @Test
  void outOfOrderReadsKeepEvidenceWithTheRightStudyAndInvalidateChangedDownloads()
      throws Exception {
    System.loadLibrary(org.opencv.core.Core.NATIVE_LIBRARY_NAME);
    var watch = Files.createDirectory(root.resolve("inbox"));
    for (int i = 1; i <= 4; i++) {
      write(watch.resolve("shoulder" + i + ".dcm"), UID_ROOT + "1", i, "MRI SHOULDER");
      write(watch.resolve("knee" + i + ".dcm"), UID_ROOT + "2", i, "MRI KNEE");
    }
    var inbox = new AstraInbox(watch, true);
    var now = Instant.now();
    assertEquals(8, inbox.scan(now).waiting());
    now = now.plusSeconds(31);
    var rows = inbox.scan(now).studies();
    assertEquals(2, rows.size());
    var model =
        new DicomModel() {
          @Override
          public void buildThumbnail(DicomSeries series) {
            /* No desktop in this test. */
          }
        };
    var packets = root.resolve("packets");
    var jobs = new ArrayDeque<Runnable>();
    try (var queue =
        new AstraQueue(
            packets, Clock.systemUTC(), jobs::add, () -> Optional.of("synthetic"), this::respond)) {
      var loaded = new ArrayList<Loaded>();
      for (var row : rows) {
        var staged = inbox.stage(row, root, now);
        String key =
            row.hash().equals(AiReports.hash(UID_ROOT + "1")) ? UID_ROOT + "1" : UID_ROOT + "2";
        assertEquals(AiReports.hash(key), row.hash());
        assertEquals(key.endsWith(".1") ? ExamTemplate.SHOULDER : ExamTemplate.KNEE, row.exam());
        // Only the desktop preference lookup needs a substitute for patient grouping.
        try (var patients =
            mockConstruction(
                PatientComparator.class,
                (pc, c) -> when(pc.buildPatientPseudoUID()).thenReturn("TEST" + key))) {
          new Importer(staged, model).load();
        }
        assertTrue(ReportComposerTool.matchesInboxStudy(model, staged));
        inbox.imported(row);
        var series = SequenceStepper.imageSeries(model, model.getStudyNode(key)).getFirst();
        var canvas = mock(View2d.class);
        when(canvas.getSeries()).thenReturn(series);
        var context = new CaseContext(key, "", "", "", "", "", row.exam().toString());
        var source = AiPacketSources.research(series, row.exam()).orElseThrow();
        var anchor =
            new DicomContextReader.Selection(
                context, source.series().getFirst().slices().getFirst().reference(), canvas);
        var target =
            new AstraBatch.Target(
                key,
                row.exam(),
                row.version(),
                4,
                () -> AiPacketSources.research(series, row.exam()).orElseThrow());
        loaded.add(new Loaded(target, anchor));
      }
      var verified = inbox.scan(now);
      assertTrue(verified.studies().stream().allMatch(s -> s.state() == AstraInbox.State.IMPORTED));
      var targets =
          AstraBatch.importedTargets(
              loaded.stream().map(Loaded::target).toList(), verified.studies());
      assertEquals(2, targets.size());
      var batch = new AstraBatch(packets, new AstraImageHistory(root.resolve("history")), queue);
      var first = batch.prepare(targets.getFirst(), AstraRead.Mode.STANDARD);
      var last = batch.prepare(targets.getLast(), AstraRead.Mode.SENSITIVE);
      assertTrue(jobs.isEmpty());
      assertFalse(batch.review(first, batch.open(first), (t, s, prior, q) -> false));
      assertTrue(queue.view().entries().isEmpty());
      for (var packet : List.of(first, last)) {
        var preview = batch.open(packet);
        assertEquals(4, preview.bindings().size());
        assertTrue(batch.review(packet, preview, (t, s, prior, q) -> true));
      }
      assertEquals(2, jobs.size());
      jobs.removeLast().run();
      jobs.removeFirst().run();
      assertEquals(2, requests.size());
      assertTrue(requests.getFirst().startsWith(last.target().exam().toString()));
      assertTrue(requests.getLast().startsWith(first.target().exam().toString()));
      var worklist = AstraWorklist.rows(verified, queue.view(), h -> false);
      assertEquals(2, worklist.stream().filter(AstraWorklist.Row::ready).count());
      verifyReview(queue, packets, loaded.getFirst(), loaded.getLast(), false);
      verifyReview(queue, packets, loaded.getLast(), loaded.getFirst(), true);

      // A fifth shoulder slice arrives while the four-slice study is still loaded.
      write(watch.resolve("shoulder5.dcm"), UID_ROOT + "1", 5, "MRI SHOULDER");
      var settling = inbox.scan(now.plusSeconds(1));
      assertEquals(1, settling.waiting());
      assertFalse(
          AstraWorklist.rows(settling, queue.view(), h -> false).stream()
              .anyMatch(r -> r.hash().equals(AiReports.hash(UID_ROOT + "1")) && r.ready()));
      var changed = AstraWorklist.rows(inbox.scan(now.plusSeconds(32)), queue.view(), h -> false);
      var shoulder =
          changed.stream()
              .filter(r -> r.hash().equals(AiReports.hash(UID_ROOT + "1")))
              .findFirst()
              .orElseThrow();
      assertEquals(AstraInbox.State.UPDATED, shoulder.local().state());
      assertTrue(shoulder.priorVersion(shoulder.latest()));
      assertFalse(shoulder.ready());
      var revised = inbox.stage(shoulder.local(), root, now.plusSeconds(32));
      assertFalse(ReportComposerTool.matchesInboxStudy(model, revised));
      assertEquals(
          AiReports.hash(UID_ROOT + "2"), AstraWorklist.next(changed, "", h -> true).hash());
      assertTrue(jobs.isEmpty());
      assertEquals(2, requests.size());
    } finally {
      model.dispose();
    }
  }

  private void verifyReview(
      AstraQueue queue, Path packets, Loaded active, Loaded alternate, boolean sensitive)
      throws Exception {
    var target = active.target();
    var anchor = active.anchor();
    var otherTarget = alternate.target();
    var other = alternate.anchor();
    var reports = AiReports.forStudy(packets, target.key());
    assertEquals(1, reports.size());
    var read =
        AstraReview.load(
            target.key(), reports.getFirst(), new ReportInstructionHistory(root.resolve("local")));
    assertTrue(read.stillCurrent(packets, target.key(), target.exam()));
    assertFalse(read.stillCurrent(packets, other.context().studyInstanceUid(), target.exam()));
    assertTrue(
        queue.matchesInventory(read, AstraStudy.inventory(target.fromWorker()), target.version()));
    assertFalse(
        queue.matchesInventory(
            read, AstraStudy.inventory(otherTarget.fromWorker()), target.version()));
    var draft = new ReportDraft(anchor.context()).snapshot();
    assertTrue(read.preview(draft).addition().isEmpty());
    assertEquals(2, read.items().size());
    var accepted = read.items().getFirst();
    var rejected = read.items().getLast();
    assertEquals(sensitive, rejected.source.alsoCheck());
    var citation = accepted.source.citations().getFirst();
    assertNull(AstraNavigation.resolve(other, read, citation));
    var frame = AstraNavigation.resolve(anchor, read, citation);
    assertNotNull(frame);
    assertEquals(target.key() + ".1", frame.reference().seriesInstanceUid());
    accepted.decide(AstraReview.Decision.ACCEPTED);
    rejected.decide(AstraReview.Decision.REJECTED);
    var proposal = citation.proposal();
    assertNotNull(proposal);
    keepFromGallery(read, new AstraNavigation(r -> anchor));
    assertSame(accepted, proposal.owner);
    var merge = read.preview(draft);
    assertEquals(accepted.wording(), merge.addition());
    assertEquals(1, merge.images().size());
    assertThrows(
        IllegalArgumentException.class,
        () -> read.preview(new ReportDraft(other.context()).snapshot()));
    var captures = new AstraNavigation(r -> anchor).captures(read);
    assertEquals(1, captures.size());
    assertEquals(
        frame.reference().sopInstanceUid(), captures.getFirst().reference().sopInstanceUid());
    assertEquals(1, captures.getFirst().arrows().size());
    assertThrows(IOException.class, () -> new AstraNavigation(r -> other).captures(read));
    var feedback =
        new ReportInstructionHistory(root.resolve(target.exam().name()).resolve("history"))
            .feedback();
    var session = feedback.new Session(read, () -> fail("Replacement feedback write failed"));
    var otherCitation = accepted.source.citations().get(1);
    var different = AstraNavigation.resolve(anchor, read, otherCitation);
    assertNotNull(different);
    assertNotEquals(frame.reference().sopInstanceUid(), different.reference().sopInstanceUid());
    assertFalse(
        read.replace(proposal, accepted, rejected.source.citations().getFirst(), List.of()));
    assertTrue(read.replace(proposal, accepted, otherCitation, List.of()));
    session.changed();
    var view = feedback.summary().get(10, TimeUnit.SECONDS).reads().getFirst().images().get(0);
    assertEquals("Replaced", view.action());
    assertNotEquals(view.proposed(), view.selected());
    assertTrue(view.arrows().isEmpty());
    assertNull(read.displayed(citation));
    assertSame(proposal, read.displayed(otherCitation));
    assertEquals(otherCitation.id(), read.preview(draft).images().getFirst().id());
    var saved = new ObjectMapper().createObjectNode();
    read.save(saved);
    var restored =
        AstraReview.load(
            target.key(), reports.getFirst(), new ReportInstructionHistory(root.resolve("local")));
    restored.restore(saved);
    var replacement = new AstraNavigation(r -> anchor).captures(restored).getFirst();
    assertEquals(different.reference().sopInstanceUid(), replacement.reference().sopInstanceUid());
    assertTrue(replacement.arrows().isEmpty());
    saved
        .withObjectProperty(read.version())
        .withObjectProperty(proposal.target.id())
        .put("replacement", "S9-99");
    var invalid =
        AstraReview.load(
            target.key(), reports.getFirst(), new ReportInstructionHistory(root.resolve("local")));
    invalid.restore(saved);
    assertTrue(invalid.kept().isEmpty());
  }

  private static void keepFromGallery(AstraReview read, AstraNavigation navigation)
      throws Exception {
    var ready = new CountDownLatch(1);
    var gallery = new AtomicReference<AstraGallery>();
    SwingUtilities.invokeAndWait(
        () -> {
          var panel =
              new AstraGallery(
                  read,
                  navigation,
                  () -> read.items().getFirst(),
                  p -> fail("Loading the gallery must not navigate"),
                  p -> {});
          gallery.set(panel);
          var keep = keepButton(panel);
          assertNotNull(keep);
          assertFalse(keep.isEnabled());
          keep.addPropertyChangeListener("enabled", e -> ready.countDown());
          panel.start();
        });
    try {
      assertTrue(ready.await(10, TimeUnit.SECONDS));
      SwingUtilities.invokeAndWait(() -> keepButton(gallery.get()).doClick(0));
    } finally {
      SwingUtilities.invokeAndWait(gallery.get()::close);
    }
  }

  private static JButton keepButton(Container root) {
    for (var child : root.getComponents()) {
      if (child instanceof JButton button && "Keep".equals(button.getText())) return button;
      if (child instanceof Container nested) {
        var result = keepButton(nested);
        if (result != null) return result;
      }
    }
    return null;
  }
}

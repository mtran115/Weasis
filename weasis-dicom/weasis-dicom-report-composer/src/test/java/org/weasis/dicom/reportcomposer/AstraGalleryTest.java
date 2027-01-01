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

import java.awt.Color;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.swing.JButton;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.weasis.dicom.codec.DicomImageElement;
import org.weasis.dicom.codec.DicomSeries;
import org.weasis.dicom.reportcomposer.AstraReview.Citation;
import org.weasis.dicom.reportcomposer.AstraReview.Decision;
import org.weasis.dicom.reportcomposer.AstraReview.Item;
import org.weasis.dicom.reportcomposer.AstraReview.Observation;
import org.weasis.dicom.reportcomposer.AstraReview.Proposal;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

class AstraGalleryTest {
  private final AstraNavigation nav = mock(AstraNavigation.class);
  private final List<Proposal> proposals = new ArrayList<>();
  private final List<Item> items = new ArrayList<>();
  private final List<JButton> previews = new ArrayList<>();
  private final List<JButton> keeps = new ArrayList<>();
  private final List<JButton> edits = new ArrayList<>();
  private final List<JButton> rejects = new ArrayList<>();
  private AstraGallery gallery;
  private Proposal opened;
  private Item selected;
  private int changes;

  private void create(boolean failLast) throws Exception {
    var frame =
        new AstraNavigation.Frame(mock(DicomSeries.class), mock(DicomImageElement.class), null);
    when(nav.galleryFrames(any(), any()))
        .thenAnswer(
            call -> {
              assertTrue(SwingUtilities.isEventDispatchThread());
              var frames = new java.util.HashMap<Citation, AstraNavigation.Frame>();
              for (var c : call.<List<Citation>>getArgument(1)) frames.put(c, frame);
              return frames;
            });
    when(nav.verified(any(), any(), any()))
        .thenAnswer(
            call -> {
              assertFalse(SwingUtilities.isEventDispatchThread());
              var citation = call.<Citation>getArgument(1);
              if (failLast && citation.id().equals("S4-08"))
                throw new IOException("Changed source");
              var image = new BufferedImage(480, 360, BufferedImage.TYPE_INT_RGB);
              var g = image.createGraphics();
              g.setColor(Color.DARK_GRAY);
              g.fillOval(85, 25, 310, 310);
              g.setColor(Color.GRAY);
              g.fillOval(150, 90, 180, 180);
              g.dispose();
              return image;
            });
    for (int i = 0; i < 4; i++) {
      String id = "S" + (i + 1) + "-08";
      var p = new Proposal(new AstraEvidence.Target(i, id, "Check location", .35 + i * .1, .5));
      proposals.add(p);
      var c = new Citation(id, "series " + (i + 1) + ", image 8, frame 1", null, p);
      items.add(
          new Item(
              new Observation("Site", "Finding", "medium", false, List.of(c)),
              "Example wording " + (i + 1)));
    }
    var read =
        new AstraReview(
            "study",
            null,
            "version",
            "inventory",
            ExamTemplate.LUMBAR_SPINE,
            "",
            "",
            false,
            false,
            false,
            items,
            proposals);
    var done = new CountDownLatch(4);
    SwingUtilities.invokeAndWait(
        () -> {
          selected = items.getFirst();
          gallery =
              new AstraGallery(
                  read,
                  nav,
                  () -> selected,
                  p -> opened = p,
                  p -> {
                    changes++;
                    gallery.refresh();
                  });
          collect(gallery);
          assertEquals(4, previews.size());
          for (var b : previews) b.addPropertyChangeListener("text", e -> done.countDown());
          gallery.start();
        });
    assertTrue(done.await(10, TimeUnit.SECONDS));
  }

  private void collect(Container root) {
    for (var child : root.getComponents()) {
      if (child instanceof JButton b) {
        switch (b.getText()) {
          case "Checking source…" -> previews.add(b);
          case "Keep" -> keeps.add(b);
          case "Edit…" -> edits.add(b);
          case "Reject" -> rejects.add(b);
          default -> {}
        }
      } else if (child instanceof Container c) collect(c);
    }
  }

  private static void layout(Container c) {
    c.doLayout();
    for (var child : c.getComponents()) if (child instanceof Container nested) layout(nested);
  }

  @Test
  void fourVisibleArrowsAndSeparateImageDecisions() throws Exception {
    create(false);
    SwingUtilities.invokeAndWait(
        () -> {
          gallery.setSize(820, 740);
          layout(gallery);
          var image = new BufferedImage(820, 740, BufferedImage.TYPE_INT_RGB);
          var g = image.createGraphics();
          gallery.printAll(g);
          g.dispose();
          if (Boolean.getBoolean("astra.gallery.preview")) {
            try {
              ImageIO.write(image, "png", new File("target/gallery-preview.png"));
            } catch (IOException e) {
              fail(e);
            }
          }
          for (var b : previews) {
            var rect = SwingUtilities.convertRectangle(b.getParent(), b.getBounds(), gallery);
            assertTrue(rect.height > 150 && rect.width > 250);
            assertTrue(gallery.getBounds().contains(rect));
            assertTrue(
                java.util.Arrays.stream(
                        image.getRGB(rect.x, rect.y, rect.width, rect.height, null, 0, rect.width))
                    .anyMatch(pixel -> pixel == new Color(255, 213, 0).getRGB()));
          }
          assertTrue(keeps.stream().noneMatch(JButton::isEnabled));
          previews.get(1).doClick(0);
          assertSame(proposals.get(1), opened);
          var item = items.get(1);
          var p = proposals.get(1);
          item.decide(Decision.ACCEPTED);
          gallery.refresh();
          keeps.get(1).doClick(0);
          assertSame(item, p.owner);
          assertEquals(1, p.arrows.size());
          keeps.get(1).doClick(0);
          assertFalse(p.kept());
          try (var editor = mockStatic(ArrowAnnotationDialog.class)) {
            editor
                .when(() -> ArrowAnnotationDialog.automaticTailFor(any(), anyInt(), anyInt()))
                .thenCallRealMethod();
            editor
                .when(() -> ArrowAnnotationDialog.showDialog(any(), any(), any()))
                .thenReturn(new ArrowAnnotationDialog.AnnotationResult(true, List.of()));
            edits.get(1).doClick(0);
            assertTrue(p.kept());
            assertTrue(p.arrows.isEmpty());
          }
          rejects.get(1).doClick(0);
          assertFalse(p.kept());
          assertTrue(p.skipped);
          assertEquals(Decision.ACCEPTED, item.decision());
          assertFalse(keeps.get(1).isEnabled());
          rejects.get(1).doClick(0);
          assertTrue(keeps.get(1).isEnabled());
          assertEquals(5, changes);
          gallery.close();
        });
  }

  @Test
  void failedOrChangedFramesCannotBeKeptAndSplitCaptionsStayBound() throws Exception {
    create(true);
    SwingUtilities.invokeAndWait(
        () -> {
          items.forEach(i -> i.decide(Decision.ACCEPTED));
          var second = new Item(items.getFirst().source, "Another accepted phrase");
          items.add(second);
          second.decide(Decision.ACCEPTED);
          selected = second;
          gallery.refresh();
          assertEquals("Source unavailable", previews.getLast().getText());
          assertFalse(keeps.getLast().isEnabled());
          assertFalse(edits.getLast().isEnabled());
          keeps.getFirst().doClick(0);
          selected = items.getFirst();
          gallery.refresh();
          assertSame(second, proposals.getFirst().owner);
          second.edit("Revised");
          gallery.refresh();
          assertFalse(proposals.getFirst().kept());
          doReturn(java.util.Map.of()).when(nav).galleryFrames(any(), any());
          keeps.get(2).doClick(0);
          assertFalse(proposals.get(2).kept());
          assertFalse(keeps.get(2).isEnabled());
          gallery.close();
          rejects.getFirst().doClick(0);
          assertEquals(1, changes);
        });
  }
}

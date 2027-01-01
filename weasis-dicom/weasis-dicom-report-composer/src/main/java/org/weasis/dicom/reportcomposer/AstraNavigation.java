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

import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.swing.SwingWorker;
import org.dcm4che3.data.Tag;
import org.weasis.core.api.gui.util.ActionW;
import org.weasis.core.api.gui.util.Filter;
import org.weasis.core.api.media.data.TagW;
import org.weasis.core.ui.editor.image.DefaultView2d;
import org.weasis.core.ui.editor.image.SynchData;
import org.weasis.dicom.codec.DicomImageElement;
import org.weasis.dicom.codec.DicomSeries;
import org.weasis.dicom.explorer.DicomModel;
import org.weasis.dicom.reportcomposer.AstraReview.Citation;
import org.weasis.dicom.reportcomposer.AstraReview.Proposal;
import org.weasis.dicom.reportcomposer.DicomContextReader.Selection;
import org.weasis.dicom.viewer2d.EventManager;
import org.weasis.dicom.viewer2d.View2d;

/**
 * Resolve against loaded media, never an instance number, viewport ordinal or cached sort order.
 */
final class AstraNavigation {
  private static final String OVERLAY = "astra-citation";
  private final Function<AstraReview, Selection> active;
  private DefaultView2d<DicomImageElement> attached;
  private SwingWorker<?, ?> pending;
  private int generation;

  AstraNavigation(Function<AstraReview, Selection> active) {
    this.active = active;
  }

  void clear() {
    generation++;
    if (pending != null) pending.cancel(false);
    pending = null;
    if (attached != null) ComposerOverlays.remove(attached, OVERLAY);
    attached = null;
  }

  record Frame(DicomSeries series, DicomImageElement image, ImageReference reference) {}

  static Frame resolve(Selection anchor, AstraReview review, Citation citation) {
    if (anchor == null
        || !review.studyKey().equals(anchor.context().studyInstanceUid())
        || citation.binding() == null
        || anchor.canvas().getSeries() == null
        || !(anchor.canvas().getSeries().getTagValue(TagW.ExplorerModel)
            instanceof DicomModel model)) return null;
    var study = model.getParent(anchor.canvas().getSeries(), DicomModel.study);
    if (study == null) return null;
    Frame result = null;
    for (var series : SequenceStepper.imageSeries(model, study)) {
      var images = series.copyOfMedias(null, null);
      for (int i = 0; i < images.size(); i++) {
        var image = images.get(i);
        if (!review
            .studyKey()
            .equals(SourceDicomMetadata.text(Tag.StudyInstanceUID, image, series, study))) continue;
        var frame = SourceDicomMetadata.sourceFrameIndex(image);
        if (frame == null
            || !citation
                .binding()
                .identity()
                .equals(
                    AstraEvidence.identityOf(
                        review.studyKey(),
                        citation.id(),
                        SourceDicomMetadata.text(Tag.SeriesInstanceUID, image, series),
                        SourceDicomMetadata.text(Tag.SOPInstanceUID, image, series),
                        frame))) continue;
        if (result != null) return null;
        result =
            new Frame(
                series, image, SourceDicomMetadata.reference(image, series, i + 1, images.size()));
      }
    }
    return result != null
            && citation.binding().matches(review.studyKey(), citation.id(), result.reference())
        ? result
        : null;
  }

  // Resolve on the Swing thread, then decode on a worker without moving the active viewport.
  Map<Citation, Frame> galleryFrames(AstraReview read, List<Citation> citations) {
    Selection anchor;
    try {
      anchor = active.apply(read);
    } catch (RuntimeException unavailable) {
      return Map.of();
    }
    var frames = new HashMap<Citation, Frame>();
    for (var citation : citations) {
      try {
        var frame = resolve(anchor, read, citation);
        if (frame != null) frames.put(citation, frame);
      } catch (RuntimeException unavailable) {
        // A single unresolved frame should not hide the other verified suggestions.
      }
    }
    return frames;
  }

  BufferedImage verified(AstraReview read, Citation citation, Frame frame) throws IOException {
    var bytes =
        Files.readAllBytes(
            read.report().packet().resolve("images").resolve(citation.id() + ".png"));
    if (!citation.binding().verifies(bytes)) throw new IOException("Saved pixels changed.");
    BufferedImage image = AiPacketSources.renderResearch(frame.image);
    if (!citation.binding().verifies(AstraStudy.png(image)))
      throw new IOException("Source pixels changed.");
    return image;
  }

  // A slow decode must never change the viewport after a later selection or a manual scroll.
  void jump(AstraReview read, Citation citation, Consumer<BufferedImage> done) {
    clear();
    int request = generation;
    Selection anchor;
    Frame frame;
    try {
      anchor = active.apply(read);
      frame = resolve(anchor, read, citation);
    } catch (RuntimeException unavailable) {
      done.accept(null);
      return;
    }
    if (frame == null) {
      done.accept(null);
      return;
    }
    var before = anchor.canvas().getImage();
    var destination = destination(anchor, frame);
    var previous = destination.getImage();
    pending =
        new SwingWorker<BufferedImage, Void>() {
          @Override
          protected BufferedImage doInBackground() throws IOException {
            return verified(read, citation, frame);
          }

          @Override
          protected void done() {
            if (request != generation) return;
            pending = null;
            BufferedImage result = null;
            try {
              BufferedImage pixels = get();
              var current = active.apply(read);
              if (current != null
                  && current.canvas() == anchor.canvas()
                  && current.canvas().getImage() == before
                  && destination == destination(current, frame)
                  && destination.getImage() == previous
                  && same(frame, resolve(current, read, citation))
                  && display(
                      current,
                      frame,
                      new Citation(
                          citation.id(),
                          citation.source(),
                          citation.binding(),
                          read.displayed(citation)),
                      request)) result = pixels;
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            } catch (ExecutionException | RuntimeException unavailable) {
              // Fall back to the explicit evidence viewer. Never look for a nearby slice.
            }
            if (request == generation) done.accept(result);
          }
        };
    pending.execute();
  }

  static boolean same(Frame a, Frame b) {
    return a != null && b != null && a.series == b.series && a.image == b.image;
  }

  private static DefaultView2d<DicomImageElement> destination(Selection anchor, Frame frame) {
    if (anchor.canvas().getSeries() == frame.series) return anchor.canvas();
    for (var view : DicomContextReader.visibleCanvases()) {
      if (view.canvas().getSeries() == frame.series) return view.canvas();
    }
    return anchor.canvas();
  }

  @SuppressWarnings("unchecked")
  boolean display(Selection anchor, Frame frame, Citation citation, int request) {
    var manager = EventManager.getInstance();
    var viewer = manager.getSelectedView2dContainer();
    if (viewer == null || viewer.getSynchView().getSynchData().getMode() == SynchData.Mode.TILE)
      return false;
    var canvas = destination(anchor, frame);
    // Derived views (including MPR) do not have this original matrix.
    if (canvas.getClass() != View2d.class || !viewer.getImagePanels().contains(canvas))
      return false;
    viewer.setSelectedImagePane(canvas);
    if (request != generation || manager.getSelectedViewPane() != canvas) return false;
    if (canvas.getSeries() != frame.series) {
      canvas.setSeries(frame.series, frame.image);
    } else if (canvas.getImage() != frame.image) {
      var sorted =
          frame.series.copyOfMedias(
              (Filter<DicomImageElement>) canvas.getActionValue(ActionW.FILTERED_SERIES.cmd()),
              canvas.getCurrentSortComparator());
      int index = identityIndex(sorted, frame.image);
      if (index < 0) return false;
      manager
          .getAction(ActionW.SCROLL_SERIES)
          .ifPresent(action -> action.setSliderValue(index + 1));
    }
    if (request != generation
        || canvas.getImage() != frame.image
        || canvas.getSeries() != frame.series) return false;
    attached = canvas;
    var p = citation.proposal();
    if (p != null && !p.skipped && !p.applied) {
      var arrows = sourceArrows(p, frame.reference.geometry());
      ComposerOverlays.set(
          canvas,
          OVERLAY,
          (graphics, view) -> {
            if (view.getImage() != frame.image || view.getSeries() != frame.series) return;
            for (var arrow : arrows) {
              Point2D tip = point(view, arrow.tipX(), arrow.tipY());
              Point2D tail = point(view, arrow.tailX(), arrow.tailY());
              ArrowRenderer.drawPixels(
                  graphics,
                  view.getWidth(),
                  view.getHeight(),
                  tail.getX(),
                  tail.getY(),
                  tip.getX(),
                  tip.getY());
            }
          });
    }
    return true;
  }

  static int identityIndex(List<?> sorted, Object expected) {
    for (int i = 0; i < sorted.size(); i++) if (sorted.get(i) == expected) return i;
    return -1;
  }

  private static Point2D point(DefaultView2d<?> view, double col, double row) {
    return view.getMouseCoordinatesFromImage(
        col * view.getImage().getRescaleX(), row * view.getImage().getRescaleY());
  }

  boolean onCitation(AstraReview read, Citation citation) {
    var frame = resolve(active.apply(read), read, citation);
    return frame != null
        && attached != null
        && attached.isShowing()
        && attached.getSeries() == frame.series
        && attached.getImage() == frame.image;
  }

  static List<SourceArrowPlacement> sourceArrows(Proposal p, ImageGeometry g) {
    if (!p.kept()) return p.target.localized() ? List.of(p.target.source(g)) : List.of();
    return p.arrows.stream()
        .map(
            a ->
                new SourceArrowPlacement(
                    a.tailX() * (g.columns() - 1),
                    a.tailY() * (g.rows() - 1),
                    a.tipX() * (g.columns() - 1),
                    a.tipY() * (g.rows() - 1),
                    true))
        .toList();
  }

  static List<ArrowPlacement> initial(Proposal p, int w, int h) {
    if (p.kept()) return p.arrows;
    if (!p.target.localized()) return List.of();
    var head =
        new java.awt.Point(
            (int) Math.round(p.target.tip().x() * (w - 1)),
            (int) Math.round(p.target.tip().y() * (h - 1)));
    var tail = ArrowAnnotationDialog.automaticTailFor(head, w, h);
    return List.of(
        new ArrowPlacement(
            tail.x / (w - 1.0), tail.y / (h - 1.0), p.target.tip().x(), p.target.tip().y()));
  }

  static KeyImageCapture capture(Proposal p, ImageReference ref, BufferedImage image) {
    // The arrow editor normalizes over [0, size-1]. CaptureGeometry uses full screenshot extents.
    int w = image.getWidth(), h = image.getHeight();
    if (!p.kept() || w != ref.geometry().columns() || h != ref.geometry().rows()) {
      throw new IllegalArgumentException("Unapproved or mismatched key image.");
    }
    var geometry = CaptureGeometry.freeze(w, h, new AffineTransform(), new Point2D.Double(), 1, 1);
    var capture =
        new DicomContextReader.CapturedView(ref, image, geometry, Instant.now().toString());
    var arrows =
        sourceArrows(p, ref.geometry()).stream()
            .map(a -> new ArrowPlacement(a.tailX() / w, a.tailY() / h, a.tipX() / w, a.tipY() / h))
            .toList();
    return KeyImageCapture.createWithArrows(
        capture, arrows, p.owner.wording(), "", "reviewed_astra");
  }

  // Resolve again at application time, including decisions restored from a previous session.
  List<KeyImageCapture> captures(AstraReview read) throws IOException {
    List<KeyImageCapture> result = new ArrayList<>();
    for (var proposal : read.kept()) {
      var citation = proposal.citation(proposal.owner);
      var frame = resolve(active.apply(read), read, citation);
      if (frame == null) throw new IOException("Unavailable citation.");
      result.add(capture(proposal, frame.reference, verified(read, citation, frame)));
    }
    return result;
  }
}

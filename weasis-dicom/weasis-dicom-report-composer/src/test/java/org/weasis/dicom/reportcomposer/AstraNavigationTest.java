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

import java.awt.Point;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.dcm4che3.data.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.weasis.core.api.gui.util.ActionW;
import org.weasis.core.api.gui.util.SliderCineListener;
import org.weasis.core.api.media.data.MediaSeriesGroup;
import org.weasis.core.api.media.data.TagW;
import org.weasis.core.ui.editor.image.ImageViewerPlugin;
import org.weasis.core.ui.editor.image.SynchView;
import org.weasis.core.ui.editor.image.ViewCanvasOverlay;
import org.weasis.dicom.codec.DicomImageElement;
import org.weasis.dicom.codec.DicomSeries;
import org.weasis.dicom.codec.TagD;
import org.weasis.dicom.explorer.DicomModel;
import org.weasis.dicom.viewer2d.EventManager;
import org.weasis.dicom.viewer2d.View2d;

class AstraNavigationTest {
  @TempDir Path root;

  private AstraReview read() throws Exception {
    return AstraReview.load(
        "study",
        AstraEvidenceTest.packet(root),
        new ReportInstructionHistory(root.resolve("history")));
  }

  private static DicomImageElement image(int frame) {
    var image = mock(DicomImageElement.class);
    when(image.getKey()).thenReturn(frame);
    when(image.getTagValue(TagD.get(Tag.StudyInstanceUID))).thenReturn("study");
    when(image.getTagValue(TagD.get(Tag.SeriesInstanceUID))).thenReturn("private-series");
    when(image.getTagValue(TagD.get(Tag.SOPInstanceUID))).thenReturn("private-sop");
    when(image.getTagValue(TagD.get(Tag.InstanceNumber))).thenReturn(12);
    when(image.getTagValue(TagD.get(Tag.Rows))).thenReturn(200);
    when(image.getTagValue(TagD.get(Tag.Columns))).thenReturn(200);
    when(image.getTagValue(TagD.get(Tag.ImageOrientationPatient)))
        .thenReturn(new double[] {1, 0, 0, 0, 1, 0});
    when(image.getTagValue(TagD.get(Tag.ImagePositionPatient)))
        .thenReturn(new double[] {-100, -100, frame});
    when(image.getTagValue(TagD.get(Tag.PixelSpacing))).thenReturn(new double[] {1, 1});
    when(image.getTagValue(TagD.get(Tag.FrameOfReferenceUID))).thenReturn(AiPacketPlanTest.FRAME);
    return image;
  }

  private static DicomContextReader.Selection anchor(View2d canvas) {
    return new DicomContextReader.Selection(
        new CaseContext("study", "", "", "", "", "", ""), AstraEvidenceTest.ref(0, 1), canvas);
  }

  @Test
  void resolveOnlyUniqueOriginalFrameAmongDuplicateInstanceNumbers() throws Exception {
    var read = read();
    var citation = read.items().getFirst().source.citations().getFirst();
    var model = mock(DicomModel.class);
    var study = mock(MediaSeriesGroup.class);
    var series = mock(DicomSeries.class);
    var canvas = mock(View2d.class);
    var first = image(0);
    var second = image(1);
    var third = image(2);
    when(canvas.getSeries()).thenReturn(series);
    when(series.getTagValue(TagW.ExplorerModel)).thenReturn(model);
    when(model.getParent(series, DicomModel.study)).thenReturn(study);
    try (var sequences = mockStatic(SequenceStepper.class)) {
      sequences.when(() -> SequenceStepper.imageSeries(model, study)).thenReturn(List.of(series));
      when(series.copyOfMedias(null, null)).thenReturn(List.of(second, third, first));
      assertSame(second, AstraNavigation.resolve(anchor(canvas), read, citation).image());
      when(series.copyOfMedias(null, null)).thenReturn(List.of(first, third));
      assertNull(AstraNavigation.resolve(anchor(canvas), read, citation));
      var duplicate = image(1);
      when(series.copyOfMedias(null, null)).thenReturn(List.of(second, duplicate));
      assertNull(AstraNavigation.resolve(anchor(canvas), read, citation));
      when(series.copyOfMedias(null, null)).thenReturn(List.of(second));
      when(second.getTagValue(TagD.get(Tag.StudyInstanceUID))).thenReturn("different");
      assertNull(AstraNavigation.resolve(anchor(canvas), read, citation));
      when(second.getTagValue(TagD.get(Tag.StudyInstanceUID))).thenReturn("study");
      when(second.getTagValue(TagD.get(Tag.PixelSpacing))).thenReturn(new double[] {1, 1.1});
      assertNull(AstraNavigation.resolve(anchor(canvas), read, citation));
      verify(second, never()).getImage();
    }
  }

  @Test
  void scrollUsesCurrentOrderAndOnlyPaintsOnVerifiedFrame() throws Exception {
    var read = read();
    var citation = read.items().getFirst().source.citations().getFirst();
    var series = mock(DicomSeries.class);
    var canvas = mock(View2d.class);
    var first = image(0);
    var second = image(1);
    var manager = mock(EventManager.class);
    @SuppressWarnings("unchecked")
    ImageViewerPlugin<DicomImageElement> viewer = mock(ImageViewerPlugin.class);
    var scroll = mock(SliderCineListener.class);
    var anchor = anchor(canvas);
    var nav = new AstraNavigation(r -> anchor);
    var target = new AstraNavigation.Frame(series, second, AstraEvidenceTest.ref(1, 2));
    when(canvas.getSeries()).thenReturn(series);
    when(canvas.getImage()).thenReturn(first);
    var properties = new java.util.HashMap<Object, Object>();
    doAnswer(
            call -> {
              properties.put(call.getArgument(0), call.getArgument(1));
              return null;
            })
        .when(canvas)
        .putClientProperty(any(), any());
    when(canvas.getClientProperty(any())).thenAnswer(call -> properties.get(call.getArgument(0)));
    when(canvas.getWidth()).thenReturn(400);
    when(canvas.getHeight()).thenReturn(400);
    when(manager.getSelectedView2dContainer()).thenReturn(viewer);
    when(viewer.getImagePanels()).thenReturn(List.of(canvas));
    when(viewer.getSynchView()).thenReturn(SynchView.DEFAULT_STACK);
    when(manager.getSelectedViewPane()).thenReturn(canvas);
    when(manager.getAction(ActionW.SCROLL_SERIES)).thenReturn(Optional.of(scroll));
    when(series.copyOfMedias(null, null)).thenReturn(List.of(second, first));
    doAnswer(
            invocation -> {
              when(canvas.getImage()).thenReturn(second);
              return null;
            })
        .when(scroll)
        .setSliderValue(1);
    try (var events = mockStatic(EventManager.class)) {
      events.when(EventManager::getInstance).thenReturn(manager);
      assertTrue(nav.display(anchor, target, citation, 0));
      verify(scroll).setSliderValue(1);
      var overlay = (ViewCanvasOverlay) canvas.getClientProperty(ViewCanvasOverlay.KEY);
      assertNotNull(overlay);
      when(second.getRescaleX()).thenReturn(2.);
      when(second.getRescaleY()).thenReturn(1.);
      // Simulate rotation, flip, zoom and translation after pixel aspect correction.
      when(canvas.getMouseCoordinatesFromImage(anyDouble(), anyDouble()))
          .thenAnswer(
              call ->
                  new Point(
                      (int) (350 - 2 * call.<Double>getArgument(1)),
                      (int) (350 - call.<Double>getArgument(0))));
      var pixels = new BufferedImage(400, 400, BufferedImage.TYPE_INT_RGB);
      var graphics = pixels.createGraphics();
      try {
        when(canvas.getImage()).thenReturn(first);
        overlay.paint(graphics, canvas);
        verify(canvas, never()).getMouseCoordinatesFromImage(anyDouble(), anyDouble());
        when(canvas.getImage()).thenReturn(second);
        overlay.paint(graphics, canvas);
        verify(canvas).getMouseCoordinatesFromImage(99.5, 99.5);
        assertTrue(
            java.util.Arrays.stream(pixels.getRGB(0, 0, 400, 400, null, 0, 400))
                .anyMatch(i -> (i & 0xffffff) != 0));
      } finally {
        graphics.dispose();
      }
      nav.clear();
      assertNull(canvas.getClientProperty(ViewCanvasOverlay.KEY));
      when(canvas.getImage()).thenReturn(first);
      when(series.copyOfMedias(null, null)).thenReturn(List.of(first));
      assertFalse(nav.display(anchor, target, citation, 1));
      verifyNoMoreInteractions(scroll);
      when(viewer.getSynchView()).thenReturn(SynchView.DEFAULT_TILE);
      assertFalse(nav.display(anchor, target, citation, 1));
    }
  }
}

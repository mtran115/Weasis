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
import static org.weasis.dicom.reportcomposer.AstraSemanticTest.*;

import java.awt.Component;
import java.awt.Container;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JButton;
import javax.swing.JList;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.weasis.dicom.reportcomposer.AstraReview.Decision;

class AstraSemanticIT {
  @Test
  void realLocalModelAndComparisonDoNotApproveOrTeach(@TempDir Path root) throws Exception {
    var encoder = AstraEncoder.local();
    assertTrue(encoder.installed(), "Run scripts/setup-astra-semantic.sh");
    var match = AstraSemantic.find(List.of(QUERY), Map.of(SAVED, MINE), encoder::encode).get(QUERY);
    assertNotNull(match);
    assertEquals(MINE, match.wording());
    assertEquals(SAVED, match.example());

    var history = new ReportInstructionHistory(root.resolve("history"));
    history.mappings().replace(SAVED, null, MINE);
    var report =
        AstraReviewTest.packet(
            root,
            QUERY.exam(),
            List.of(
                AstraReviewTest.finding(QUERY.location(), QUERY.observation())
                    .put("confidence", "high")));
    var ready = new CountDownLatch(1);
    var holder = new AtomicReference<AstraReviewPanel>();
    SwingUtilities.invokeAndWait(
        () -> {
          var panel = new AstraReviewPanel(history, () -> {}, r -> fail("Unexpected apply"));
          holder.set(panel);
          panel.study("study", QUERY.exam(), null);
          panel.reports(List.of(report));
          var button = find(panel, JButton.class, "Semantic suggestion…");
          button.addComponentListener(
              new java.awt.event.ComponentAdapter() {
                @Override
                public void componentShown(java.awt.event.ComponentEvent e) {
                  ready.countDown();
                }
              });
          find(panel, JButton.class, "Show findings").doClick(0);
        });
    assertTrue(ready.await(12, TimeUnit.SECONDS));
    SwingUtilities.invokeAndWait(
        () -> {
          var panel = holder.get();
          var row = (AstraReview.Item) find(panel, JList.class, null).getSelectedValue();
          assertTrue(row.originalWording());
          assertTrue(row.canCompare());
          try (var dialog = mockStatic(AstraMappingDialog.class)) {
            dialog
                .when(() -> AstraMappingDialog.compare(panel, QUERY, row.semantic))
                .thenReturn(false, true);
            var button = find(panel, JButton.class, "Semantic suggestion…");
            button.doClick(0);
            assertTrue(row.originalWording());
            button.doClick(0);
            assertEquals(MINE, row.wording());
            assertEquals(QUERY.observation(), row.source.detail());
            assertEquals(Decision.PENDING, row.decision());
            assertFalse(find(panel, JButton.class, "Apply reviewed…").isEnabled());
            find(panel, JButton.class, "Accept").doClick(0);
            assertEquals(Decision.ACCEPTED, row.decision());
            find(panel, JButton.class, "Reset").doClick(0);
            assertTrue(row.originalWording());
            panel.study("other", QUERY.exam(), null);
            assertEquals(0, find(panel, JList.class, null).getModel().getSize());
          }
        });
    assertTrue(history.feedback().summary().get(10, TimeUnit.SECONDS).candidates().isEmpty());
    assertEquals(Map.of(SAVED, MINE), history.mappings().read());
  }

  private static <T extends Component> T find(Container root, Class<T> type, String label) {
    for (Component child : root.getComponents()) {
      if (type.isInstance(child)
          && (label == null || child instanceof JButton button && label.equals(button.getText())))
        return type.cast(child);
      if (child instanceof Container parent) {
        T value = find(parent, type, label);
        if (value != null) return value;
      }
    }
    return null;
  }
}

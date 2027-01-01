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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.event.ListDataEvent;
import javax.swing.event.ListDataListener;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.weasis.dicom.reportcomposer.AstraReview.Decision;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

class AstraReviewPanelTest {
  @TempDir Path root;
  private final AtomicReference<AstraReview> applied = new AtomicReference<>();
  private AstraReviewPanel panel;

  @org.junit.jupiter.api.AfterEach
  void finishLocalWrites() throws Exception {
    new ReportInstructionHistory(root.resolve("history"))
        .feedback()
        .summary()
        .get(10, TimeUnit.SECONDS);
  }

  @Test
  void importingAFolderNeverStartsAReadAndPreviewSharesTheBusyState() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Runnable open = mock(Runnable.class);
          Runnable prepare = mock(Runnable.class);
          var preview =
              new AbstractAction("Astra MRI…") {
                @Override
                public void actionPerformed(ActionEvent e) {
                  prepare.run();
                }
              };
          panel =
              new AstraReviewPanel(
                  new ReportInstructionHistory(root.resolve("history")), () -> {}, applied::set);
          panel.localActions(open, preview);
          panel.study("study", ExamTemplate.SHOULDER, null);
          button("Open DICOM folder…").doClick(0);
          verify(open).run();
          panel.study("other", ExamTemplate.KNEE, null);
          verifyNoInteractions(prepare);
          button("Astra MRI…").doClick(0);
          preview.putValue(Action.NAME, "Preparing MRI…");
          preview.setEnabled(false);
          assertFalse(button("Preparing MRI…").isEnabled());
          button("Preparing MRI…").doClick(0);
          verify(prepare, times(1)).run();
          assertTrue(panel.state().isEmpty());
        });
  }

  @Test
  void changedInventoryBlocksRevealBeforeDecisionsAreRecorded() throws Exception {
    var report = AstraReviewTest.shoulder(root);
    var checked = new CountDownLatch(1);
    SwingUtilities.invokeAndWait(
        () -> {
          panel =
              new AstraReviewPanel(
                  new ReportInstructionHistory(root.resolve("history")), () -> {}, applied::set);
          panel.worklistAction(
              () -> {},
              read -> {
                checked.countDown();
                return false;
              });
          panel.study("study", ExamTemplate.SHOULDER, null);
          panel.reports(List.of(report));
          button("Show findings").doClick(0);
        });
    assertTrue(checked.await(10, TimeUnit.SECONDS));
    SwingUtilities.invokeAndWait(
        () -> {
          assertTrue(button("Show findings").isEnabled());
          assertEquals(0, find(panel, JList.class, null).getModel().getSize());
          assertTrue(panel.state().isEmpty());
        });
  }

  @Test
  void librarySearchAndRemovalPreserveAcceptedWording() throws Exception {
    var report = AstraReviewTest.shoulder(root);
    var history = new ReportInstructionHistory(root.resolve("history"));
    var read = AstraReview.load("study", report, history);
    var key = read.items().get(1).mappingKey();
    var other = read.items().get(2).mappingKey();
    history.mappings().replace(other, null, "Trace.");
    history.mappings().replace(key, null, "Mild AC OA.");
    var row = AstraReview.load("study", report, history).items().get(1);
    row.decide(Decision.ACCEPTED);
    SwingUtilities.invokeAndWait(
        () -> {
          try (var dialogs = mockStatic(JOptionPane.class)) {
            dialogs
                .when(
                    () ->
                        JOptionPane.showConfirmDialog(any(), any(), eq("Delete mapping"), anyInt()))
                .thenReturn(JOptionPane.OK_OPTION);
            dialogs
                .when(
                    () ->
                        JOptionPane.showMessageDialog(
                            isNull(), any(), eq("Saved mappings"), anyInt()))
                .thenAnswer(
                    call -> {
                      Container library = call.getArgument(1);
                      var search = find(library, javax.swing.JTextField.class, null);
                      var list = find(library, JList.class, null);
                      assertEquals(2, list.getModel().getSize());
                      search.setText("OSTEOARTHROSIS");
                      assertEquals(1, list.getModel().getSize());
                      assertFalse(find(library, JTextArea.class, key.description()).isEditable());
                      search.setText("AC OA");
                      assertFalse(find(library, JTextArea.class, "Mild AC OA.").isEditable());
                      var delete = find(library, JButton.class, "Delete mapping…");
                      delete.doClick(0);
                      assertEquals(0, list.getModel().getSize());
                      assertFalse(delete.isEnabled());
                      return null;
                    });
            AstraMappingDialog.library(
                null,
                history.mappings(),
                removed -> {
                  assertEquals(key, removed);
                  row.forgetMapping();
                });
          }
        });
    assertEquals(java.util.Map.of(other, "Trace."), history.mappings().read());
    assertEquals(Decision.ACCEPTED, row.decision());
    assertEquals("Mild AC OA.", row.wording());
  }

  @Test
  void useAstraOnceAndMapWordingAreIndependentOfApplyingTheReport() throws Exception {
    var report = AstraReviewTest.shoulder(root);
    var history = new ReportInstructionHistory(root.resolve("history"));
    var ready = new CountDownLatch(1);
    SwingUtilities.invokeAndWait(
        () -> {
          panel = new AstraReviewPanel(history, () -> {}, applied::set);
          panel.study("study", ExamTemplate.SHOULDER, null);
          panel.reports(List.of(report));
          find(panel, JList.class, null).addListSelectionListener(e -> ready.countDown());
          button("Show findings").doClick(0);
        });
    assertTrue(ready.await(10, TimeUnit.SECONDS));
    SwingUtilities.invokeAndWait(
        () -> {
          var list = find(panel, JList.class, null);
          list.setSelectedIndex(1);
          var row = (AstraReview.Item) list.getSelectedValue();
          assertTrue(row.originalWording());
          button("Use Astra once").doClick(0);
          assertEquals(Decision.ACCEPTED, row.decision());
          assertTrue(applied.get() == null);
          assertTrue(button("Apply reviewed…").isEnabled());
          assertFalse(java.nio.file.Files.exists(root.resolve("astra-mappings.json")));
          try (var dialog = mockStatic(AstraMappingDialog.class)) {
            dialog
                .when(() -> AstraMappingDialog.edit(panel, row))
                .thenReturn(
                    new AstraMappingDialog.Change("Mild AC OA."),
                    new AstraMappingDialog.Change(null));
            button("Map wording…").doClick(0);
            assertEquals(Decision.PENDING, row.decision());
            assertEquals("Mild AC OA.", row.wording());
            assertFalse(button("Apply reviewed…").isEnabled());
            assertTrue(find(panel, JLabel.class, "Saved mapping · verify") != null);
            var original =
                (JTextArea) find(panel, JLabel.class, "Original observation").getLabelFor();
            assertTrue(original.getText().contains("Mild AC joint osteoarthrosis."));
            assertFalse(original.isEditable());
            button("Use Astra once").doClick(0);
            assertTrue(row.originalWording());
            assertEquals(Decision.ACCEPTED, row.decision());
            assertEquals("Mild AC OA.", row.savedMapping());
            button("Reset").doClick(0);
            assertEquals("Mild AC OA.", row.wording());
            button("Edit mapping…").doClick(0);
            assertTrue(row.originalWording());
            assertEquals(Decision.PENDING, row.decision());
          }
        });
    assertTrue(history.mappings().read().isEmpty());
  }

  @Test
  void cervicalReviewShowsEditableShorthandAboveReadOnlySourceBeforeAcceptance() throws Exception {
    String detail = "Grade I anterolisthesis. No significant canal stenosis.";
    var report =
        AstraReviewTest.packet(
            root,
            ExamTemplate.CERVICAL_SPINE,
            List.of(
                AstraReviewTest.finding("C4-5", detail),
                AstraReviewTest.finding("C5-6", "Disc desiccation.")));
    var ready = new CountDownLatch(1);
    SwingUtilities.invokeAndWait(
        () -> {
          panel =
              new AstraReviewPanel(
                  new ReportInstructionHistory(root.resolve("history")), () -> {}, applied::set);
          panel.study("study", ExamTemplate.CERVICAL_SPINE, null);
          panel.reports(List.of(report));
          find(panel, JList.class, null).addListSelectionListener(e -> ready.countDown());
          button("Show findings").doClick(0);
        });
    assertTrue(ready.await(10, TimeUnit.SECONDS));
    SwingUtilities.invokeAndWait(
        () -> {
          var title = find(panel, JLabel.class, "My shorthand · edit as needed");
          var source = find(panel, JLabel.class, "Original observation");
          var fields = title.getParent().getParent().getParent();
          assertTrue(SwingUtilities.isDescendingFrom(title, fields.getComponent(0)));
          assertTrue(SwingUtilities.isDescendingFrom(source, fields.getComponent(1)));
          var text = (JTextArea) title.getLabelFor();
          assertTrue(text.isEditable());
          assertEquals("C4-5: Anterolisthesis.", text.getText());
          var original = (JTextArea) source.getLabelFor();
          assertFalse(original.isEditable());
          assertTrue(original.getText().endsWith(detail));
          assertFalse(button("Apply reviewed…").isEnabled());
          var list = find(panel, JList.class, null);
          assertFalse(button("Include levels").isVisible());
          list.setSelectedIndex(1);
          assertEquals("Spondylosis.", text.getText());
          assertTrue(button("Include levels").isVisible());
          button("Accept").doClick(0);
          button("Include levels").doClick(0);
          assertEquals("Spondylosis at C5-6.", text.getText());
          assertFalse(button("Apply reviewed…").isEnabled());
          button("Omit levels").doClick(0);
          assertEquals("Spondylosis.", text.getText());
          list.setSelectedIndex(0);
          text.setText("C4-5: Edited.");
          assertEquals("Edited wording", title.getText());
          button("Accept").doClick(0);
          button("Apply reviewed…").doClick(0);
          assertEquals(text.getText(), applied.get().items().getFirst().wording());
        });
  }

  @Test
  void revealEditReviewApplyAndSwitchStudy() throws Exception {
    var report = AstraReviewTest.shoulder(root);
    var ready = new CountDownLatch(1);
    SwingUtilities.invokeAndWait(
        () -> {
          panel =
              new AstraReviewPanel(
                  new ReportInstructionHistory(root.resolve("history")), () -> {}, applied::set);
          panel.study("study", ExamTemplate.SHOULDER, null);
          panel.reports(List.of(report));
          var list = find(panel, JList.class, null);
          assertTrue(AstraReviewPanel.ownsFocus(list));
          assertEquals(0, list.getModel().getSize());
          list.getModel()
              .addListDataListener(
                  new ListDataListener() {
                    public void intervalAdded(ListDataEvent event) {
                      ready.countDown();
                    }

                    public void intervalRemoved(ListDataEvent event) {}

                    public void contentsChanged(ListDataEvent event) {}
                  });
          button("Show findings").doClick(0);
          // Switch while the worker is loading. Its result must never be rendered on the next case.
          panel.study("other", ExamTemplate.KNEE, null);
          assertFalse(button("Show findings").isEnabled());
          panel.study("study", ExamTemplate.SHOULDER, null);
          panel.reports(List.of(report));
          button("Show findings").doClick(0);
        });
    assertTrue(ready.await(10, TimeUnit.SECONDS));
    SwingUtilities.invokeAndWait(
        () -> {
          JList<?> list = find(panel, JList.class, null);
          assertEquals(3, list.getModel().getSize());
          assertFalse(button("Apply reviewed…").isEnabled());
          button("Confirm mild").doClick(0);
          assertTrue(button("Apply reviewed…").isEnabled());
          panel.template(ExamTemplate.BRAIN);
          assertFalse(button("Apply reviewed…").isEnabled());
          panel.template(ExamTemplate.SHOULDER);
          list.setSelectedIndex(1);
          dispatch(list, KeyEvent.VK_R);
          list.setSelectedIndex(2);
          dispatch(list, KeyEvent.VK_D);
          list.setSelectedIndex(0);
          JTextArea text = find(panel, JTextArea.class, "Mild tendinosis of the supraspinatus.");
          text.setText("Reviewed wording.");
          assertFalse(button("Apply reviewed…").isEnabled());
          dispatch(list, KeyEvent.VK_A);
          assertTrue(applied.get() == null);
          button("Apply reviewed…").doClick(0);
          assertEquals(
              List.of(Decision.ACCEPTED, Decision.REJECTED, Decision.DEFERRED),
              applied.get().items().stream().map(AstraReview.Item::decision).toList());
          assertEquals("Reviewed wording.", applied.get().items().getFirst().wording());
          panel.applied();
          assertFalse(button("Apply reviewed…").isEnabled());
          assertFalse(text.isEditable());
          button("Revisit").doClick(0);
          assertTrue(text.isEditable());
          assertFalse(button("Apply reviewed…").isEnabled());
          assertFalse(panel.state().isEmpty());
          panel.study("next", ExamTemplate.HAND, null);
          assertTrue(panel.state().isEmpty());
          assertFalse(panel.showing(applied.get()));
          assertTrue(text.getText().isEmpty());
          assertEquals(0, list.getModel().getSize());
        });
    var summary =
        new ReportInstructionHistory(root.resolve("history"))
            .feedback()
            .summary()
            .get(10, TimeUnit.SECONDS);
    assertTrue(summary.candidates().isEmpty());
    var rows = summary.reads().getFirst().rows();
    assertEquals(2, rows.size());
    assertEquals(AstraFeedback.Outcome.REJECTED, rows.get(1).outcome());
    assertEquals(AstraFeedback.Outcome.DEFERRED, rows.get(2).outcome());
  }

  @Test
  void skippingKeepingAndRemovingAnArrowAreIndependentFromTextApproval() throws Exception {
    var report = AstraEvidenceTest.packet(root);
    var ready = new CountDownLatch(1);
    var navigation = mock(AstraNavigation.class);
    var pixels = new BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB);
    doAnswer(
            call -> {
              call.<java.util.function.Consumer<BufferedImage>>getArgument(2).accept(pixels);
              ready.countDown();
              return null;
            })
        .when(navigation)
        .jump(any(), any(), any());
    when(navigation.onCitation(any(), any())).thenReturn(true);
    SwingUtilities.invokeAndWait(
        () -> {
          panel =
              new AstraReviewPanel(
                  new ReportInstructionHistory(root.resolve("history")), () -> {}, applied::set);
          panel.navigation(navigation);
          new javax.swing.JPanel().add(panel);
          panel.getParent().addNotify();
          panel.study("study", ExamTemplate.SHOULDER, null);
          panel.reports(List.of(report));
          button("Show findings").doClick(0);
        });
    assertTrue(ready.await(10, TimeUnit.SECONDS));
    SwingUtilities.invokeAndWait(
        () -> {
          try (var dialog = mockStatic(ArrowAnnotationDialog.class);
              var galleries = mockConstruction(AstraGallery.class)) {
            button("Gallery (1)…").doClick(0);
            var gallery = galleries.constructed().getFirst();
            verify(gallery).showWindow(eq(panel), any());
            dialog
                .when(() -> ArrowAnnotationDialog.automaticTailFor(any(), anyInt(), anyInt()))
                .thenCallRealMethod();
            assertFalse(button("Edit / keep…").isEnabled());
            button("Accept").doClick(0);
            button("Skip").doClick(0);
            assertFalse(button("Edit / keep…").isEnabled());
            assertTrue(button("Apply reviewed…").isEnabled());
            button("Restore").doClick(0);
            assertTrue(button("Edit / keep…").isEnabled());
            var suggested = List.of(new ArrowPlacement(78 / 199., 72 / 199., .25, .5));
            var corrected = List.of(new ArrowPlacement(.1, .2, .3, .4));
            dialog
                .when(() -> ArrowAnnotationDialog.showDialog(panel, pixels, suggested))
                .thenReturn(new ArrowAnnotationDialog.AnnotationResult(true, corrected));
            button("Edit / keep…").doClick(0);
            button("Apply + 1 image…").doClick(0);
            assertEquals(corrected, applied.get().kept().getFirst().arrows);
            button("Reject").doClick(0);
            assertTrue(applied.get().kept().isEmpty());
            assertFalse(button("Apply reviewed…").isEnabled());
            verify(gallery, atLeastOnce()).refresh();
            panel.invalidateEvidence();
            verify(gallery).close();
          } finally {
            panel.getParent().removeNotify();
          }
        });
  }

  private static void dispatch(JList<?> list, int key) {
    Object binding = list.getInputMap().get(KeyStroke.getKeyStroke(key, 0));
    list.getActionMap().get(binding).actionPerformed(null);
  }

  private JButton button(String name) {
    return find(panel, JButton.class, name);
  }

  private static <T extends Component> T find(Container container, Class<T> type, String text) {
    for (Component child : container.getComponents()) {
      if (type.isInstance(child)
          && (text == null
              || child instanceof JButton button && button.getText().equals(text)
              || child instanceof JLabel label && text.equals(label.getText())
              || child instanceof JTextArea area && area.getText().equals(text)))
        return type.cast(child);
      if (child instanceof Container inner) {
        T found = find(inner, type, text);
        if (found != null) return found;
      }
    }
    return null;
  }
}

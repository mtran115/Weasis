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

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Image;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.Consumer;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.JTextArea;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;

/** Explicit, per-exam review. Closing or inspecting the folder never authorizes a send. */
final class AstraPreview {
  private AstraPreview() {}

  static boolean confirm(
      Component parent,
      AstraStudy study,
      Consumer<Path> openFolder,
      AstraQueue.Entry prior,
      AstraQueue.View queue) {
    return confirm(parent, study, openFolder, prior, queue, "Local preview");
  }

  static boolean confirm(
      Component parent,
      AstraStudy study,
      Consumer<Path> openFolder,
      AstraQueue.Entry prior,
      AstraQueue.View queue,
      String title) {
    int count = study.frames().size();
    JPanel panel = new JPanel(new BorderLayout(12, 10));
    JLabel image = new JLabel();
    image.setHorizontalAlignment(JLabel.CENTER);
    JScrollPane viewport = new JScrollPane(image);
    viewport.setPreferredSize(new Dimension(500, 440));
    JPanel viewer = new JPanel(new BorderLayout(0, 6));
    JLabel label = new JLabel();
    JToggleButton actual = new JToggleButton("1:1");
    actual.setToolTipText("View at actual pixel size. Scroll to inspect the edges.");
    JPanel caption = new JPanel(new BorderLayout());
    caption.add(actual, BorderLayout.EAST);
    caption.add(label);
    viewer.add(caption, BorderLayout.NORTH);
    viewer.add(viewport, BorderLayout.CENTER);
    JSlider slider = new JSlider(1, count, 1);
    Runnable update =
        () -> {
          var frame = study.frames().get(slider.getValue() - 1);
          ImageIcon icon = new ImageIcon(frame.png());
          if (!actual.isSelected()) {
            double scale = Math.min(488.0 / icon.getIconWidth(), 428.0 / icon.getIconHeight());
            if (scale < 1) {
              icon =
                  new ImageIcon(
                      icon.getImage()
                          .getScaledInstance(
                              Math.max(1, (int) (scale * icon.getIconWidth())),
                              Math.max(1, (int) (scale * icon.getIconHeight())),
                              Image.SCALE_AREA_AVERAGING));
            }
          }
          image.setIcon(icon);
          label.setText(
              slider.getValue() + " / " + count + "     " + frame.id() + "  •  " + frame.source());
        };
    actual.addActionListener(event -> update.run());
    slider.addChangeListener(event -> update.run());
    update.run();
    JButton back = new JButton("‹");
    JButton next = new JButton("›");
    back.addActionListener(event -> slider.setValue(slider.getValue() - 1));
    next.addActionListener(event -> slider.setValue(slider.getValue() + 1));
    JPanel navigation = new JPanel(new BorderLayout());
    navigation.add(back, BorderLayout.WEST);
    navigation.add(slider);
    navigation.add(next, BorderLayout.EAST);
    viewport.setWheelScrollingEnabled(false);
    viewport.addMouseWheelListener(
        event -> {
          if (!actual.isSelected()) slider.setValue(slider.getValue() + event.getWheelRotation());
        });
    actual.addItemListener(event -> viewport.setWheelScrollingEnabled(actual.isSelected()));
    viewer.add(navigation, BorderLayout.SOUTH);
    panel.add(viewer);
    String summary =
        String.format(
            Locale.ROOT,
            "OPENAI  /  %s  /  max%n%s • one paid request • original detail%n~%,d input tokens • ~$%.2f with 25k output%nOutput cap %,d tokens%nBudget reserve ~$%.2f • estimate only%n%n%s%n%nEXCLUDED SERIES%n%s",
            AstraRead.MODEL,
            study.mode().label,
            study.estimatedTokens(),
            AstraRead.cost(study.estimatedTokens(), 25000),
            AstraRead.MAX_OUTPUT,
            AstraQueue.reservation(study.estimatedTokens()) / 100.0,
            study.overview(),
            study.exclusions().isEmpty() ? "None" : String.join("\n", study.exclusions()));
    JTextArea details = new JTextArea(summary, 12, 29);
    details.setEditable(false);
    details.setWrapStyleWord(true);
    details.setLineWrap(true);
    details.setCaretPosition(0);
    panel.add(new JScrollPane(details), BorderLayout.EAST);
    JPanel footer = new JPanel();
    footer.setLayout(new BoxLayout(footer, BoxLayout.Y_AXIS));
    footer.add(
        new JLabel(
            "Research only. Check coverage, burned-in names, dates, faces and other identifiers. No automatic redaction."));
    JCheckBox reviewed =
        new JCheckBox(
            "I reviewed these images and labels. The data is de-identified and approved for sending to OpenAI.");
    footer.add(reviewed);
    JCheckBox repeat = new JCheckBox();
    if (prior != null) {
      repeat.setText(
          "Previous submission · "
              + prior.state().label
              + ". I approve another paid request for this same snapshot.");
      footer.add(repeat);
    }
    if (queue.error() != null) footer.add(new JLabel(queue.error()));
    else if (queue.paused())
      footer.add(new JLabel("Queue paused. Approved requests wait for Resume."));
    panel.add(footer, BorderLayout.SOUTH);
    JButton folder = new JButton("Open local packet");
    folder.addActionListener(event -> openFolder.accept(study.directory()));
    JButton send = new JButton("Queue for OpenAI");
    send.setEnabled(false);
    java.awt.event.ItemListener updateApproval =
        event ->
            send.setEnabled(
                queue.error() == null
                    && reviewed.isSelected()
                    && (prior == null || repeat.isSelected()));
    reviewed.addItemListener(updateApproval);
    repeat.addItemListener(updateApproval);
    JButton close = new JButton("Keep local");
    boolean[] approved = {false};
    close.addActionListener(event -> SwingUtilities.getWindowAncestor(close).dispose());
    send.addActionListener(
        event -> {
          approved[0] = send.isEnabled() && reviewed.isSelected();
          SwingUtilities.getWindowAncestor(send).dispose();
        });
    JOptionPane.showOptionDialog(
        parent,
        panel,
        "Astra MRI research  •  " + title,
        JOptionPane.DEFAULT_OPTION,
        JOptionPane.PLAIN_MESSAGE,
        null,
        new Object[] {folder, close, send},
        close);
    return approved[0];
  }
}

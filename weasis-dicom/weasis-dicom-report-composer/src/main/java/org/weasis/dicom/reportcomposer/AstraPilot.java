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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.GridLayout;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;

/** Optional local research notes. The independent read is shared by both modes on this study. */
final class AstraPilot {
  private AstraPilot() {}

  static void revealed(ObjectNode pilot, AstraReview review) {
    String now = Instant.now().toString();
    if (!pilot.has("firstReveal")) pilot.put("firstReveal", now);
    if (review != null && !pilot.has(review.version())) {
      pilot.putObject(review.version()).put("revealed", now).put("read", review.report().model());
    }
  }

  static boolean independent(ObjectNode pilot, String text) {
    if (pilot.has("firstReveal") || text.isBlank()) return false;
    pilot.put("independent", text.strip()).put("recorded", Instant.now().toString());
    return true;
  }

  private static JTextArea notes(String text) {
    var field = new JTextArea(text, 5, 46);
    field.setLineWrap(true);
    field.setWrapStyleWord(true);
    field.setCaretPosition(0);
    return field;
  }

  static boolean edit(Component parent, ObjectNode pilot, AstraReview review) {
    var panel = new JPanel(new BorderLayout(0, 8));
    var baseline = notes(pilot.path("independent").asText(""));
    baseline.setEditable(!pilot.has("firstReveal"));
    if (!baseline.isEditable() && baseline.getText().isBlank())
      baseline.setText("No independent read recorded before reveal.");
    var before = new JScrollPane(baseline);
    before.setBorder(
        BorderFactory.createTitledBorder(
            baseline.isEditable()
                ? "Independent read · locks when findings are shown"
                : "Independent read · locked"));
    panel.add(before, BorderLayout.NORTH);
    panel.add(
        new JLabel(
            "Research only · Stored with this local draft and excluded from the request and report."),
        BorderLayout.SOUTH);
    if (review == null) {
      if (!baseline.isEditable()) {
        JOptionPane.showMessageDialog(parent, panel, "Pilot notes", JOptionPane.PLAIN_MESSAGE);
        return false;
      }
      return JOptionPane.showConfirmDialog(
                  parent,
                  panel,
                  "Record independent read",
                  JOptionPane.OK_CANCEL_OPTION,
                  JOptionPane.PLAIN_MESSAGE)
              == JOptionPane.OK_OPTION
          && independent(pilot, baseline.getText());
    }
    JsonNode previous = pilot.path(review.version());
    var comparison = new JPanel(new BorderLayout(0, 6));
    comparison.add(
        new JLabel("Compare with an adjudicated reference. Leave unassessed counts blank."),
        BorderLayout.NORTH);
    var fields = new LinkedHashMap<String, JTextField>();
    var grid = new JPanel(new GridLayout(0, 4, 6, 5));
    for (String label :
        java.util.List.of(
            "Missed findings",
            "Extra findings",
            "Side errors",
            "Severity errors",
            "Targets checked",
            "Targets correct",
            "Correction seconds",
            "Disagreements")) {
      var value = new JTextField(previous.path(label).asText(""), 5);
      fields.put(label, value);
      var name = new JLabel(label);
      name.setLabelFor(value);
      grid.add(name);
      grid.add(value);
    }
    comparison.add(grid);
    var comment = notes(previous.path("notes").asText(""));
    var after = new JScrollPane(comment);
    after.setBorder(BorderFactory.createTitledBorder("Reference findings and disagreements"));
    comparison.add(after, BorderLayout.SOUTH);
    panel.add(comparison);
    while (JOptionPane.showConfirmDialog(
            parent,
            panel,
            "Pilot comparison · " + review.report().model(),
            JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE)
        == JOptionPane.OK_OPTION) {
      var result = JsonNodeFactory.instance.objectNode();
      try {
        for (Map.Entry<String, JTextField> field : fields.entrySet()) {
          String text = field.getValue().getText().strip();
          if (text.isEmpty()) continue;
          int number = Integer.parseInt(text);
          if (number < 0) throw new NumberFormatException();
          result.put(field.getKey(), number);
        }
        if (result.path("Targets correct").asInt(-1) > result.path("Targets checked").asInt(-1)
            || result.path("Targets checked").asInt(0) > review.proposals().size())
          throw new NumberFormatException();
      } catch (NumberFormatException invalid) {
        JOptionPane.showMessageDialog(
            parent,
            "Use nonnegative whole numbers. Correct targets cannot exceed targets checked or proposed.");
        continue;
      }
      result
          .put("revealed", previous.path("revealed").asText())
          .put("read", review.report().model())
          .put("recorded", Instant.now().toString())
          .put("notes", comment.getText().strip());
      pilot.set(review.version(), result);
      return true;
    }
    return false;
  }
}

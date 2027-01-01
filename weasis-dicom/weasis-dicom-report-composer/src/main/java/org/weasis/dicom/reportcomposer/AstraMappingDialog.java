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
import java.io.IOException;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import org.weasis.dicom.reportcomposer.AstraReview.Item;

/** Saving an exact wording pair is separate from approving this observation. */
final class AstraMappingDialog {
  private AstraMappingDialog() {}

  record Change(String replacement) {}

  static boolean compare(Component parent, AstraMappings.Key current, AstraSemantic.Match match) {
    var panel = new JPanel(new BorderLayout(0, 8));
    var fields = new JPanel(new java.awt.GridLayout(3, 1, 0, 6));
    fields.add(field("Current Astra observation", text(current.description(), false)));
    fields.add(field("Similar saved observation", text(match.example().description(), false)));
    fields.add(field("Your saved wording", text(match.wording(), false)));
    panel.add(fields);
    panel.add(
        new JLabel("Compare the meaning and details. Copying leaves the finding pending."),
        BorderLayout.SOUTH);
    Object[] options = {"Cancel", "Copy to draft"};
    return JOptionPane.showOptionDialog(
            parent,
            panel,
            "Local semantic suggestion",
            JOptionPane.DEFAULT_OPTION,
            JOptionPane.PLAIN_MESSAGE,
            null,
            options,
            options[0])
        == 1;
  }

  static Change edit(Component parent, Item item) {
    var panel = new JPanel(new BorderLayout(0, 8));
    var source = text(item.mappingKey().description(), false);
    var target =
        text(
            item.originalWording()
                ? java.util.Objects.requireNonNullElse(item.savedMapping(), "")
                : item.wording(),
            true);
    panel.add(field("Astra · exact match", source), BorderLayout.NORTH);
    panel.add(field("My wording · include any level, side and measurements needed", target));
    var hint =
        text(
            "Only this exam, location, observation, confidence and review group will match. "
                + "Both texts stay in your local library. Leave out patient identifiers. "
                + "Saving returns this finding to pending.",
            false);
    hint.setRows(3);
    panel.add(hint, BorderLayout.SOUTH);
    boolean exists = item.savedMapping() != null;
    Object[] options =
        exists
            ? new Object[] {"Cancel", "Delete mapping…", "Save mapping"}
            : new Object[] {"Cancel", "Save mapping"};
    while (true) {
      int choice =
          JOptionPane.showOptionDialog(
              parent,
              panel,
              "Map Astra wording",
              JOptionPane.DEFAULT_OPTION,
              JOptionPane.PLAIN_MESSAGE,
              null,
              options,
              options[0]);
      if (choice <= 0) return null;
      if (exists && choice == 1) {
        if (JOptionPane.showConfirmDialog(
                parent,
                "Delete this mapping and restore the default proposal for this finding?",
                "Delete mapping",
                JOptionPane.OK_CANCEL_OPTION)
            == JOptionPane.OK_OPTION) return new Change(null);
        continue;
      }
      String replacement = ComposerText.clean(target.getText());
      if (!replacement.isBlank() && !replacement.equals(item.source.original()))
        return new Change(replacement);
      JOptionPane.showMessageDialog(
          parent, "Enter your own wording, or cancel and accept Astra’s text as is.");
    }
  }

  static void library(
      Component parent, AstraMappings mappings, Consumer<AstraMappings.Key> removed) {
    Map<AstraMappings.Key, String> entries;
    try {
      entries = mappings.read();
    } catch (IOException error) {
      JOptionPane.showMessageDialog(
          parent, "The local mappings file could not be read. It has been left intact.");
      return;
    }
    if (entries.isEmpty()) {
      JOptionPane.showMessageDialog(
          parent,
          "No saved mappings. Select a finding and choose Map wording… to save a pair.\n"
              + (AstraEncoder.local().installed()
                  ? "Local semantic matching is installed."
                  : "Local semantic matching is unavailable."));
      return;
    }
    var panel = new JPanel(new BorderLayout(0, 8));
    var filter = new javax.swing.JTextField();
    var label = new JLabel("Search exam, location, Astra text or your wording");
    label.setLabelFor(filter);
    var search = new JPanel(new BorderLayout(0, 3));
    search.add(label, BorderLayout.NORTH);
    search.add(filter);
    panel.add(search, BorderLayout.NORTH);
    var keys = new ArrayList<AstraMappings.Key>();
    var rows = new DefaultListModel<String>();
    var list = new JList<>(rows);
    list.setVisibleRowCount(6);
    list.setFixedCellWidth(470);
    list.setSelectionMode(javax.swing.ListSelectionModel.SINGLE_SELECTION);
    var original = text("", false);
    var saved = text("", false);
    var compare = new JPanel(new java.awt.GridLayout(2, 1, 0, 6));
    compare.add(field("Astra", original));
    compare.add(field("My wording", saved));
    var center = new JPanel(new BorderLayout(0, 8));
    center.add(new JScrollPane(list), BorderLayout.NORTH);
    center.add(compare);
    panel.add(center);
    var delete = new JButton("Delete mapping…");
    panel.add(delete, BorderLayout.SOUTH);
    list.addListSelectionListener(
        event -> {
          int index = list.getSelectedIndex();
          var key = index < 0 ? null : keys.get(index);
          original.setText(key == null ? "" : key.description());
          saved.setText(key == null ? "" : entries.get(key));
          original.setCaretPosition(0);
          saved.setCaretPosition(0);
          delete.setEnabled(key != null);
        });
    Runnable update =
        () -> {
          list.clearSelection();
          rows.clear();
          keys.clear();
          String query = filter.getText().strip().toLowerCase(Locale.ROOT);
          entries.forEach(
              (key, value) -> {
                if ((key.description() + "\n" + value).toLowerCase(Locale.ROOT).contains(query)) {
                  keys.add(key);
                  rows.addElement(
                      key.exam() + "  ·  " + key.location() + "  ·  " + value.replace('\n', ' '));
                }
              });
          if (!rows.isEmpty()) list.setSelectedIndex(0);
          else original.setText("No matches.");
        };
    delete.addActionListener(
        e -> {
          if (list.getSelectedIndex() < 0) return;
          var key = keys.get(list.getSelectedIndex());
          if (JOptionPane.showConfirmDialog(
                  panel,
                  "Delete this wording pair? Existing edits and decisions will stay intact.",
                  "Delete mapping",
                  JOptionPane.OK_CANCEL_OPTION)
              != JOptionPane.OK_OPTION) return;
          try {
            mappings.replace(key, entries.get(key), null);
            entries.remove(key);
            removed.accept(key);
            update.run();
          } catch (IOException failure) {
            JOptionPane.showMessageDialog(
                panel,
                "Could not delete the mapping. Reopen Mappings to check the current version.");
          }
        });
    ComposerFormState.watch(filter, update);
    update.run();
    JOptionPane.showMessageDialog(parent, panel, "Saved mappings", JOptionPane.PLAIN_MESSAGE);
  }

  private static JTextArea text(String value, boolean editable) {
    var area = new JTextArea(value, 5, 48);
    area.setLineWrap(true);
    area.setWrapStyleWord(true);
    area.setEditable(editable);
    area.setCaretPosition(0);
    if (editable) ComposerTextEditing.install(area);
    else area.setOpaque(false);
    return area;
  }

  private static JScrollPane field(String title, JTextArea text) {
    var scroll = new JScrollPane(text);
    scroll.setBorder(BorderFactory.createTitledBorder(title));
    return scroll;
  }
}

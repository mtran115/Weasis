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
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import org.weasis.dicom.reportcomposer.AstraFeedback.Example;
import org.weasis.dicom.reportcomposer.AstraFeedback.Summary;

/** The only path from collected examples into the explicit local mappings library. */
final class AstraFeedbackDialog extends JPanel {
  private final AstraFeedback feedback;
  private final JLabel status = new JLabel();
  private final JTabbedPane tabs = new JTabbedPane();
  private final DefaultListModel<String> labels = new DefaultListModel<>();
  private final JList<String> list = new JList<>(labels);
  private final List<Example> examples = new ArrayList<>();
  private final JTextArea source = area(false);
  private final JTextArea wording = area(true);
  private final JButton save = new JButton("Save exact mapping…");
  private final JButton dismiss = new JButton("Dismiss");
  private final JButton clear = new JButton("Clear history…");
  private final JButton reload = new JButton("Refresh");
  private boolean busy;

  static void show(Component parent, AstraFeedback feedback) {
    var panel = new AstraFeedbackDialog(feedback);
    panel.load(feedback.summary(), "");
    JOptionPane.showMessageDialog(
        parent, panel, "Learning · Local AI Review", JOptionPane.PLAIN_MESSAGE);
  }

  AstraFeedbackDialog(AstraFeedback feedback) {
    super(new BorderLayout(0, 10));
    this.feedback = feedback;
    setPreferredSize(new Dimension(735, 485));
    var top = new JPanel(new BorderLayout(6, 0));
    top.add(status);
    top.add(reload, BorderLayout.EAST);
    add(top, BorderLayout.NORTH);
    add(tabs);
    var queue = new JPanel(new BorderLayout(0, 7));
    queue.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
    list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    list.setVisibleRowCount(4);
    list.addListSelectionListener(
        e -> {
          if (e.getValueIsAdjusting()) return;
          var pair = selected();
          source.setText(pair == null ? "" : pair.key().description());
          wording.setText(pair == null ? "" : pair.wording());
          source.setCaretPosition(0);
          wording.setCaretPosition(0);
          ComposerTextEditing.forgetHistory(wording);
          controls();
        });
    queue.add(new JScrollPane(list), BorderLayout.NORTH);
    var fields = new JPanel(new GridLayout(2, 1, 0, 4));
    fields.add(field("Astra observation", source));
    fields.add(field("My wording · check side, level, severity and measurements", wording));
    queue.add(fields);
    var actions = new JPanel(new BorderLayout(6, 0));
    actions.add(new JLabel("Save only reusable phrasing. Remove identifiers."));
    var buttons = new JPanel(new BorderLayout(5, 0));
    buttons.add(dismiss);
    buttons.add(save, BorderLayout.EAST);
    actions.add(buttons, BorderLayout.EAST);
    queue.add(actions, BorderLayout.SOUTH);
    tabs.addTab("Wording", queue);
    tabs.addTab("Review decisions", new JPanel());
    tabs.addTab("Key images", new JPanel());
    var footer = new JPanel(new BorderLayout(6, 0));
    footer.add(
        new JLabel(
            "Pending text expires after 5 days on cleanup. Approved mappings stay in Mappings."));
    footer.add(clear, BorderLayout.EAST);
    add(footer, BorderLayout.SOUTH);
    save.addActionListener(e -> approve());
    dismiss.addActionListener(e -> load(feedback.resolve(selected(), null), "Dismissed"));
    reload.addActionListener(e -> load(feedback.summary(), ""));
    clear.addActionListener(
        e -> {
          if (JOptionPane.showConfirmDialog(
                  this,
                  "Delete recorded feedback and pending pairs for all reads?\nSaved mappings, drafts and export preferences will remain.",
                  "Clear feedback history",
                  JOptionPane.OK_CANCEL_OPTION)
              == JOptionPane.OK_OPTION) load(feedback.clear(), "History cleared");
        });
  }

  private Example selected() {
    int index = list.getSelectedIndex();
    return index < 0 ? null : examples.get(index);
  }

  private void controls() {
    boolean active = !busy && selected() != null;
    list.setEnabled(!busy);
    wording.setEditable(active);
    dismiss.setEnabled(active);
    save.setEnabled(active);
    clear.setEnabled(!busy);
    reload.setEnabled(!busy);
  }

  private void approve() {
    var pair = selected();
    String target = ComposerText.clean(wording.getText());
    if (!pair.accepts(target)) {
      JOptionPane.showMessageDialog(this, "Enter your preferred wording first.");
      return;
    }
    var confirm = area(false);
    confirm.setColumns(50);
    confirm.setRows(10);
    confirm.setText(pair.key().description() + "\n\nProposed wording\n" + target);
    confirm.setCaretPosition(0);
    Object[] choices = {"Cancel", "Save mapping"};
    var prompt =
        new Object[] {
          new JScrollPane(confirm),
          "I verified the meaning and removed identifiers. Use as a pending suggestion for future matches."
        };
    if (JOptionPane.showOptionDialog(
            this,
            prompt,
            "Approve local wording pair",
            JOptionPane.DEFAULT_OPTION,
            JOptionPane.PLAIN_MESSAGE,
            null,
            choices,
            choices[0])
        == 1) load(feedback.resolve(pair, target), "Saved for future reads");
  }

  private void load(CompletableFuture<Summary> request, String note) {
    busy = true;
    controls();
    status.setText("Checking local feedback…");
    request.whenCompleteAsync(
        (summary, error) -> {
          busy = false;
          if (error != null) {
            status.setText("Check Mappings for conflicts or refresh local history.");
            controls();
            return;
          }
          render(summary, note);
        },
        SwingUtilities::invokeLater);
  }

  void render(Summary summary, String note) {
    status.setText(
        (note.isBlank() ? "" : note + "   ·   ")
            + summary.reads().size()
            + (summary.reads().size() == 1 ? " read   ·   " : " reads   ·   ")
            + summary.candidates().size()
            + (summary.candidates().size() == 1 ? " pending pair" : " pending pairs")
            + (summary.unreadable() > 0 ? "   ·   " + summary.unreadable() + " unreadable" : ""));
    list.clearSelection();
    labels.clear();
    examples.clear();
    summary.candidates().entrySet().stream()
        .sorted(
            Map.Entry.<Example, Integer>comparingByValue()
                .reversed()
                .thenComparing(e -> e.getKey().key().description()))
        .forEach(
            e -> {
              var pair = e.getKey();
              examples.add(pair);
              labels.addElement(
                  e.getValue()
                      + "×   ·   "
                      + pair.key().exam()
                      + "   ·   "
                      + pair.key().location()
                      + "   ·   "
                      + pair.wording().replace('\n', ' '));
            });
    if (examples.isEmpty()) {
      source.setText("Accepted edits to single observations will appear here for your review.");
      wording.setText("");
    } else list.setSelectedIndex(0);
    tabs.setTitleAt(0, "Wording (" + examples.size() + ")");
    var decisions = new TreeMap<String, int[]>();
    var images = new TreeMap<String, Integer>();
    var totals = new TreeMap<String, Integer>();
    var groups = new TreeMap<String, String>();
    for (var read : summary.reads()) {
      for (var row : read.rows().values()) {
        String label =
            read.exam()
                + " · "
                + row.topic()
                + " · "
                + row.confidence()
                + (row.alsoCheck() ? " · also check" : "");
        var counts = decisions.computeIfAbsent(label, k -> new int[6]);
        counts[row.outcome().ordinal()]++;
      }
      for (var image : read.images().values()) {
        String group = read.exam() + "   ·   " + image.proposed();
        totals.merge(group, 1, Integer::sum);
        String key = group + "   ·   " + image.action();
        if (image.replaced()) key += " → " + image.selected();
        groups.put(key, group);
        images.merge(key, 1, Integer::sum);
      }
    }
    var rows =
        model(
            "Exam · term · confidence",
            "As shown",
            "Edited",
            "Original",
            "Severity",
            "Rejected",
            "Deferred");
    decisions.forEach(
        (key, v) -> rows.addRow(new Object[] {key, v[0], v[1], v[2], v[3], v[4], v[5]}));
    var views = model("Exam · proposed series/image · decision", "Count", "Total");
    images.forEach((key, v) -> views.addRow(new Object[] {key, v, totals.get(groups.get(key))}));
    tabs.setComponentAt(
        1,
        table(
            rows,
            315,
            "Terms come from the source text. Rejection alone cannot establish a false positive."));
    tabs.setComponentAt(
        2,
        table(
            views,
            565,
            "Total counts all decisions for this exam and proposed view. Arrow edits stay local to the case."));
    controls();
  }

  private static DefaultTableModel model(String... columns) {
    return new DefaultTableModel(columns, 0) {
      @Override
      public boolean isCellEditable(int row, int column) {
        return false;
      }

      @Override
      public Class<?> getColumnClass(int column) {
        return column == 0 ? String.class : Integer.class;
      }
    };
  }

  private static JPanel table(DefaultTableModel model, int width, String hint) {
    var table = new JTable(model);
    table.setAutoCreateRowSorter(true);
    table.getColumnModel().getColumn(0).setPreferredWidth(width);
    table.setRowHeight(Math.max(23, table.getRowHeight()));
    var panel = new JPanel(new BorderLayout(0, 8));
    panel.add(new JScrollPane(table));
    panel.add(new JLabel(hint), BorderLayout.SOUTH);
    return panel;
  }

  private static JTextArea area(boolean editable) {
    var area = new JTextArea();
    area.setEditable(editable);
    area.setLineWrap(true);
    area.setWrapStyleWord(true);
    return editable ? ComposerTextEditing.install(area) : area;
  }

  private static JScrollPane field(String label, JTextArea area) {
    var scroll = new JScrollPane(area);
    scroll.setBorder(BorderFactory.createTitledBorder(label));
    return scroll;
  }
}

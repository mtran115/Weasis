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
import java.awt.FlowLayout;
import java.util.ArrayDeque;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import org.weasis.dicom.reportcomposer.AstraInbox.Study;
import org.weasis.dicom.reportcomposer.AstraInboxMonitor.Result;

/** A fixed selection of inbox versions. New arrivals never join an import in progress. */
final class AstraImportPanel extends JPanel {
  private final AstraInboxMonitor monitor;
  private final AstraInboxMonitor.Opener opener;
  private final Runnable listener = this::refresh;
  private final List<Item> items;
  private final ArrayDeque<Item> pending = new ArrayDeque<>();
  private final JButton all = new JButton("Select all ready");
  private final JButton clear = new JButton("Clear");
  private final JButton start = new JButton("Import selected");
  private final JButton stop = new JButton("Stop after current");
  private final JButton prepare = new JButton("Prepare imported…");
  private final JLabel totals = new JLabel();
  private final JLabel hint = new JLabel();
  private final Model model = new Model();
  private final JTable table;
  private List<Study> handoff = List.of();
  private Item current;
  private boolean closed;
  private boolean stopped;
  private int total;

  private static final class Item {
    final Study study;
    boolean checked;
    Result result;

    Item(Study study) {
      this.study = study;
    }
  }

  private boolean available(Item item) {
    return !stopped
        && item.result != Result.IMPORTED
        && monitor.view().studies().contains(item.study);
  }

  private boolean verified(Item item) {
    return !stopped && item.result == Result.IMPORTED && monitor.verified(item.study);
  }

  private String status(Item item) {
    if (stopped) return "Watch stopped";
    if (current == item) return "Importing…";
    if (verified(item)) return "Verified";
    if (!available(item)) return "Source changed";
    if (item.result == Result.FAILED) return "Check import";
    if (item.result == Result.CHANGED) return "Check files";
    return item.study.state().label;
  }

  private final class Model extends AbstractTableModel {
    final String[] columns = {"Pick", "Study", "Exam", "Series", "Frames", "Status"};

    public int getColumnCount() {
      return columns.length;
    }

    public int getRowCount() {
      return items.size();
    }

    public String getColumnName(int col) {
      return columns[col];
    }

    public Class<?> getColumnClass(int col) {
      return col == 0 ? Boolean.class : String.class;
    }

    public boolean isCellEditable(int row, int col) {
      return col == 0 && current == null && !closed && available(items.get(row));
    }

    public void setValueAt(Object value, int row, int col) {
      if (!isCellEditable(row, col)) return;
      items.get(row).checked = Boolean.TRUE.equals(value);
      refresh();
    }

    public Object getValueAt(int row, int col) {
      var item = items.get(row);
      var s = item.study;
      return switch (col) {
        case 0 -> item.checked;
        case 1 -> s.hash().substring(0, 10);
        case 2 -> s.exam().toString();
        case 3 -> String.valueOf(s.series());
        case 4 -> String.valueOf(s.frames());
        case 5 -> status(item);
        default -> throw new IndexOutOfBoundsException();
      };
    }
  }

  static void show(
      Component parent,
      AstraInboxMonitor monitor,
      AstraInboxMonitor.Opener opener,
      Consumer<List<Study>> prepare) {
    var panel = new AstraImportPanel(monitor, opener);
    List<Study> handoff;
    try {
      JOptionPane.showOptionDialog(
          parent,
          panel,
          "Import MRI batch  ·  Watched folder",
          JOptionPane.DEFAULT_OPTION,
          JOptionPane.PLAIN_MESSAGE,
          null,
          new String[] {"Close"},
          "Close");
      handoff = panel.handoff;
    } finally {
      panel.close();
    }
    if (!handoff.isEmpty()) prepare.accept(handoff);
  }

  AstraImportPanel(AstraInboxMonitor monitor, AstraInboxMonitor.Opener opener) {
    super(new BorderLayout(0, 12));
    this.monitor = monitor;
    this.opener = opener;
    items = monitor.view().studies().stream().filter(Study::available).map(Item::new).toList();
    var top = new JPanel(new BorderLayout(0, 8));
    top.add(
        new JLabel(
            "Choose ready downloads. Imports add images to DICOM Explorer without opening patient tabs."),
        BorderLayout.NORTH);
    var buttons = new JPanel(new FlowLayout(FlowLayout.LEADING, 5, 0));
    for (var button : List.of(all, clear, start, stop)) buttons.add(button);
    top.add(buttons, BorderLayout.WEST);
    totals.setHorizontalAlignment(SwingConstants.TRAILING);
    top.add(totals);
    add(top, BorderLayout.NORTH);
    table = new JTable(model);
    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.setRowHeight(30);
    table.getAccessibleContext().setAccessibleName("Ready MRI downloads");
    table.getTableHeader().setReorderingAllowed(false);
    int[] widths = {50, 130, 185, 75, 85, 165};
    for (int i = 0; i < widths.length; i++)
      table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
    var checkbox = table.getDefaultRenderer(Boolean.class);
    var blank = new javax.swing.table.DefaultTableCellRenderer();
    table
        .getColumnModel()
        .getColumn(0)
        .setCellRenderer(
            (t, value, selected, focus, row, col) ->
                available(items.get(row))
                    ? checkbox.getTableCellRendererComponent(t, value, selected, focus, row, col)
                    : blank.getTableCellRendererComponent(t, "", selected, focus, row, col));
    table
        .getColumnModel()
        .getColumn(5)
        .setCellRenderer(
            new javax.swing.table.DefaultTableCellRenderer() {
              @Override
              public Component getTableCellRendererComponent(
                  JTable t, Object value, boolean selected, boolean focus, int row, int col) {
                super.getTableCellRendererComponent(t, value, selected, focus, row, col);
                if (!selected) {
                  var item = items.get(row);
                  String key =
                      verified(item)
                          ? "Actions.Green"
                          : current == item
                              ? "Actions.Blue"
                              : item.result != null || !available(item) ? "Actions.Yellow" : null;
                  var color = key == null ? null : UIManager.getColor(key);
                  if (color != null && t.getBackground().getRed() < 128) color = color.brighter();
                  setForeground(color == null ? t.getForeground() : color);
                }
                return this;
              }
            });
    var scroll = new JScrollPane(table);
    scroll.setPreferredSize(new Dimension(760, 250));
    add(scroll);
    var footer = new JPanel(new BorderLayout(10, 0));
    footer.add(hint);
    footer.add(prepare, BorderLayout.EAST);
    add(footer, BorderLayout.SOUTH);
    all.addActionListener(e -> choose(true));
    clear.addActionListener(e -> choose(false));
    start.addActionListener(
        e -> {
          if (current != null || monitor.busy() || closed) return;
          for (var item : items) if (item.checked && available(item)) pending.add(item);
          total = pending.size();
          advance();
        });
    stop.addActionListener(
        e -> {
          pending.clear();
          refresh();
        });
    prepare.addActionListener(
        e -> {
          if (current != null || monitor.busy() || closed) return;
          handoff = verifiedStudies();
          var dialog = SwingUtilities.getWindowAncestor(this);
          if (dialog != null && !handoff.isEmpty()) dialog.dispose();
        });
    monitor.listen(listener);
    refresh();
  }

  List<Study> verifiedStudies() {
    return items.stream().filter(this::verified).map(item -> item.study).toList();
  }

  private void choose(boolean value) {
    for (var item : items) item.checked = value && available(item);
    refresh();
  }

  private void advance() {
    if (closed || stopped) return;
    while (!pending.isEmpty()) {
      var item = pending.remove();
      if (!available(item)) {
        item.checked = false;
        item.result = Result.CHANGED;
        continue;
      }
      current = item;
      int index = items.indexOf(item);
      table.setRowSelectionInterval(index, index);
      table.scrollRectToVisible(table.getCellRect(index, 1, true));
      monitor.open(
          item.study,
          opener,
          result -> {
            if (closed || stopped) return;
            item.result = result;
            item.checked = false;
            current = null;
            advance();
          });
      return;
    }
    refresh();
  }

  private void refresh() {
    if (closed) return;
    if (monitor.root() == null) {
      stopped = true;
      current = null;
      pending.clear();
    }
    for (var item : items) if (!available(item)) item.checked = false;
    int verified = verifiedStudies().size();
    long checked = items.stream().filter(item -> item.checked).count();
    boolean idle = current == null && !stopped;
    all.setEnabled(idle && items.stream().anyMatch(item -> !item.checked && available(item)));
    clear.setEnabled(idle && checked > 0);
    start.setEnabled(idle && !monitor.busy() && checked > 0);
    stop.setEnabled(current != null && !pending.isEmpty());
    prepare.setEnabled(idle && !monitor.busy() && verified > 0);
    totals.setText(
        current == null
            ? checked + " checked   ·   " + verified + " verified"
            : (pending.isEmpty()
                    ? "Finishing…"
                    : "Importing " + (total - pending.size()) + " of " + total)
                + "   ·   "
                + verified
                + " verified");
    if (stopped) hint.setText("Monitoring stopped. Reopen the batch after choosing a folder.");
    else if (current != null)
      hint.setText("Closing stops after this study. The original files stay in place.");
    else if (items.stream().anyMatch(i -> (i.result != null || !available(i)) && !verified(i)))
      hint.setText("Check flagged rows in the worklist. Only verified studies can continue.");
    else if (verified > 0)
      hint.setText("Prepare verified studies locally. Each paid request still needs approval.");
    else hint.setText("Imports stay local. Reopen this list to include new arrivals.");
    if (!items.isEmpty()) model.fireTableRowsUpdated(0, items.size() - 1);
  }

  void close() {
    closed = true;
    pending.clear();
    monitor.remove(listener);
  }
}

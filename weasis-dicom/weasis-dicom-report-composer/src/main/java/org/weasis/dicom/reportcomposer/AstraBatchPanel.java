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
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;

/** An in-memory preparation session. Leaving the dialog never approves a packet. */
final class AstraBatchPanel extends JPanel {
  private final AstraBatch batch;
  private final AstraBatch.Preview preview;
  private AstraQueue.View view;
  private final AstraQueue queue;
  private final List<Item> items;
  private final ArrayDeque<Item> pending = new ArrayDeque<>();
  private final JComboBox<AstraRead.Mode> mode = new JComboBox<>(AstraRead.Mode.values());
  private final JButton prepare = new JButton("Prepare locally");
  private final JButton stop = new JButton("Stop after current");
  private final JButton review = new JButton("Preview selected…");
  private final JLabel totals = new JLabel();
  private final JLabel hint = new JLabel();
  private final Model model = new Model();
  private final JTable table;
  private boolean busy;
  private boolean closed;
  private int count;

  private static final class Item {
    final AstraBatch.Target target;
    final String previous;
    boolean checked;
    String status = "Available";
    String problem;
    AstraBatch.Packet packet;
    boolean queued;
    boolean seen;

    Item(AstraBatch.Target target, AstraQueue.View view) {
      this.target = target;
      previous =
          view.entries().stream()
              .filter(e -> e.matches(target.key()))
              .findFirst()
              .map(e -> e.state().label)
              .orElse("—");
    }

    boolean available() {
      return packet == null && !queued;
    }
  }

  private final class Model extends AbstractTableModel {
    private final String[] columns = {
      "Pick",
      "Study",
      "Exam",
      "Frames",
      "Last job",
      "Preparation",
      "Mode",
      "Images",
      "Excluded",
      "Reserve"
    };

    public int getRowCount() {
      return items.size();
    }

    public int getColumnCount() {
      return columns.length;
    }

    public String getColumnName(int col) {
      return columns[col];
    }

    public Class<?> getColumnClass(int col) {
      return col == 0 ? Boolean.class : String.class;
    }

    public boolean isCellEditable(int row, int col) {
      return col == 0 && !busy && items.get(row).available();
    }

    public void setValueAt(Object value, int row, int col) {
      if (!isCellEditable(row, col)) return;
      items.get(row).checked = Boolean.TRUE.equals(value);
      fireTableCellUpdated(row, col);
      refresh();
    }

    public Object getValueAt(int row, int col) {
      var item = items.get(row);
      var p = item.packet;
      return switch (col) {
        case 0 -> item.checked;
        case 1 -> item.target.label();
        case 2 -> item.target.exam().toString();
        case 3 -> String.valueOf(item.target.frames());
        case 4 -> item.previous;
        case 5 -> item.status;
        case 6 -> p == null ? "—" : p.snapshot().mode().label;
        case 7 -> p == null ? "—" : Integer.toString(p.images());
        case 8 -> p == null ? "—" : Integer.toString(p.excluded());
        case 9 -> p == null ? "—" : "$" + AstraQueuePanel.money(p.reserve());
        default -> throw new IndexOutOfBoundsException();
      };
    }
  }

  static void show(
      Component parent,
      AstraBatch batch,
      List<AstraBatch.Target> targets,
      AstraRead.Mode mode,
      AstraQueue queue,
      Consumer<Path> folder,
      boolean preselect) {
    var owner = new JPanel(new BorderLayout());
    var panel =
        new AstraBatchPanel(
            batch,
            targets,
            mode,
            queue,
            (target, study, prior, view) ->
                AstraPreview.confirm(
                    owner,
                    study,
                    folder,
                    prior,
                    view,
                    "Study " + target.label() + "  ·  " + target.exam()));
    if (preselect) {
      for (var item : panel.items) item.checked = true;
      panel.refresh();
    }
    owner.add(panel);
    panel.showDialog(parent, owner);
  }

  private void showDialog(Component parent, JPanel owner) {
    Consumer<AstraQueue.Entry> update =
        e -> {
          view = queue.view();
          refresh();
        };
    queue.listen(update);
    try {
      JOptionPane.showOptionDialog(
          parent,
          owner,
          "Prepare MRI batch  ·  Local research",
          JOptionPane.DEFAULT_OPTION,
          JOptionPane.PLAIN_MESSAGE,
          null,
          new String[] {"Close"},
          "Close");
    } finally {
      queue.remove(update);
      close();
    }
  }

  AstraBatchPanel(
      AstraBatch batch,
      List<AstraBatch.Target> targets,
      AstraRead.Mode initial,
      AstraQueue queue,
      AstraBatch.Preview preview) {
    super(new BorderLayout(0, 12));
    this.batch = batch;
    this.preview = preview;
    this.queue = queue;
    view = queue.view();
    items = targets.stream().map(t -> new Item(t, view)).toList();
    table = new JTable(model);
    table.setRowHeight(30);
    var checkbox = table.getDefaultRenderer(Boolean.class);
    var emptyCell = new javax.swing.table.DefaultTableCellRenderer();
    table
        .getColumnModel()
        .getColumn(0)
        .setCellRenderer(
            (t, value, selected, focus, row, col) ->
                items.get(row).available()
                    ? checkbox.getTableCellRendererComponent(t, value, selected, focus, row, col)
                    : emptyCell.getTableCellRendererComponent(t, "", selected, focus, row, col));
    table
        .getColumnModel()
        .getColumn(5)
        .setCellRenderer(
            new javax.swing.table.DefaultTableCellRenderer() {
              @Override
              public Component getTableCellRendererComponent(
                  JTable t, Object value, boolean selected, boolean focus, int row, int col) {
                super.getTableCellRendererComponent(t, value, selected, focus, row, col);
                var item = items.get(row);
                setToolTipText(item.problem);
                if (!selected) setForeground(t.getForeground());
                if (!selected && (item.problem != null || item.packet != null && !item.seen)) {
                  var color =
                      UIManager.getColor(item.problem != null ? "Actions.Yellow" : "Actions.Green");
                  if (color != null)
                    setForeground(t.getBackground().getRed() < 128 ? color.brighter() : color);
                }
                return this;
              }
            });
    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.getTableHeader().setReorderingAllowed(false);
    table.getAccessibleContext().setAccessibleName("Loaded MRI studies for local preparation");
    int[] widths = {42, 108, 150, 62, 124, 135, 115, 65, 74, 80};
    for (int i = 0; i < widths.length; i++)
      table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
    table
        .getSelectionModel()
        .addListSelectionListener(
            e -> {
              if (!e.getValueIsAdjusting()) {
                if (!busy && selected() != null) {
                  var problem = selected().problem;
                  hint.setText(
                      problem == null
                          ? "Check a study to prepare it, or select a prepared row to preview it."
                          : problem);
                }
                refresh();
              }
            });
    var header = new JPanel(new BorderLayout(0, 9));
    header.add(
        new JLabel(
            "Choose loaded MRIs. Verify exam templates in Compose. Each paid request requires its own preview and approval."),
        BorderLayout.NORTH);
    var bar = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
    bar.add(new JLabel("Mode for checked studies"));
    mode.setSelectedItem(initial);
    mode.getAccessibleContext().setAccessibleName("Mode for checked studies");
    bar.add(mode);
    bar.add(prepare);
    bar.add(stop);
    header.add(bar);
    add(header, BorderLayout.NORTH);
    var scroll = new JScrollPane(table);
    scroll.setPreferredSize(new Dimension(960, 260));
    add(scroll);
    var footer = new JPanel(new BorderLayout(12, 8));
    footer.add(totals);
    footer.add(review, BorderLayout.EAST);
    hint.setText(
        "Preparation saves packets locally. Closing ends this selection. Approved jobs continue in the worklist.");
    footer.add(hint, BorderLayout.SOUTH);
    add(footer, BorderLayout.SOUTH);
    prepare.addActionListener(
        e -> {
          for (var item : items) if (item.checked && item.available()) pending.add(item);
          count = pending.size();
          prepareNext();
        });
    stop.addActionListener(
        e -> {
          pending.clear();
          hint.setText("Finishing this study. Remaining choices will stay checked.");
          refresh();
        });
    review.addActionListener(e -> previewSelected());
    refresh();
  }

  void close() {
    closed = true;
    pending.clear();
  }

  private Item selected() {
    int i = table.getSelectedRow();
    return i < 0 ? null : items.get(i);
  }

  private void select(Item item) {
    int row = items.indexOf(item);
    table.setRowSelectionInterval(row, row);
    table.scrollRectToVisible(table.getCellRect(row, 1, true));
  }

  private void refresh() {
    if (closed) return;
    long chosen = items.stream().filter(i -> i.checked).count();
    var ready = items.stream().filter(i -> i.packet != null && !i.queued).toList();
    long reserve = ready.stream().mapToLong(i -> i.packet.reserve()).sum();
    double estimate =
        ready.stream()
            .mapToDouble(i -> AstraRead.cost(i.packet.snapshot().estimatedTokens(), 25000))
            .sum();
    totals.setText(
        chosen
            + " checked   ·   "
            + ready.size()
            + " local   ·   "
            + String.format(java.util.Locale.ROOT, "~$%.2f at 25k output tokens each", estimate)
            + "   ·   Reserve $"
            + AstraQueuePanel.money(reserve)
            + "   ·   Today $"
            + AstraQueuePanel.money(view.used())
            + (view.limit() == 0 ? "  (no limit)" : " / $" + AstraQueuePanel.money(view.limit()))
            + (view.paused() ? "   ·   Paused" : "")
            + (view.limit() > 0 && reserve + view.used() > view.limit()
                ? "   ·   Over limit"
                : ""));
    mode.setEnabled(!busy);
    prepare.setEnabled(!busy && chosen > 0);
    stop.setEnabled(busy && !pending.isEmpty());
    var row = selected();
    review.setEnabled(!busy && row != null && row.packet != null && !row.queued);
  }

  private void prepareNext() {
    if (closed) return;
    if (pending.isEmpty()) {
      busy = false;
      items.stream()
          .filter(i -> i.packet != null && !i.queued && !i.seen)
          .findFirst()
          .ifPresent(this::select);
      hint.setText(
          items.stream().anyMatch(i -> i.problem != null)
              ? "Select a failed row for details. You can still preview the other packets."
              : "Preview one study at a time. Keep it local or approve one request. The next unreviewed packet will be selected.");
      refresh();
      return;
    }
    var item = pending.remove();
    var selectedMode = (AstraRead.Mode) mode.getSelectedItem();
    busy = true;
    item.status = "Preparing…";
    item.problem = null;
    select(item);
    hint.setText(
        "Preparing "
            + (count - pending.size())
            + " of "
            + count
            + " locally. No requests are submitted by this step.");
    update(item);
    new SwingWorker<AstraBatch.Packet, Void>() {
      protected AstraBatch.Packet doInBackground() throws IOException {
        return batch.prepare(item.target, selectedMode);
      }

      protected void done() {
        if (closed) return;
        try {
          item.packet = get();
          item.seen = false;
          item.status = "Ready to preview";
        } catch (ExecutionException e) {
          item.status = "Check study";
          item.problem =
              e.getCause() instanceof AstraStudy.PreparationIssue error
                  ? error.getMessage().split("\n", 2)[0]
                  : "Check image rendering and local storage. Open this study in AI Review for details.";
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          item.status = "Stopped";
          pending.clear();
        }
        item.checked = false;
        update(item);
        prepareNext();
      }
    }.execute();
  }

  private void update(Item item) {
    int row = items.indexOf(item);
    model.fireTableRowsUpdated(row, row);
    refresh();
  }

  private void previewSelected() {
    var item = selected();
    if (busy || closed || item == null || item.packet == null || item.queued) return;
    busy = true;
    hint.setText("Verifying this packet against the loaded study…");
    refresh();
    new SwingWorker<AstraStudy, Void>() {
      protected AstraStudy doInBackground() throws IOException {
        return batch.open(item.packet);
      }

      protected void done() {
        if (closed) return;
        try {
          var study = get();
          select(item);
          item.queued = batch.review(item.packet, study, preview);
          view = queue.view();
          item.seen = true;
          item.status = item.queued ? "Approved" : "Kept local";
          hint.setText(
              item.queued
                  ? "One request approved. Track its status in the worklist."
                  : "Kept locally. You can preview this packet again during this session.");
          items.stream()
              .filter(i -> i.packet != null && !i.seen)
              .findFirst()
              .ifPresent(AstraBatchPanel.this::select);
        } catch (ExecutionException changed) {
          item.packet = null;
          item.status = "Check study";
          item.problem =
              "Unable to verify this packet. Check the loaded images and prepare it again.";
          hint.setText(item.problem);
        } catch (IOException refused) {
          hint.setText(refused.getMessage());
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          hint.setText("Preview interrupted.");
        } finally {
          busy = false;
          update(item);
        }
      }
    }.execute();
  }
}

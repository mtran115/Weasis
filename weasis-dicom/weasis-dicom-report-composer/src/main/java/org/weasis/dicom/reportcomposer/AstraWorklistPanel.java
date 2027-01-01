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
import java.awt.Font;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import org.weasis.dicom.reportcomposer.AstraQueue.Entry;
import org.weasis.dicom.reportcomposer.AstraQueue.State;
import org.weasis.dicom.reportcomposer.AstraWorklist.Filter;
import org.weasis.dicom.reportcomposer.AstraWorklist.Row;

/** One live study list. The selected attempt owns its own status, cost and actions. */
final class AstraWorklistPanel extends JPanel {
  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("MMM d HH:mm").withZone(ZoneId.systemDefault());
  private final AstraInboxMonitor monitor;
  private final AstraQueue queue;
  private final String current;
  private final AstraInboxPanel folders;
  private final AstraQueuePanel controls;
  private final Map<Filter, JToggleButton> filters = new EnumMap<>(Filter.class);
  private final JButton next = new JButton("Open next ready");
  private final JButton open = new JButton("Open study");
  private final JButton cancel = new JButton("Cancel request");
  private final JButton mark = new JButton("Mark reviewed");
  private final JComboBox<Attempt> attempts = new JComboBox<>();
  private final JLabel note = new JLabel();
  private final DefaultTableModel model =
      new DefaultTableModel(
          new String[] {
            "Activity",
            "Study",
            "Exam",
            "Series / frames",
            "Local images",
            "Latest request",
            "Mode",
            "Est. USD"
          },
          0) {
        @Override
        public boolean isCellEditable(int r, int c) {
          return false;
        }
      };
  private final JTable table = new JTable(model);
  private Filter filter = Filter.ALL;
  private List<Row> rows = List.of();
  private boolean updating;
  private boolean queueEnabled;

  private record Attempt(Entry entry, String label) {
    @Override
    public String toString() {
      return label;
    }
  }

  interface Actions {
    void load(AstraInbox.Import staged, Consumer<Boolean> finished, Entry read);

    java.util.Set<String> loadedStudies();

    void loadQuietly(AstraInbox.Import staged, Consumer<Boolean> finished);

    void batch(Component parent, List<AstraInbox.Study> imported);

    void open(String hash, Entry read);
  }

  static void show(
      Component parent,
      AstraInboxMonitor monitor,
      AstraQueue queue,
      String activeKey,
      Actions actions) {
    var panel = new AstraWorklistPanel(monitor, queue, activeKey, actions);
    Runnable refresh = panel::refresh;
    Consumer<Entry> changed = e -> panel.refresh();
    monitor.listen(refresh);
    queue.listen(changed);
    try {
      JOptionPane.showOptionDialog(
          parent,
          panel,
          "MRI preread worklist",
          JOptionPane.DEFAULT_OPTION,
          JOptionPane.PLAIN_MESSAGE,
          null,
          new String[] {"Close"},
          "Close");
    } finally {
      queue.remove(changed);
      monitor.remove(refresh);
    }
  }

  AstraWorklistPanel(
      AstraInboxMonitor monitor, AstraQueue queue, String activeKey, Actions actions) {
    super(new BorderLayout(0, 12));
    this.monitor = monitor;
    this.queue = queue;
    current = activeKey == null ? "" : AiReports.hash(activeKey);
    folders =
        new AstraInboxPanel(
            monitor,
            () ->
                AstraImportPanel.show(
                    this, monitor, actions::loadQuietly, items -> actions.batch(this, items)));
    controls = new AstraQueuePanel(queue);
    var top = new JPanel(new BorderLayout(0, 6));
    var choices = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
    var group = new ButtonGroup();
    for (var option : Filter.values()) {
      var button = new JToggleButton(option.label, option == filter);
      button.addActionListener(
          e -> {
            filter = option;
            refresh();
          });
      filters.put(option, button);
      group.add(button);
      choices.add(button);
    }
    var header = new JPanel(new BorderLayout(6, 0));
    header.add(choices);
    var batch = new JButton("Prepare batch…");
    batch.setToolTipText(
        "Choose loaded MRIs for local preparation. Each paid request needs separate review.");
    batch.addActionListener(e -> actions.batch(this, List.of()));
    var quick = new JPanel(new FlowLayout(FlowLayout.TRAILING, 4, 0));
    quick.add(batch);
    quick.add(next);
    header.add(quick, BorderLayout.EAST);
    top.add(folders, BorderLayout.NORTH);
    top.add(controls);
    top.add(header, BorderLayout.SOUTH);
    add(top, BorderLayout.NORTH);
    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.setRowHeight(31);
    table.putClientProperty(
        "FlatLaf.style",
        "selectionInactiveBackground: $Table.selectionBackground; selectionInactiveForeground: $Table.selectionForeground");
    table.getTableHeader().setReorderingAllowed(false);
    table.getAccessibleContext().setAccessibleName("MRI studies and latest preread status");
    int[] widths = {106, 117, 144, 108, 136, 158, 119, 72};
    for (int i = 0; i < widths.length; i++)
      table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
    table
        .getColumnModel()
        .getColumn(5)
        .setCellRenderer(
            new DefaultTableCellRenderer() {
              @Override
              public Component getTableCellRendererComponent(
                  JTable t, Object value, boolean selected, boolean focus, int r, int c) {
                var cell = super.getTableCellRendererComponent(t, value, selected, focus, r, c);
                var row = rows.get(r);
                cell.setFont(t.getFont().deriveFont(row.ready() ? Font.BOLD : Font.PLAIN));
                if (!selected) {
                  String key =
                      row.matches(Filter.ATTENTION)
                          ? "Actions.Yellow"
                          : row.ready()
                              ? "Actions.Green"
                              : row.matches(Filter.ACTIVE) ? "Actions.Blue" : null;
                  var color = key == null ? null : UIManager.getColor(key);
                  if (color != null && t.getBackground().getRed() < 128) color = color.brighter();
                  cell.setForeground(color == null ? t.getForeground() : color);
                }
                return cell;
              }
            });
    table
        .getSelectionModel()
        .addListSelectionListener(
            e -> {
              if (!e.getValueIsAdjusting() && !updating) history(null);
            });
    table.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseClicked(MouseEvent e) {
            if (e.getClickCount() == 2
                && SwingUtilities.isLeftMouseButton(e)
                && table.rowAtPoint(e.getPoint()) >= 0) open.doClick();
          }
        });
    var scroll = new JScrollPane(table);
    scroll.setPreferredSize(new Dimension(960, 292));
    add(scroll);
    var footer = new JPanel(new BorderLayout(0, 8));
    var toolbar = new JPanel(new BorderLayout(8, 0));
    var buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 6, 0));
    buttons.add(cancel);
    buttons.add(mark);
    buttons.add(open);
    toolbar.add(new JLabel("Read history"), BorderLayout.WEST);
    attempts.getAccessibleContext().setAccessibleName("Read history");
    toolbar.add(attempts);
    toolbar.add(buttons, BorderLayout.EAST);
    footer.add(toolbar, BorderLayout.NORTH);
    footer.add(note);
    add(footer, BorderLayout.SOUTH);
    attempts.addActionListener(
        e -> {
          if (!updating) selection();
        });
    mark.setToolTipText(
        "Tracks this read in the worklist only. No findings are accepted or exported.");
    mark.addActionListener(
        e -> {
          var selected = attempt();
          if (selected != null) change(() -> queue.markReviewed(selected, !selected.reviewed()));
        });
    cancel.addActionListener(
        e -> {
          var selected = attempt();
          if (selected != null) change(() -> queue.cancel(selected.job().packet()));
        });
    open.addActionListener(e -> open(selected(), attempt(), actions));
    next.setToolTipText(
        "Open the next unreviewed result with a unique loaded study in Weasis, across all filters.");
    next.addActionListener(
        e -> {
          var row = AstraWorklist.next(rows, current, actions.loadedStudies()::contains);
          if (row != null) open(row, row.latest(), actions);
          else
            note.setText(
                "No other ready study is loaded uniquely in Weasis. Reopen its original DICOM folder.");
        });
    refresh();
  }

  private void open(Row row, Entry attempt, Actions actions) {
    if (row == null || row.held()) return;
    var read = row.saved(attempt) ? attempt : null;
    if (row.needsImport()) {
      monitor.open(
          row.local(),
          (staged, done) -> {
            var window = SwingUtilities.getWindowAncestor(this);
            if (window == null || !window.isShowing()) {
              Thread.startVirtualThread(() -> AiPacketExporter.deleteRecursively(staged.folder()));
              done.accept(false);
              return;
            }
            window.dispose();
            actions.load(staged, done, read);
          });
    } else {
      var window = SwingUtilities.getWindowAncestor(this);
      if (window != null) window.dispose();
      actions.open(row.hash(), read);
    }
  }

  @FunctionalInterface
  private interface Update {
    void run() throws IOException;
  }

  private void change(Update update) {
    try {
      update.run();
    } catch (IOException failure) {
      JOptionPane.showMessageDialog(this, failure.getMessage());
    }
    refresh();
  }

  private Row selected() {
    int i = table.getSelectedRow();
    return i >= 0 && i < rows.size() ? rows.get(i) : null;
  }

  private Entry attempt() {
    return attempts.getSelectedItem() instanceof Attempt a ? a.entry() : null;
  }

  private void history(Entry preserve) {
    updating = true;
    attempts.removeAllItems();
    var row = selected();
    if (row != null)
      for (var e : row.attempts()) {
        var job = e.job();
        var item =
            new Attempt(
                e,
                TIME.format(Instant.ofEpochMilli(job.approvedAt()))
                    + "   ·   "
                    + job.mode().label
                    + "   ·   "
                    + row.status(e)
                    + "   ·   $"
                    + AstraQueuePanel.money(e.cents()));
        attempts.addItem(item);
        if (preserve != null && preserve.job().packet().equals(job.packet()))
          attempts.setSelectedItem(item);
      }
    updating = false;
    selection();
  }

  private void selection() {
    var row = selected();
    var e = attempt();
    attempts.setEnabled(attempts.getItemCount() > 1);
    next.setEnabled(AstraWorklist.next(rows, current, hash -> true) != null);
    cancel.setEnabled(
        queueEnabled && e != null && (e.state() == State.WAITING || e.state() == State.CHECKING));
    mark.setEnabled(queueEnabled && row != null && row.saved(e) && !row.needsImport());
    mark.setText(e != null && e.reviewed() ? "Mark unreviewed" : "Mark reviewed");
    open.setEnabled(row != null && !row.held() && !(row.needsImport() && monitor.busy()));
    open.setText(
        row == null
            ? "Open study"
            : row.needsImport() ? "Import study" : row.saved(e) ? "Open for review" : "Open study");
    note.setText(selectionNote(row, e));
  }

  private String selectionNote(Row row, Entry e) {
    if (row == null) {
      if (!rows.isEmpty())
        return "Select a study to import images or open a saved read. Opening a study never submits a request.";
      return filter == Filter.ALL
          ? "Watch a folder for new downloads or open a DICOM folder in AI Review. No reads are sent automatically."
          : "No studies match this filter.";
    }
    if (row.held())
      return "Check the source folder. Resolve incomplete or conflicting files before opening this study.";
    if (e != null && e.state() == State.UNKNOWN)
      return "This request may have been billed. Check provider usage before approving another read.";
    if (row.priorVersion(e))
      return "The files have changed. The earlier read is separate from this version.";
    if (row.needsImport())
      return "Import the selected MRI only. Check all series and the exam in Weasis before requesting a read.";
    if (row.saved(e))
      return "Choose Show findings when ready to compare. Mark reviewed only tracks worklist progress.";
    if (e != null && e.state().active())
      return "The approved request is in progress. Opening this study will not start a second read.";
    return "Open the loaded study, verify the images and choose Astra MRI… in AI Review to preview a new request.";
  }

  void refresh() {
    var previous = selected();
    var chosen = attempt();
    folders.refresh();
    var queueView = queue.view();
    controls.refresh(queueView);
    queueEnabled = queueView.error() == null;
    var all = AstraWorklist.rows(monitor.view(), queueView, monitor::missing);
    filters.forEach(
        (key, button) ->
            button.setText(key.label + "  " + all.stream().filter(r -> r.matches(key)).count()));
    var visible = all.stream().filter(r -> r.matches(filter)).toList();
    if (!rows.equals(visible)) {
      updating = true;
      rows = visible;
      model.setRowCount(0);
      for (var row : rows) {
        var e = row.latest();
        boolean active = row.hash().equals(current);
        model.addRow(
            new Object[] {
              TIME.format(row.time()),
              (active ? "● " : "") + row.hash().substring(0, 10),
              row.exam(),
              row.local() == null ? "—" : row.local().series() + " / " + row.local().frames(),
              row.files(),
              row.status(e),
              e == null ? "—" : e.job().mode().label,
              e == null ? "—" : AstraQueuePanel.money(e.cents())
            });
        if (previous == null ? active : row.hash().equals(previous.hash()))
          table.setRowSelectionInterval(model.getRowCount() - 1, model.getRowCount() - 1);
      }
      updating = false;
      history(chosen);
    } else selection();
  }
}

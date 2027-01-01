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

import com.formdev.flatlaf.util.SystemFileChooser;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.nio.file.Path;
import java.util.List;
import javax.swing.*;

/** No patient names, free text tags or source filenames in the list. */
final class AstraInboxPanel extends JPanel {
  private final AstraInboxMonitor monitor;
  private final JLabel status = new JLabel();
  private final JCheckBox existing = new JCheckBox("Include existing files");
  private final JButton choose = new JButton("Watch folder…");
  private final JButton scan = new JButton("Scan now");
  private final JButton stop = new JButton("Stop");
  private final JButton batch = new JButton("Import batch…");

  AstraInboxPanel(AstraInboxMonitor monitor, Runnable importBatch) {
    super(new BorderLayout(10, 0));
    this.monitor = monitor;
    var buttons = new JPanel(new FlowLayout(FlowLayout.LEADING, 5, 0));
    for (var button : List.of(choose, existing, scan, stop)) buttons.add(button);
    add(buttons, BorderLayout.WEST);
    add(status);
    add(batch, BorderLayout.EAST);
    batch.setToolTipText(
        "Choose ready downloads to import into DICOM Explorer without opening viewer tabs.");
    batch.addActionListener(e -> importBatch.run());
    existing.setToolTipText(
        "Leave off for new arrivals only. To test existing downloads choose a small study folder.");
    stop.setToolTipText(
        "Stop watching and clear this session’s folder list. Approved reads stay in the queue.");
    scan.setToolTipText(
        "Scan again and retry unreadable files. Allow 30 seconds for changes to settle.");
    choose.addActionListener(e -> choose());
    scan.addActionListener(e -> monitor.retry());
    stop.addActionListener(e -> monitor.stop());
    refresh();
  }

  private void choose() {
    var initial = Path.of(System.getProperty("user.home"), "Radiology", "Daily_MRI_xray");
    var chooser = new SystemFileChooser(initial.toString());
    chooser.setDialogTitle("Watch local MRI downloads");
    chooser.setFileSelectionMode(SystemFileChooser.DIRECTORIES_ONLY);
    chooser.setMultiSelectionEnabled(false);
    if (chooser.showOpenDialog(this) == SystemFileChooser.APPROVE_OPTION
        && chooser.getSelectedFile() != null)
      monitor.start(chooser.getSelectedFile().toPath(), existing.isSelected());
  }

  void refresh() {
    boolean running = monitor.root() != null;
    choose.setEnabled(!running);
    existing.setEnabled(!running);
    if (running) existing.setSelected(monitor.existing());
    scan.setEnabled(running && !monitor.busy());
    batch.setEnabled(running && !monitor.busy() && monitor.ready() > 0);
    stop.setEnabled(running);
    var view = monitor.view();
    status.setToolTipText(running ? monitor.root().toString() : null);
    status.setText(
        !running
            ? "Monitoring off · No automatic submissions"
            : !monitor.error().isEmpty()
                ? monitor.error()
                : (monitor.busy() ? "Checking files…" : "Watching")
                    + "   ·   "
                    + monitor.ready()
                    + " ready   ·   "
                    + view.waiting()
                    + " pending files   ·   "
                    + view.unreadable()
                    + " unreadable");
  }
}

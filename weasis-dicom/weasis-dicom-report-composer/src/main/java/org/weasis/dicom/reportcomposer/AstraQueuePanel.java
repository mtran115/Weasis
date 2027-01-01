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
import java.awt.FlowLayout;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Locale;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;

/** Dispatch and daily budget controls for the worklist. */
final class AstraQueuePanel extends JPanel {
  private final AstraQueue queue;

  private final JLabel totals = new JLabel();

  private final JButton pause = new JButton();

  private final JButton set = new JButton("Set limit");
  private final JTextField limit = new JTextField(6);

  AstraQueuePanel(AstraQueue queue) {
    super(new BorderLayout(10, 0));
    this.queue = queue;
    var view = queue.view();
    limit.setText(view.limit() == 0 ? "" : money(view.limit()));
    var controls = new JPanel(new FlowLayout(FlowLayout.LEADING, 5, 0));

    controls.add(pause);

    controls.add(new JLabel("  Daily estimate limit ($)"));
    controls.add(limit);
    controls.add(set);
    add(controls, BorderLayout.WEST);
    add(totals);
    limit.setToolTipText(
        "Leave blank for no daily limit. Estimates include reservations and may differ from billing.");
    pause.setToolTipText("Stop new sends. Requests already sent can still finish.");
    pause.addActionListener(
        e ->
            change(
                () -> {
                  var current = queue.view();
                  queue.configure(!current.paused(), current.limit());
                }));
    set.addActionListener(
        e -> change(() -> queue.configure(queue.view().paused(), parseLimit(limit.getText()))));
    refresh(view);
  }

  static long parseLimit(String text) throws IOException {
    if (text.isBlank()) return 0;
    try {
      long amount = new BigDecimal(text.strip()).movePointRight(2).longValueExact();
      if (amount > 0) return amount;
    } catch (ArithmeticException | NumberFormatException invalid) {
      // Explain the accepted format below.
    }
    throw new IOException(
        "Enter a positive dollar amount with up to two decimal places, or leave blank for no limit.");
  }

  static String money(long cents) {
    return String.format(Locale.ROOT, "%.2f", cents / 100.0);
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
    refresh(queue.view());
  }

  void refresh(AstraQueue.View view) {
    pause.setEnabled(view.error() == null);
    set.setEnabled(view.error() == null);
    pause.setText(view.paused() ? "Resume" : "Pause");
    totals.setText(
        view.error() != null
            ? view.error()
            : (view.paused() ? "Paused" : "Two reading slots")
                + "   ·   Today including reservations   $"
                + money(view.used())
                + "   ·   Limit   "
                + (view.limit() == 0 ? "Off" : "$" + money(view.limit())));
  }
}

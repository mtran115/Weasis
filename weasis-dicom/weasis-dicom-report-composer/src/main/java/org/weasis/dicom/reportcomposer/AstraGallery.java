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
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.UIManager;
import org.weasis.dicom.reportcomposer.AstraReview.Citation;
import org.weasis.dicom.reportcomposer.AstraReview.Decision;
import org.weasis.dicom.reportcomposer.AstraReview.Item;
import org.weasis.dicom.reportcomposer.AstraReview.Proposal;

/** Modeless review of the same proposals and decisions as the AI Review tray. */
final class AstraGallery extends JPanel {
  private final AstraReview read;
  private final AstraNavigation navigation;
  private final Supplier<Item> selected;
  private final Consumer<Proposal> open;
  private final Consumer<Proposal> changed;
  private final JLabel progress = new JLabel();
  private final List<Tile> tiles;
  private JDialog window;
  private SwingWorker<Map<Citation, BufferedImage>, Void> worker;
  private boolean closed;

  AstraGallery(
      AstraReview read,
      AstraNavigation navigation,
      Supplier<Item> selected,
      Consumer<Proposal> open,
      Consumer<Proposal> changed) {
    super(new BorderLayout(0, 10));
    this.read = read;
    this.navigation = navigation;
    this.selected = selected;
    this.open = open;
    this.changed = changed;
    setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
    var header = new JPanel(new BorderLayout(8, 4));
    progress.setFont(progress.getFont().deriveFont(Font.BOLD));
    header.add(progress);
    var done = new JButton("Done");
    done.setToolTipText("Close the gallery. Apply reviewed in AI Review adds kept images.");
    done.addActionListener(e -> close());
    header.add(done, BorderLayout.EAST);
    header.add(
        new JLabel(
            "Click an image to check its source in Weasis. Accept the linked wording to keep it."),
        BorderLayout.SOUTH);
    add(header, BorderLayout.NORTH);
    tiles = read.proposals().stream().map(Tile::new).toList();
    var grid = new JPanel(new GridLayout(0, Math.min(2, tiles.size()), 10, 10));
    tiles.forEach(grid::add);
    add(grid);
    refresh();
  }

  void showWindow(Component parent, Runnable dismissed) {
    if (window != null) {
      window.toFront();
      return;
    }
    window =
        new JDialog(SwingUtilities.getWindowAncestor(parent), "Astra key images · Research review");
    window.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
    window.setContentPane(this);
    window.addWindowListener(
        new WindowAdapter() {
          @Override
          public void windowClosed(WindowEvent e) {
            close();
            dismissed.run();
          }
        });
    registerKeyboardAction(
        e -> close(),
        KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
        JComponent.WHEN_IN_FOCUSED_WINDOW);
    var gc = parent.getGraphicsConfiguration();
    var bounds = gc.getBounds();
    var insets = Toolkit.getDefaultToolkit().getScreenInsets(gc);
    int left = bounds.x + insets.left;
    int top = bounds.y + insets.top;
    int right = bounds.x + bounds.width - insets.right;
    int height = bounds.height - insets.top - insets.bottom;
    window.setMinimumSize(
        new Dimension(Math.min(610, right - left), Math.min(tiles.size() > 2 ? 510 : 315, height)));
    window.setSize(
        Math.min(tiles.size() == 1 ? 620 : 840, right - left),
        Math.min(tiles.size() > 2 ? 800 : 480, height));
    int x = parent.getLocationOnScreen().x;
    int beside =
        x - left >= right - (x + parent.getWidth())
            ? x - window.getWidth() - 8
            : x + parent.getWidth() + 8;
    window.setLocation(
        Math.clamp(beside, left, right - window.getWidth()),
        top + (height - window.getHeight()) / 2);
    window.setVisible(true);
    SwingUtilities.invokeLater(this::start);
  }

  void start() {
    if (closed || worker != null) return;
    // Share the study inventory and read-version checks across all tiles.
    var citations = tiles.stream().map(t -> t.citation).toList();
    var frames = navigation.galleryFrames(read, citations);
    worker =
        new SwingWorker<>() {
          @Override
          protected Map<Citation, BufferedImage> doInBackground() {
            var result = new HashMap<Citation, BufferedImage>();
            for (var entry : frames.entrySet()) {
              if (isCancelled()) break;
              try {
                result.put(
                    entry.getKey(), navigation.verified(read, entry.getKey(), entry.getValue()));
              } catch (IOException | RuntimeException unavailable) {
                // Never substitute an unverified PNG or a nearby frame.
              }
            }
            return result;
          }

          @Override
          protected void done() {
            if (closed) return;
            worker = null;
            Map<Citation, BufferedImage> images = Map.of();
            try {
              images = get();
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            } catch (ExecutionException unavailable) {
              // Leave all images unavailable.
            }
            var current = navigation.galleryFrames(read, citations);
            for (var tile : tiles) {
              var image = images.get(tile.citation);
              tile.frame = frames.get(tile.citation);
              if (image != null
                  && image.getWidth() > 1
                  && image.getHeight() > 1
                  && AstraNavigation.same(tile.frame, current.get(tile.citation))) {
                tile.pixels = image;
              } else {
                tile.unavailable = true;
              }
            }
            refresh();
          }
        };
    worker.execute();
  }

  void refresh() {
    if (closed) return;
    progress.setText(
        tiles.size()
            + " suggested   ·   "
            + read.kept().size()
            + " kept   ·   "
            + read.proposals().stream().filter(p -> p.skipped).count()
            + " rejected");
    tiles.forEach(Tile::refresh);
  }

  boolean framesChanged() {
    return tiles.stream().anyMatch(t -> t.citation != t.proposal.citation(t.linked()));
  }

  void close() {
    if (closed) return;
    closed = true;
    if (worker != null) worker.cancel(false);
    for (var tile : tiles) tile.pixels = null;
    if (window != null) window.dispose();
  }

  private final class Tile extends JPanel {
    private final Proposal proposal;
    private final Citation citation;
    private final JLabel status = new JLabel();
    private final JLabel caption = new JLabel();
    private final JButton keep = new JButton("Keep");
    private final JButton edit = new JButton("Edit…");
    private final JButton reject = new JButton("Reject");
    private final JButton preview =
        new JButton() {
          @Override
          protected void paintComponent(Graphics g) {
            g.setColor(Color.BLACK);
            g.fillRect(0, 0, getWidth(), getHeight());
            if (pixels == null) {
              super.paintComponent(g);
              return;
            }
            double scale =
                Math.min(
                    (double) getWidth() / pixels.getWidth(),
                    (double) getHeight() / pixels.getHeight());
            int w = (int) Math.round(scale * pixels.getWidth());
            int h = (int) Math.round(scale * pixels.getHeight());
            var canvas = (Graphics2D) g.create((getWidth() - w) / 2, (getHeight() - h) / 2, w, h);
            try {
              canvas.setRenderingHint(
                  RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
              canvas.drawImage(pixels, 0, 0, w, h, null);
              if (!proposal.applied && !proposal.skipped) {
                for (var arrow : arrows()) ArrowRenderer.draw(canvas, w, h, arrow);
              }
            } finally {
              canvas.dispose();
            }
          }
        };
    private AstraNavigation.Frame frame;
    private BufferedImage pixels;
    private boolean unavailable;

    Tile(Proposal proposal) {
      super(new BorderLayout(0, 6));
      this.proposal = proposal;
      citation = proposal.citation(linked());
      var header = new JPanel(new BorderLayout(6, 0));
      var source = new JLabel();
      source.putClientProperty("html.disable", true);
      source.setText(citation.source());
      source.setToolTipText(citation.toString());
      header.add(source);
      status.setFont(status.getFont().deriveFont(Font.BOLD));
      header.add(status, BorderLayout.EAST);
      add(header, BorderLayout.NORTH);
      preview.setContentAreaFilled(false);
      preview.setForeground(Color.WHITE);
      preview.setBorderPainted(false);
      preview.getAccessibleContext().setAccessibleName("Review " + citation);
      preview.setToolTipText(
          proposal.replacement == null
              ? "Review in Weasis · " + proposal.target.reason()
              : "Review replacement in Weasis");
      preview.addActionListener(
          e -> {
            if (!closed) open.accept(proposal);
          });
      add(preview);
      var footer = new JPanel(new BorderLayout(0, 6));
      caption.putClientProperty("html.disable", true);
      footer.add(caption);
      var actions = new JPanel(new GridLayout(1, 3, 5, 0));
      actions.add(keep);
      actions.add(edit);
      actions.add(reject);
      keep.addActionListener(e -> stage(false));
      edit.addActionListener(e -> stage(true));
      reject.addActionListener(
          e -> {
            if (closed || proposal.applied) return;
            proposal.toggleSkipped();
            changed.accept(proposal);
          });
      footer.add(actions, BorderLayout.SOUTH);
      add(footer, BorderLayout.SOUTH);
    }

    private Item linked() {
      return read.linkedItem(proposal, selected.get());
    }

    private List<ArrowPlacement> arrows() {
      return AstraNavigation.initial(proposal, pixels.getWidth(), pixels.getHeight());
    }

    private boolean current() {
      return !closed
          && AstraNavigation.same(
              frame, navigation.galleryFrames(read, List.of(citation)).get(citation));
    }

    private void fail() {
      pixels = null;
      unavailable = true;
      refresh();
    }

    private void stage(boolean editing) {
      if (closed || proposal.applied || proposal.skipped) return;
      if (!editing && proposal.kept()) {
        proposal.clear();
      } else {
        var item = linked();
        if (item.decision() != Decision.ACCEPTED || pixels == null) return;
        if (!current()) {
          fail();
          return;
        }
        var placements = arrows();
        if (editing) {
          var wording = item.wording();
          var result = ArrowAnnotationDialog.showDialog(this, pixels, placements);
          if (closed
              || !result.accepted()
              || proposal.applied
              || proposal.skipped
              || item != linked()
              || !wording.equals(item.wording())
              || item.decision() != Decision.ACCEPTED) return;
          if (!current()) {
            fail();
            return;
          }
          placements = result.placements();
        }
        proposal.keep(item, placements);
      }
      changed.accept(proposal);
    }

    private String statusText(Decision decision) {
      if (proposal.applied) return "Added";
      if (proposal.skipped) return "Rejected";
      if (unavailable) return "Unavailable";
      if (proposal.kept()) return proposal.replacement == null ? "Kept" : "Replaced";
      if (decision == Decision.APPLIED) return "Wording applied";
      if (decision == Decision.REJECTED) return "Wording rejected";
      if (decision != Decision.ACCEPTED) return "Review wording";
      if (pixels == null) return "Checking…";
      return proposal.target.localized() ? "Ready" : "Overview";
    }

    private void refresh() {
      var item = linked();
      boolean ready = item.decision() == Decision.ACCEPTED;
      boolean enabled = ready && pixels != null && !proposal.skipped && !proposal.applied;
      var border =
          UIManager.getColor(
              selected.get() == item ? "List.selectionBackground" : "Separator.foreground");
      setBorder(
          BorderFactory.createCompoundBorder(
              BorderFactory.createLineBorder(border != null ? border : Color.GRAY, 2, true),
              BorderFactory.createEmptyBorder(7, 8, 7, 8)));
      caption.setText(item.wording());
      caption.setToolTipText("Linked wording · " + item.wording());
      preview.setText(
          pixels != null ? "" : unavailable ? "Source unavailable" : "Checking source…");
      preview.repaint();
      status.setText(statusText(item.decision()));
      keep.setText(proposal.kept() ? "Unkeep" : "Keep");
      keep.setEnabled(enabled || proposal.kept());
      keep.setToolTipText(
          proposal.kept()
              ? "Remove from the images to apply"
              : "Stage this image with the accepted wording and shown arrows");
      edit.setEnabled(enabled);
      edit.setToolTipText("Edit arrows and keep the image");
      reject.setText(proposal.skipped ? "Restore" : "Reject");
      reject.setEnabled(!proposal.applied);
      reject.setToolTipText("Only changes the image decision");
    }
  }
}

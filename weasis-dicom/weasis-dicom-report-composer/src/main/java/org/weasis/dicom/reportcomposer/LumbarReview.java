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
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/** A scratch copy for review. The response and local image packet are read-only. */
record LumbarReview(Path packet, JsonNode manifest, JsonNode answer, LumbarShorthand.Draft draft) {
  private static final ObjectMapper JSON = new ObjectMapper();

  static Optional<LumbarReview> load(AiReports.Report report, ReportInstructionHistory history) {
    if (!report.file().getFileName().toString().equals("answer-astra.txt")) return Optional.empty();
    try {
      var manifest = JSON.readTree(report.packet().resolve("manifest.json").toFile());
      if (!LumbarShorthand.isLumbar(manifest.path("overview").asText())) return Optional.empty();
      var answer =
          JSON.readTree(report.packet().resolve("answer-astra.json").toFile()).path("draft");
      if (!answer.path("findings").isArray()) return Optional.empty();
      return Optional.of(
          new LumbarReview(
              report.packet(),
              manifest,
              answer,
              LumbarShorthand.format(answer, history.lumbarStyle())));
    } catch (IOException ignored) {
      // Keep the saved text accessible even if the structured answer is missing.
      return Optional.empty();
    }
  }

  Optional<String> show(Component parent, String full, Consumer<Path> openFolder) {
    JPanel panel = new JPanel(new BorderLayout(0, 10));
    JTabbedPane tabs = new JTabbedPane();
    var text = ComposerTextEditing.install(area(draft.text()));
    text.setEditable(true);
    text.setFont(text.getFont().deriveFont(Font.PLAIN, 16f));
    JPanel shorthand = new JPanel(new BorderLayout(0, 8));
    shorthand.add(new JScrollPane(text));
    String note =
        draft.legacy()
            ? "Earlier read • Partial conversion. Check every finding against the full read."
            : draft.review().isEmpty()
                ? "Compare with the full read before adding to instructions."
                : "Check wording, confidence or level for findings " + draft.review();
    shorthand.add(new JLabel(note), BorderLayout.NORTH);
    tabs.addTab("My shorthand", shorthand);
    tabs.addTab("Full read", new JScrollPane(area(full)));
    tabs.addTab("Evidence", evidence());
    panel.add(tabs);
    JPanel header = new JPanel(new GridLayout(0, 1, 0, 4));
    header.add(
        new JLabel(
            "Research draft • Review independently. Edits here are temporary until appended."));
    if (draft.checkNumbering()) {
      JLabel warning =
          new JLabel(
              "Verify numbering before use. Review the level assignment and limitations in Full read.");
      warning.setFont(warning.getFont().deriveFont(Font.BOLD));
      header.add(warning);
      String noteText = LumbarShorthand.numberingNote(answer);
      if (!noteText.isEmpty()) {
        var limit = area(noteText);
        limit.setRows(3);
        shorthand.add(new JScrollPane(limit), BorderLayout.SOUTH);
      }
    }
    panel.add(header, BorderLayout.NORTH);
    panel.setPreferredSize(new Dimension(860, 530));
    JButton folder = new JButton("Open folder");
    folder.addActionListener(e -> openFolder.accept(packet));
    JButton append = new JButton("Append to instructions");
    JCheckBox reviewed =
        new JCheckBox(
            draft.checkNumbering()
                ? "I verified the numbering and reviewed the edited shorthand."
                : "I reviewed the edited shorthand against the study.");
    panel.add(reviewed, BorderLayout.SOUTH);
    append.setEnabled(false);
    reviewed.addItemListener(
        e -> append.setEnabled(reviewed.isSelected() && !text.getText().isBlank()));
    text.getDocument()
        .addDocumentListener(
            new DocumentListener() {
              @Override
              public void insertUpdate(DocumentEvent e) {
                reviewed.setSelected(false);
              }

              @Override
              public void removeUpdate(DocumentEvent e) {
                reviewed.setSelected(false);
              }

              @Override
              public void changedUpdate(DocumentEvent e) {
                reviewed.setSelected(false);
              }
            });
    JButton close = new JButton("Close");
    close.addActionListener(e -> SwingUtilities.getWindowAncestor(close).dispose());
    boolean[] accepted = {false};
    append.addActionListener(
        e -> {
          accepted[0] = reviewed.isSelected();
          SwingUtilities.getWindowAncestor(append).dispose();
        });
    JOptionPane.showOptionDialog(
        parent,
        panel,
        "Lumbar MRI  •  Astra research",
        JOptionPane.DEFAULT_OPTION,
        JOptionPane.PLAIN_MESSAGE,
        null,
        new Object[] {folder, close, append},
        close);
    return accepted[0] ? Optional.of(text.getText().strip()) : Optional.empty();
  }

  private record Citation(int finding, String id, String source) {
    @Override
    public String toString() {
      return finding + "   ·   " + id + "   ·   " + source;
    }
  }

  private JPanel evidence() {
    Map<String, String> sources = new HashMap<>();
    for (var image : manifest.path("images"))
      sources.put(image.path("id").asText(), image.path("source").asText());
    var items = new DefaultListModel<Citation>();
    int index = 0;
    for (var finding : answer.path("findings")) {
      index++;
      for (var item : finding.path("image_ids")) {
        String id = item.asText();
        if (sources.containsKey(id) && id.matches("S[0-9]+-[0-9]+"))
          items.addElement(new Citation(index, id, sources.get(id)));
      }
    }
    var list = new JList<>(items);
    list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    var image = new JLabel("Select a cited image", JLabel.CENTER);
    var detail = area("");
    detail.setRows(5);
    JPanel preview = new JPanel(new BorderLayout(0, 5));
    preview.add(new JScrollPane(detail), BorderLayout.NORTH);
    preview.add(new JScrollPane(image));
    list.addListSelectionListener(
        event -> {
          Citation citation = list.getSelectedValue();
          if (event.getValueIsAdjusting() || citation == null) return;
          var finding = answer.path("findings").get(citation.finding() - 1);
          detail.setText(
              finding.path("location").asText()
                  + " • "
                  + finding.path("confidence").asText()
                  + " confidence\n"
                  + finding.path("finding").asText());
          detail.setCaretPosition(0);
          Path file = packet.resolve("images").resolve(citation.id() + ".png");
          var icon = new ImageIcon(file.toString());
          image.setIcon(icon.getIconWidth() > 0 ? icon : null);
          image.setText(icon.getIconWidth() > 0 ? "" : "Image unavailable");
        });
    JPanel panel = new JPanel(new BorderLayout(8, 0));
    panel.add(new JScrollPane(list), BorderLayout.WEST);
    panel.add(preview);
    return panel;
  }

  private static JTextArea area(String value) {
    JTextArea text = new JTextArea(value);
    text.setEditable(false);
    text.setLineWrap(true);
    text.setWrapStyleWord(true);
    text.setCaretPosition(0);
    text.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
    return text;
  }
}

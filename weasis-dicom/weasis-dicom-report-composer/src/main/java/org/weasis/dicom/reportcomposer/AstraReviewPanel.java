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
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import org.weasis.dicom.reportcomposer.AstraReview.Citation;
import org.weasis.dicom.reportcomposer.AstraReview.Decision;
import org.weasis.dicom.reportcomposer.AstraReview.Item;
import org.weasis.dicom.reportcomposer.AstraReview.Proposal;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

/** The reader explicitly reveals the saved research read for the current study. */
final class AstraReviewPanel extends JPanel {
  private final ReportInstructionHistory history;
  private final AstraFeedback feedback;
  private AstraFeedback.Session feedbackSession;
  private final JButton learning = new JButton("Learning…");
  private final Runnable changed;
  private final Consumer<AstraReview> apply;
  private final JComboBox<AstraRead.Mode> mode = new JComboBox<>(AstraRead.Mode.values());
  private final JButton baseline = new JButton("Independent read…");
  private final JButton worklist = new JButton("Worklist…");
  private java.util.function.Predicate<AstraReview> verifyRead = read -> true;
  private final JTextArea queueStatus = area(2, false);
  private final JComboBox<Read> reads = new JComboBox<>();
  private final JButton reveal = new JButton("Show findings");
  private final JPanel readChooser = pair(reads, reveal);
  private final JButton full = new JButton("Full read");
  private final JTextArea message = area(3, false);
  private final JPanel start = new JPanel(new BorderLayout(0, 8));
  private final CardLayout cards = new CardLayout();
  private final JPanel body = new JPanel(cards);
  private final JLabel progress = new JLabel();
  private final DefaultListModel<Item> rows = new DefaultListModel<>();
  private final JList<Item> list = new JList<>(rows);
  private final JTextArea original = area(4, false);
  private final JLabel wordingLabel = new JLabel();
  private final JTextArea wording = ComposerTextEditing.install(area(3, true));
  private final JComboBox<Citation> citations = new JComboBox<>();
  private final JButton jump = new JButton("Return");
  private final JComboBox<Object> tray = new JComboBox<>();
  private final JButton keep = new JButton("Edit / keep…");
  private final JButton skip = new JButton("Skip");
  private final JButton galleryButton = new JButton("Gallery…");
  private AstraGallery gallery;
  private JPanel trayRow;
  private AstraNavigation navigation;
  private BufferedImage verifiedImage;
  private String evidenceStatus = "";
  private final JButton image = new JButton("View PNG");
  private final JButton accept = new JButton("Accept");
  private final JButton reject = new JButton("Reject");
  private final JButton defer = new JButton("Defer");
  private final JButton mild = new JButton("Confirm mild");
  private final JButton levels = new JButton("Include levels");
  private final JButton compare = new JButton("Semantic suggestion…");
  private final AstraEncoder encoder = AstraEncoder.local();
  private SwingWorker<Map<AstraMappings.Key, AstraSemantic.Match>, Void> lookup;
  private final JButton mapWording = new JButton("Map wording…");
  private final JButton useOriginal = new JButton("Use Astra once");
  private final JButton reset = new JButton("Reset");
  private final JButton merge = new JButton("Apply reviewed…");
  private final JTextArea warning = area(2, false);
  private String studyKey;
  private AstraQueue.Entry desiredRead;
  private ExamTemplate template;
  private ObjectNode decisions = JsonNodeFactory.instance.objectNode();
  private AstraReview review;
  private int generation;
  private boolean updating;

  private record Read(AiReports.Report report) {
    @Override
    public String toString() {
      return report.label(LocalDate.now());
    }
  }

  AstraReviewPanel(
      ReportInstructionHistory history, Runnable changed, Consumer<AstraReview> apply) {
    super(new BorderLayout(0, 8));
    this.history = history;
    feedback = history.feedback();
    learning.setToolTipText("Review local wording pairs, decisions and key image preferences");
    learning.addActionListener(e -> AstraFeedbackDialog.show(this, feedback));
    this.changed = changed;
    this.apply = apply;
    setBorder(BorderFactory.createEmptyBorder(7, 6, 6, 6));
    JPanel head = new JPanel(new BorderLayout(0, 5));
    var mappings = new JButton("Mappings…");
    mappings.addActionListener(
        e ->
            AstraMappingDialog.library(
                this,
                history.mappings(),
                key -> {
                  if (review == null) return;
                  for (var item : review.items()) {
                    if (!key.equals(item.mappingKey())) continue;
                    item.forgetMapping();
                    if (item == list.getSelectedValue()) display();
                  }
                  edited();
                  findSuggestions();
                }));
    var heading = new JPanel(new BorderLayout(0, 3));
    heading.add(new JLabel("Research only  ·  Verify images"), BorderLayout.NORTH);
    var tools = new JPanel(new GridLayout(1, 3, 5, 0));
    tools.add(learning);
    tools.add(mappings);
    tools.add(worklist);
    heading.add(tools);
    head.add(heading, BorderLayout.NORTH);
    head.add(readChooser);
    add(head, BorderLayout.NORTH);
    reads.setMinimumSize(new Dimension(32, 25));
    reads.addActionListener(
        e -> {
          if (!updating) {
            desiredRead = null;
            clearRead();
          }
        });
    reveal.addActionListener(e -> load());
    message.setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
    start.add(message, BorderLayout.NORTH);
    body.add(start, "message");
    body.add(buildReview(), "review");
    add(body);
    clearRead();
  }

  // Pinned Composer forms and the global Up shortcut must yield to the review controls.
  static boolean ownsFocus(Component focus) {
    return focus != null
        && SwingUtilities.getAncestorOfClass(AstraReviewPanel.class, focus) != null;
  }

  private JPanel buildReview() {
    JPanel top = new JPanel(new BorderLayout(0, 5));
    var pilot = new JButton("Pilot…");
    pilot.addActionListener(e -> pilotNotes());
    top.add(pair(progress, pair(pilot, full)), BorderLayout.NORTH);
    list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    list.setVisibleRowCount(5);
    list.setFixedCellWidth(180);
    list.setCellRenderer(new RowRenderer());
    list.addListSelectionListener(
        e -> {
          if (!e.getValueIsAdjusting()) display();
        });
    list.getAccessibleContext().setAccessibleName("Astra findings");
    list.setToolTipText("A accept · R reject · D defer · E edit · N next citation · arrows select");
    var scroll = new JScrollPane(list);
    scroll.setMinimumSize(new Dimension(0, 50));
    scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
    top.add(scroll);
    bind(KeyEvent.VK_A, accept::doClick);
    bind(KeyEvent.VK_R, reject::doClick);
    bind(KeyEvent.VK_D, defer::doClick);
    bind(
        KeyEvent.VK_N,
        () -> {
          int count = citations.getItemCount();
          if (count > 0) citations.setSelectedIndex((citations.getSelectedIndex() + 1) % count);
        });
    bind(
        KeyEvent.VK_E,
        () -> {
          if (wording.isEditable()) ComposerTextEditing.edit(wording);
        });
    full.addActionListener(
        e -> {
          if (review != null) showText("Full read and limitations", review.fullRead());
        });

    JPanel detail = new JPanel(new BorderLayout(0, 6));
    citations.setMinimumSize(new Dimension(32, 25));
    citations.getAccessibleContext().setAccessibleName("Cited images");
    image.addActionListener(e -> showImage());
    var evidence = new JPanel(new BorderLayout(0, 4));
    jump.setToolTipText("Return to this DICOM frame");
    jump.addActionListener(e -> navigate());
    citations.addActionListener(
        e -> {
          if (!updating) navigate();
        });
    evidence.add(pair(citations, pair(jump, image)), BorderLayout.NORTH);
    tray.setMinimumSize(new Dimension(30, 25));
    tray.getAccessibleContext().setAccessibleName("Suggested key images");
    tray.addActionListener(
        e -> {
          if (!updating && tray.getSelectedItem() instanceof Proposal proposal) select(proposal);
        });
    keep.addActionListener(e -> editImage());
    skip.addActionListener(
        e -> {
          var p = proposal();
          if (p == null || p.applied) return;
          p.toggleSkipped();
          edited();
          navigate();
        });
    trayRow = pair(tray, pair(keep, skip));
    galleryButton.setToolTipText("Review all suggested key images together");
    galleryButton.addActionListener(e -> openGallery());
    trayRow.add(galleryButton, BorderLayout.WEST);
    addHierarchyListener(
        e -> {
          if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0
              && !isShowing()) closeGallery();
        });
    trayRow.setVisible(false);
    evidence.add(trayRow);
    detail.add(evidence, BorderLayout.NORTH);
    JPanel fields = new JPanel(new GridLayout(2, 1, 0, 5));
    fields.add(field(wordingLabel, wording, mapWording));
    fields.add(field(new JLabel("Original observation"), original, useOriginal));
    mapWording.addActionListener(e -> mapWording());
    useOriginal.setToolTipText(
        "Accept Astra’s original wording for this case only. Apply reviewed to add it.");
    useOriginal.addActionListener(
        e -> {
          var item = list.getSelectedValue();
          if (item == null
              || item.decision() == Decision.APPLIED
              || review == null
              || template != review.exam()) return;
          if (!item.wording().equals(item.suggestion())
              && !item.originalWording()
              && JOptionPane.showConfirmDialog(
                      this,
                      "Replace your edit with Astra’s original wording for this case?",
                      "Use Astra once",
                      JOptionPane.OK_CANCEL_OPTION)
                  != JOptionPane.OK_OPTION) return;
          if (item != list.getSelectedValue() || review == null || template != review.exam())
            return;
          item.edit(item.source.original());
          display();
          decide(Decision.ACCEPTED);
        });
    detail.add(fields);
    ComposerFormState.watch(
        wording,
        () -> {
          Item item = list.getSelectedValue();
          if (updating || item == null) return;
          if (proposal() != null && proposal().owner == item) clearEvidence();
          item.edit(wording.getText());
          edited();
        });
    var actions = new JPanel(new GridLayout(1, 3, 5, 0));
    actions.add(accept);
    actions.add(reject);
    actions.add(defer);
    accept.addActionListener(e -> decide(Decision.ACCEPTED));
    reject.addActionListener(e -> decide(Decision.REJECTED));
    defer.addActionListener(e -> decide(Decision.DEFERRED));
    mild.setToolTipText("Confirm mild tendinosis of the supraspinatus");
    mild.addActionListener(
        e -> {
          var item = list.getSelectedValue();
          if (item != null && item.canConfirmMild()) {
            item.confirmMild();
            display();
            edited();
          }
        });
    levels.addActionListener(
        e -> {
          var item = list.getSelectedValue();
          if (item != null && item.canToggleLevels()) {
            item.toggleLevels();
            display();
            edited();
          }
        });
    reset.addActionListener(
        e -> {
          var item = list.getSelectedValue();
          if (item != null) {
            item.reset();
            display();
            edited();
          }
        });
    detail.add(actions, BorderLayout.SOUTH);
    var split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, detail);
    split.setBorder(null);
    split.setContinuousLayout(true);
    split.setResizeWeight(.40);
    JPanel bottom = new JPanel(new BorderLayout(0, 4));
    var buttons = new JPanel(new BorderLayout(4, 0));
    buttons.add(reset, BorderLayout.WEST);
    compare.addActionListener(e -> compareSuggestion());
    buttons.add(pair(compare, pair(mild, levels)), BorderLayout.CENTER);
    buttons.add(merge, BorderLayout.EAST);
    merge.addActionListener(
        e -> {
          if (review != null) apply.accept(review);
        });
    bottom.add(buttons);
    bottom.add(warning, BorderLayout.SOUTH);
    JPanel view = new JPanel(new BorderLayout(0, 6));
    view.add(split);
    view.add(bottom, BorderLayout.SOUTH);
    return view;
  }

  void localActions(Runnable openFolder, Action preview) {
    var folder = new JButton("Open DICOM folder…");
    folder.setToolTipText("Import local DICOMs and ZIPs, including subfolders. No AI request.");
    folder.addActionListener(event -> openFolder.run());
    var hint = area(3, false);
    hint.setText(
        "Wait for import to finish. Check the study and exam in Compose. Review the images before approving a paid request.");
    var form = new JPanel(new BorderLayout(0, 10));
    form.add(folder, BorderLayout.NORTH);
    mode.getAccessibleContext().setAccessibleName("Research sensitivity");
    mode.setToolTipText(
        "High sensitivity separates subtle observations under Also check. Each read is a separate request.");
    baseline.addActionListener(e -> pilotNotes());
    var controls = new JPanel(new BorderLayout(0, 7));
    controls.add(hint, BorderLayout.NORTH);
    controls.add(pair(mode, new JButton(preview)));
    controls.add(baseline, BorderLayout.SOUTH);
    form.add(controls);
    form.add(queueStatus, BorderLayout.SOUTH);
    var top = new JPanel(new BorderLayout());
    top.add(form, BorderLayout.NORTH);
    start.add(top);
  }

  private void pilotNotes() {
    if (studyKey == null) return;
    var owner = decisions;
    var draft =
        owner.get("pilot") instanceof ObjectNode saved
            ? saved.deepCopy()
            : JsonNodeFactory.instance.objectNode();
    var current = review;
    if (AstraPilot.edit(this, draft, current) && owner == decisions && current == review) {
      decisions.set("pilot", draft);
      changed.run();
    }
  }

  private void mapWording() {
    var current = review;
    var item = list.getSelectedValue();
    if (current == null
        || item == null
        || item.mappingKey() == null
        || current.exam() != template
        || item.decision() == Decision.APPLIED) return;
    var change = AstraMappingDialog.edit(this, item);
    if (change == null
        || review != current
        || current.exam() != template
        || item != list.getSelectedValue()
        || item.decision() == Decision.APPLIED) return;
    try {
      history.mappings().replace(item.mappingKey(), item.savedMapping(), change.replacement());
    } catch (java.io.IOException failure) {
      JOptionPane.showMessageDialog(
          this,
          "Mapping not saved. Check the local mappings file or reopen the read if another window changed it.");
      return;
    }
    item.setMapping(change.replacement());
    display();
    edited();
    findSuggestions();
  }

  private void findSuggestions() {
    if (lookup != null) lookup.cancel(true);
    lookup = null;
    var current = review;
    if (current == null) return;
    for (var row : current.items()) row.semantic = null;
    updateActions();
    list.repaint();
    if (current.mappingsUnavailable() || current.exam() != template) return;
    var keys =
        current.items().stream()
            .filter(Item::semanticCandidate)
            .map(Item::mappingKey)
            .distinct()
            .toList();
    if (keys.isEmpty()) return;
    lookup =
        new SwingWorker<>() {
          @Override
          protected Map<AstraMappings.Key, AstraSemantic.Match> doInBackground() throws Exception {
            return AstraSemantic.find(keys, history.mappings().read(), encoder::encode);
          }

          @Override
          protected void done() {
            if (lookup != this || isCancelled() || current != review || template != current.exam())
              return;
            lookup = null;
            try {
              var matches = get();
              for (var row : current.items()) {
                if (row.semanticCandidate()) row.semantic = matches.get(row.mappingKey());
              }
              list.repaint();
              updateActions();
            } catch (InterruptedException interrupted) {
              Thread.currentThread().interrupt();
            } catch (ExecutionException failure) {
              warning.setText(
                  "Local suggestions unavailable. You can still review Astra and exact mappings.");
            }
          }
        };
    lookup.execute();
  }

  private void compareSuggestion() {
    var item = list.getSelectedValue();
    var current = review;
    if (item == null || !item.canCompare() || current == null || current.exam() != template) return;
    var match = item.semantic;
    if (!AstraMappingDialog.compare(this, item.mappingKey(), match)
        || current != review
        || current.exam() != template
        || item != list.getSelectedValue()
        || !item.canCompare()
        || item.semantic != match) return;
    try {
      var library = history.mappings().read();
      if (!match.wording().equals(library.get(match.example()))
          || library.containsKey(item.mappingKey())) {
        findSuggestions();
        return;
      }
    } catch (java.io.IOException unavailable) {
      findSuggestions();
      return;
    }
    item.edit(match.wording());
    display();
    edited();
  }

  void revealed(AstraReview read) {
    if (studyKey == null) return;
    var pilot =
        decisions.get("pilot") instanceof ObjectNode saved ? saved : decisions.putObject("pilot");
    AstraPilot.revealed(pilot, read);
    baseline.setText("View independent read…");
    changed.run();
  }

  void worklistAction(Runnable show, java.util.function.Predicate<AstraReview> verify) {
    worklist.addActionListener(e -> show.run());
    verifyRead = verify;
    worklist.setToolTipText("Watch folders, manage the research queue and open saved reads");
  }

  void invalidateEvidence() {
    if (review != null) clearRead();
  }

  AstraRead.Mode mode() {
    return (AstraRead.Mode) mode.getSelectedItem();
  }

  void queueStatus(String text) {
    queueStatus.setText(text);
  }

  void navigation(AstraNavigation navigation) {
    this.navigation = navigation;
  }

  void clearEvidence() {
    if (navigation != null) navigation.clear();
    verifiedImage = null;
    evidenceStatus = "";
    keep.setEnabled(false);
  }

  @Override
  public void removeNotify() {
    closeGallery();
    clearEvidence();
    super.removeNotify();
  }

  private Proposal proposal() {
    return review != null && citations.getSelectedItem() instanceof Citation c
        ? review.displayed(c)
        : null;
  }

  private void openGallery() {
    if (review == null
        || navigation == null
        || template != review.exam()
        || review.proposals().isEmpty()) return;
    if (gallery == null) {
      gallery =
          new AstraGallery(
              review,
              navigation,
              list::getSelectedValue,
              this::select,
              p -> {
                edited();
                if (p == proposal()) navigate();
                else if (proposal() == null
                    && !p.kept()
                    && list.getSelectedValue() != null
                    && list.getSelectedValue().source.citations().stream()
                        .anyMatch(c -> c.proposal() == p)) select(p);
              });
    }
    var active = gallery;
    active.showWindow(
        this,
        () -> {
          if (active == gallery) gallery = null;
        });
  }

  private void closeGallery() {
    if (gallery != null) gallery.close();
    gallery = null;
  }

  private void select(Proposal p) {
    var item = review.linkedItem(p, list.getSelectedValue());
    list.setSelectedValue(item, true);
    citations.setSelectedItem(p.citation(item));
  }

  private void navigate() {
    clearEvidence();
    var item = list.getSelectedValue();
    var p = proposal();
    updating = true;
    try {
      if (p != null) tray.setSelectedItem(p);
      else if (tray.getItemCount() > 0) tray.setSelectedIndex(0);
      tray.setToolTipText(
          p == null ? "Choose a suggested image" : "Suggested image · " + p.target.reason());
    } finally {
      updating = false;
    }
    updateActions();
    if (navigation == null
        || review == null
        || template != review.exam()
        || item == null
        || item.decision() == Decision.REJECTED
        || !isShowing()
        || !(citations.getSelectedItem() instanceof Citation c)
        || c.binding() == null) return;
    evidenceStatus = "Checking source frame…";
    updateActions();
    navigation.jump(
        review,
        c,
        pixels -> {
          verifiedImage = pixels;
          evidenceStatus =
              pixels == null ? "Frame unavailable. Use View PNG or capture manually." : "";
          updateActions();
        });
  }

  private void editImage() {
    var p = proposal();
    var item = list.getSelectedValue();
    var read = review;
    if (item == null
        || item.decision() != Decision.ACCEPTED
        || verifiedImage == null
        || !(citations.getSelectedItem() instanceof Citation c)) return;
    if (!navigation.onCitation(read, c)) {
      navigate();
      return;
    }
    var pixels = verifiedImage;
    if (p == null) {
      var options = read.replaceable(item, c);
      if (options.isEmpty()) return;
      var selected =
          JOptionPane.showInputDialog(
              this,
              "Use "
                  + c.source()
                  + " instead of the selected proposal? Draw any arrows on the new image.",
              "Replace key image",
              JOptionPane.PLAIN_MESSAGE,
              null,
              options.toArray(),
              options.getFirst());
      if (!(selected instanceof Proposal previous)
          || review != read
          || verifiedImage != pixels
          || item != list.getSelectedValue()
          || c != citations.getSelectedItem()) return;
      var replacement = ArrowAnnotationDialog.showDialog(this, pixels, List.of());
      if (replacement.accepted()
          && review == read
          && verifiedImage == pixels
          && item == list.getSelectedValue()
          && c == citations.getSelectedItem()
          && navigation.onCitation(read, c)
          && read.replace(previous, item, c, replacement.placements())) {
        edited();
        navigate();
      }
      return;
    }
    var result =
        ArrowAnnotationDialog.showDialog(
            this, pixels, AstraNavigation.initial(p, pixels.getWidth(), pixels.getHeight()));
    if (!result.accepted()
        || review != read
        || item != list.getSelectedValue()
        || p != proposal()
        || verifiedImage != pixels
        || !navigation.onCitation(read, c)) return;
    p.keep(item, result.placements());
    edited();
    navigate();
  }

  void study(String key, ExamTemplate exam, JsonNode state) {
    studyKey = key;
    template = exam;
    decisions =
        state instanceof ObjectNode object
            ? object.deepCopy()
            : JsonNodeFactory.instance.objectNode();
    updating = true;
    reads.removeAllItems();
    baseline.setEnabled(key != null);
    baseline.setText(
        decisions.path("pilot").has("firstReveal")
            ? "View independent read…"
            : "Independent read…");
    updating = false;
    clearRead();
  }

  void template(ExamTemplate exam) {
    if (template == exam) return;
    closeGallery();
    template = exam;
    clearEvidence();
    updateActions();
    findSuggestions();
  }

  // The viewer may switch asynchronously. Never select a different packet as a fallback.
  void selectRead(AstraQueue.Entry requested) {
    desiredRead = requested;
    updating = true;
    selectRequested();
    updating = false;
    clearRead();
  }

  private void selectRequested() {
    if (desiredRead == null || !desiredRead.matches(studyKey)) return;
    reads.setSelectedIndex(-1);
    for (int i = 0; i < reads.getItemCount(); i++) {
      if (reads
          .getItemAt(i)
          .report
          .packet()
          .getFileName()
          .toString()
          .equals(desiredRead.job().packet())) {
        desiredRead = null;
        reads.setSelectedIndex(i);
        return;
      }
    }
  }

  void reports(List<AiReports.Report> reports) {
    Read current = (Read) reads.getSelectedItem();
    updating = true;
    reads.removeAllItems();
    reports.stream().filter(AstraReview::supported).map(Read::new).forEach(reads::addItem);
    if (current != null && reports.contains(current.report())) reads.setSelectedItem(current);
    selectRequested();
    updating = false;
    if (current == null || !current.equals(reads.getSelectedItem())) clearRead();
  }

  ObjectNode state() {
    return decisions.deepCopy();
  }

  boolean showing(AstraReview candidate) {
    return candidate == review;
  }

  private void clearRead() {
    feedbackSession = null;
    closeGallery();
    if (lookup != null) lookup.cancel(true);
    lookup = null;
    generation++;
    clearEvidence();
    review = null;
    tray.removeAllItems();
    trayRow.setVisible(false);
    rows.clear();
    display();
    cards.show(body, "message");
    progress.setText("");
    warning.setText("");
    boolean available = studyKey != null && reads.getSelectedItem() != null;
    readChooser.setVisible(studyKey != null && reads.getItemCount() > 0);
    reveal.setEnabled(available);
    reads.setEnabled(studyKey != null && reads.getItemCount() > 0);
    message.setText(
        studyKey == null
            ? "Select a DICOM study to begin."
            : available
                ? "Read the study independently. Show findings when ready to compare the saved read with the source images."
                : desiredRead != null && desiredRead.matches(studyKey)
                    ? "The selected read is unavailable. Check the worklist or choose another saved read."
                    : "No saved Astra read for this study. Completed reads appear here.");
  }

  private void load() {
    var read = (Read) reads.getSelectedItem();
    if (read == null || studyKey == null) return;
    if (review != null) {
      clearRead();
      return;
    }
    String key = studyKey;
    int request = ++generation;
    reveal.setEnabled(false);
    message.setText("Opening saved research read…");
    new SwingWorker<AstraReview, Void>() {
      @Override
      protected AstraReview doInBackground() throws Exception {
        return AstraReview.load(key, read.report, history);
      }

      @Override
      protected void done() {
        if (request != generation) return;
        reveal.setEnabled(true);
        try {
          var result = get();
          if (!verifyRead.test(result)) {
            message.setText(
                "The loaded study does not match this read. Check the worklist, original images and exam template.");
            return;
          }
          showReview(result);
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
        } catch (ExecutionException error) {
          message.setText(
              "The structured read or its citations are unavailable. Check the saved text in Preview → AI reports.");
        }
      }
    }.execute();
  }

  private void showReview(AstraReview result) {
    review = result;
    review.restore(decisions);
    feedbackSession =
        feedback
        .new Session(
            review,
            () -> {
              learning.setText("Learning ⚠");
              learning.setToolTipText(
                  "Feedback could not be saved. Review decisions still use draft autosave.");
            });
    revealed(review);
    reveal.setText("Hide findings");
    tray.addItem("Key images (" + review.proposals().size() + ")");
    galleryButton.setText("Gallery (" + review.proposals().size() + ")…");
    review.proposals().forEach(tray::addItem);
    trayRow.setVisible(!review.proposals().isEmpty());
    rows.addAll(review.items());
    cards.show(body, "review");
    if (rows.isEmpty()) display();
    else {
      list.setSelectedIndex(0);
      list.ensureIndexIsVisible(0);
      if (reveal.isFocusOwner()) list.requestFocusInWindow();
    }
    findSuggestions();
  }

  private void display() {
    var item = list.getSelectedValue();
    updating = true;
    try {
      original.setText(
          item == null
              ? ""
              : (item.source.alsoCheck() ? "Also check · " : "")
                  + item.source.location()
                  + "  ·  "
                  + item.source.confidence()
                  + " confidence\n"
                  + item.source.detail());
      original.setCaretPosition(0);
      wording.setText(item == null ? "" : item.wording());
      wording.setCaretPosition(0);
      ComposerTextEditing.forgetHistory(wording);
      citations.removeAllItems();
      if (item != null) {
        item.source.citations().forEach(citations::addItem);
        item.source.citations().stream()
            .filter(c -> review.displayed(c) != null && !review.displayed(c).skipped)
            .min(
                java.util.Comparator.comparingInt(
                    c -> review.proposals().indexOf(review.displayed(c))))
            .ifPresent(citations::setSelectedItem);
      }
    } finally {
      updating = false;
    }
    navigate();
  }

  private void decide(Decision choice) {
    var item = list.getSelectedValue();
    if (item == null) return;
    boolean rejected = item.decision() == Decision.REJECTED;
    item.decide(choice);
    if (choice == Decision.REJECTED || choice == Decision.DEFERRED) clearEvidence();
    else if (rejected || verifiedImage == null) navigate();
    edited();
    list.requestFocusInWindow();
  }

  private void edited() {
    review.save(decisions);
    if (feedbackSession != null) feedbackSession.changed();
    changed.run();
    list.repaint();
    tray.repaint();
    updateActions();
  }

  void applied() {
    closeGallery();
    clearEvidence();
    for (var p : review.kept()) {
      p.applied = true;
      p.owner = null;
      p.arrows = List.of();
    }
    review.items().stream()
        .filter(i -> i.decision() == Decision.ACCEPTED)
        .forEach(i -> i.decide(Decision.APPLIED));
    edited();
  }

  private static String wordingTitle(Item item) {
    if (item == null) return "Report wording";
    if (item.decision() == Decision.APPLIED) return "Applied wording";
    if (item.wording().equals(item.withLevels)) return "My shorthand · with levels";
    if (item.originalWording()) return "Astra wording · as is";
    if (item.semantic != null && item.wording().equals(item.semantic.wording()))
      return "Semantic suggestion · verify";
    if (!item.wording().equals(item.suggestion())) return "Edited wording";
    return item.savedMapping() != null ? "Saved mapping · verify" : "My shorthand · edit as needed";
  }

  private void updateActions() {
    if (review == null) {
      reveal.setText("Show findings");
      return;
    }
    var item = list.getSelectedValue();
    boolean unlocked = item != null && item.decision() != Decision.APPLIED;
    compare.setVisible(unlocked && item.canCompare() && review.exam() == template);
    boolean single =
        item != null && review.items().stream().filter(i -> i.source == item.source).count() == 1;
    mapWording.setVisible(unlocked && single);
    mapWording.setEnabled(unlocked && item.mappingKey() != null && template == review.exam());
    mapWording.setText(
        item != null && item.savedMapping() != null ? "Edit mapping…" : "Map wording…");
    mapWording.setToolTipText(
        review.mappingsUnavailable()
            ? "Cannot read the local mappings file."
            : "Save your wording for future exact matches. This does not accept the finding.");
    useOriginal.setVisible(unlocked && single);
    useOriginal.setEnabled(unlocked && template == review.exam());
    wordingLabel.setText(wordingTitle(item));
    wording.setEditable(unlocked);
    reset.setEnabled(item != null);
    reset.setText(item != null && !unlocked ? "Revisit" : "Reset");
    reset.setToolTipText(
        item != null && !unlocked
            ? "Reopen this item after an undo. This does not remove existing report text."
            : "Restore this candidate and return it to pending");
    accept.setEnabled(unlocked && ComposerText.hasText(item.wording()));
    reject.setEnabled(unlocked);
    defer.setEnabled(unlocked);
    image.setEnabled(item != null);
    mild.setVisible(unlocked && review.exam() == ExamTemplate.SHOULDER && item.canConfirmMild());
    levels.setVisible(unlocked && item.canToggleLevels());
    levels.setText(
        item != null && item.wording().equals(item.withLevels) ? "Omit levels" : "Include levels");
    long accepted = review.items().stream().filter(i -> i.decision() == Decision.ACCEPTED).count();
    long pending = review.items().stream().filter(i -> i.decision() == Decision.PENDING).count();
    progress.setText(accepted + " accepted  ·  " + pending + " pending");
    boolean match = template == review.exam();
    galleryButton.setEnabled(match && navigation != null);
    if (gallery != null && gallery.framesChanged()) {
      closeGallery();
      if (isShowing() && match) openGallery();
    } else if (gallery != null) gallery.refresh();
    merge.setEnabled(match && accepted > 0);
    int kept = review.kept().size();
    merge.setText(
        kept == 0 ? "Apply reviewed…" : "Apply + " + kept + (kept == 1 ? " image…" : " images…"));
    var p = proposal();
    jump.setVisible(citations.getSelectedItem() instanceof Citation c && c.binding() != null);
    jump.setEnabled(match && item != null && item.decision() != Decision.REJECTED);
    citations.setToolTipText(
        citations.getSelectedItem() == null ? null : citations.getSelectedItem().toString());
    keep.setEnabled(
        match
            && p != null
            && !p.applied
            && !p.skipped
            && verifiedImage != null
            && item.decision() == Decision.ACCEPTED
            && (!p.kept() || p.owner == item));
    keep.setToolTipText(
        "Check the original DICOM and accept the wording first. Clear the proposed arrow to replace it.");
    boolean alternate =
        p == null
            && citations.getSelectedItem() instanceof Citation c
            && !review.replaceable(item, c).isEmpty();
    if (alternate) {
      keep.setEnabled(match && verifiedImage != null);
      keep.setToolTipText("Replace a suggested image for this finding with the selected citation.");
    }
    keep.setText(
        alternate ? "Use instead…" : p != null && p.kept() ? "Edit image…" : "Edit / keep…");
    skip.setEnabled(p != null && !p.applied);
    skip.setText(p != null && p.skipped ? "Restore" : "Skip");
    warning.setText(
        !match
            ? "Select " + review.exam() + " in Compose to apply this read."
            : !evidenceStatus.isEmpty()
                ? evidenceStatus
                : p != null && !p.skipped && !p.applied && item.decision() == Decision.PENDING
                    ? p.target.localized()
                        ? "Check the suggested location. Accept wording to edit or keep the image."
                        : "Local overview from a cited slice. Verify midline. No automatic arrow."
                    : rows.isEmpty()
                        ? "No findings returned. Check the full read and limitations."
                        : review.verifyNumbering()
                            ? "Verify vertebral numbering and levels before applying. See Full read."
                            : item != null && !unlocked
                                ? "Applied earlier. Edit in Compose or revisit after undo."
                                : "Only accepted wording can be applied. Check the full read for limitations.");
  }

  static boolean confirm(Component parent, AstraReview review, AstraReview.Merge merge) {
    JPanel panel = new JPanel(new BorderLayout(0, 8));
    var existing = area(6, false);
    existing.setColumns(50);
    existing.setText(merge.existing().isEmpty() ? "No current instructions" : merge.existing());
    existing.setCaretPosition(0);
    var addition = area(7, false);
    StringBuilder proposed = new StringBuilder(merge.addition());
    if (!merge.images().isEmpty()) {
      proposed.append("\n\nReviewed key images");
      for (var p : merge.images())
        proposed
            .append("\n")
            .append(p.id())
            .append("  ·  ")
            .append(p.arrows().size())
            .append(p.arrows().size() == 1 ? " arrow  ·  " : " arrows  ·  ")
            .append(p.caption());
    }
    addition.setText(proposed.toString());
    addition.setCaretPosition(0);
    panel.add(
        field("Current report  ·  Check for overlapping findings", existing), BorderLayout.NORTH);
    panel.add(
        field("Add to instructions  ·  " + merge.skipped() + " duplicate lines skipped", addition));
    JCheckBox verified =
        new JCheckBox(
            review.verifyNumbering()
                ? "I verified the numbering, side and wording against this study."
                : "I verified the location and wording against this study.");
    JPanel check = new JPanel(new BorderLayout());
    if (!review.numberingNote().isBlank()) {
      var note = area(3, false);
      note.setText(review.numberingNote());
      note.setCaretPosition(0);
      check.add(new JScrollPane(note));
    }
    check.add(verified, BorderLayout.SOUTH);
    panel.add(check, BorderLayout.SOUTH);
    JButton accept =
        new JButton(merge.images().isEmpty() ? "Add to instructions" : "Add wording and images");
    accept.setEnabled(false);
    verified.addItemListener(e -> accept.setEnabled(verified.isSelected()));
    boolean[] confirmed = {false};
    accept.addActionListener(
        e -> {
          confirmed[0] = verified.isSelected();
          SwingUtilities.getWindowAncestor(accept).dispose();
        });
    JOptionPane.showOptionDialog(
        parent,
        panel,
        "Review additions  ·  " + review.exam(),
        JOptionPane.DEFAULT_OPTION,
        JOptionPane.PLAIN_MESSAGE,
        null,
        new Object[] {"Cancel", accept},
        "Cancel");
    return confirmed[0];
  }

  private void showImage() {
    if (review == null || !(citations.getSelectedItem() instanceof Citation citation)) return;
    var path = review.report().packet().resolve("images").resolve(citation.id() + ".png");
    ImageIcon icon;
    try {
      byte[] bytes = java.nio.file.Files.readAllBytes(path);
      if (citation.binding() != null && !citation.binding().verifies(bytes)) {
        JOptionPane.showMessageDialog(this, "The saved image changed. Check the original DICOM.");
        return;
      }
      icon = new ImageIcon(bytes);
    } catch (java.io.IOException unavailable) {
      JOptionPane.showMessageDialog(this, "Saved image unavailable. Check the original DICOM.");
      return;
    }
    if (icon.getIconWidth() < 1) {
      JOptionPane.showMessageDialog(this, "Saved image unavailable. Check the original DICOM.");
      return;
    }
    var pane = new JScrollPane(new JLabel(icon));
    pane.setPreferredSize(
        new Dimension(
            Math.min(800, icon.getIconWidth() + 30), Math.min(650, icon.getIconHeight() + 30)));
    JOptionPane.showMessageDialog(
        this, pane, "Saved research image  ·  " + citation, JOptionPane.PLAIN_MESSAGE);
  }

  private void showText(String title, String text) {
    var area = area(25, false);
    area.setColumns(68);
    area.setText(text);
    area.setCaretPosition(0);
    JOptionPane.showMessageDialog(this, new JScrollPane(area), title, JOptionPane.PLAIN_MESSAGE);
  }

  private void bind(int key, Runnable run) {
    String id = "review-" + key;
    list.getInputMap().put(KeyStroke.getKeyStroke(key, 0), id);
    list.getActionMap()
        .put(
            id,
            new AbstractAction() {
              @Override
              public void actionPerformed(ActionEvent e) {
                run.run();
              }
            });
  }

  private static JPanel pair(Component left, Component right) {
    JPanel row = new JPanel(new BorderLayout(5, 0));
    row.add(left);
    row.add(right, BorderLayout.EAST);
    return row;
  }

  private static JTextArea area(int rows, boolean edit) {
    JTextArea area = new JTextArea(rows, 18);
    area.setEditable(edit);
    area.setLineWrap(true);
    area.setWrapStyleWord(true);
    if (!edit) area.setOpaque(false);
    return area;
  }

  private static JPanel field(String title, JTextArea area) {
    return field(new JLabel(title), area, null);
  }

  private static JPanel field(JLabel label, JTextArea area, JButton action) {
    JPanel box = new JPanel(new BorderLayout(0, 3));
    label.setLabelFor(area);
    box.add(action == null ? label : pair(label, action), BorderLayout.NORTH);
    box.add(new JScrollPane(area));
    return box;
  }

  private static final class RowRenderer extends JPanel implements ListCellRenderer<Item> {
    private final JLabel text = new JLabel();
    private final JLabel status = new JLabel();

    RowRenderer() {
      super(new BorderLayout(0, 2));
      setBorder(BorderFactory.createEmptyBorder(5, 7, 5, 7));
      text.setFont(text.getFont().deriveFont(Font.BOLD));
      add(text);
      add(status, BorderLayout.SOUTH);
    }

    @Override
    public Component getListCellRendererComponent(
        JList<? extends Item> list, Item item, int index, boolean selected, boolean focus) {
      setBackground(selected ? list.getSelectionBackground() : list.getBackground());
      Color foreground = selected ? list.getSelectionForeground() : list.getForeground();
      text.setForeground(foreground);
      status.setForeground(foreground);
      text.setText(
          (index + 1)
              + ".  "
              + (item.source.alsoCheck() ? "Also check · " : "")
              + item.wording().replace('\n', ' '));
      int count = item.source.citations().size();
      status.setText(
          switch (item.decision()) {
                case ACCEPTED -> "✓  Accepted";
                case DEFERRED -> "Deferred";
                case PENDING -> "Pending";
                case REJECTED -> "×  Rejected";
                case APPLIED -> "Applied";
              }
              + "   ·   "
              + (item.canCompare()
                  ? "Semantic  ·  "
                  : item.originalWording()
                      ? "Astra  ·  "
                      : item.savedMapping() != null && item.wording().equals(item.savedMapping())
                          ? "Exact  ·  "
                          : "")
              + item.source.confidence()
              + " confidence   ·   "
              + count
              + (count == 1 ? " citation" : " citations"));
      return this;
    }
  }
}

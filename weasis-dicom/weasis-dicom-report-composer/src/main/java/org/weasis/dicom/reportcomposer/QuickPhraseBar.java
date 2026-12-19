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
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Point;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.Popup;
import javax.swing.PopupFactory;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultHighlighter;
import javax.swing.text.Highlighter;
import javax.swing.text.JTextComponent;
import javax.swing.text.Position;
import org.weasis.core.ui.recorder.InteractionRecorder;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;
import org.weasis.dicom.reportcomposer.PhraseBlanks.Blank;
import org.weasis.dicom.reportcomposer.PhraseBlanks.EditResult;
import org.weasis.dicom.reportcomposer.PhraseBlanks.Kind;
import org.weasis.dicom.reportcomposer.ReportQuickPhrases.Phrase;
import org.weasis.dicom.reportcomposer.ShortcutLibrary.Shortcut;

/**
 * Inserts ordinary editable instructions; it never submits a finding or changes form selections.
 */
final class QuickPhraseBar extends JPanel {
  private static final int VISIBLE_PHRASES = 9;
  private static final int SEARCH_RESULTS = 8;
  private static final Pattern DETAIL = Pattern.compile("\\[[^\\[\\]\\r\\n]+\\]");
  private static final Highlighter.HighlightPainter BLANK_PAINTER =
      new DefaultHighlighter.DefaultHighlightPainter(new Color(217, 155, 38, 72));
  private final List<Object> blankHighlights = new ArrayList<>();
  private final JTextArea target;
  private final ShortcutLibrary library;
  private ExamTemplate exam = ExamTemplate.GENERAL;
  private String studyKey;
  private long contextVersion;
  private final JButton add;
  private final JButton manage;
  private final JLabel saveStatus = new JLabel(" ");
  private final JButton retry = new JButton("Retry save");
  private CompletableFuture<Void> observedSave;
  private final List<JButton> examButtons = new ArrayList<>();
  private final List<JButton> allButtons = new ArrayList<>();
  private final JButton more;
  private List<Shortcut> phrases = List.of();
  private JPopupMenu popup;
  private boolean available;
  private Position snippetStart;
  private Position snippetEnd;
  private final JTextField search = new JTextField();
  private final DefaultListModel<Shortcut> searchModel = new DefaultListModel<>();
  private final JList<Shortcut> searchList = new JList<>(searchModel);
  private final JScrollPane searchScroll = new JScrollPane(searchList);
  // A Popup, not a JPopupMenu: menus capture arrow, Enter and Esc keys the search field needs.
  private Popup searchPopup;
  private Dimension searchPopupSize;
  private Point searchPopupLocation;
  // Inline bracket chooser shown right above the editor whenever a [blank] is active.
  private final JPanel choiceStrip = new JPanel(new BorderLayout(0, 3));
  private final JLabel choiceTitle = new JLabel();
  private final JPanel choiceOptions = new WrapPanel(4, 3);
  private final JButton prevBlankButton = miniButton("◀");
  private final JButton nextBlankButton = miniButton("▶");
  private final JButton removeBlankButton = miniButton("×");
  private Blank activeBlank;
  private final Set<String> multiPicked = new LinkedHashSet<>();
  private boolean swallowNextKeyTyped;

  QuickPhraseBar(JTextArea target) {
    this(target, ShortcutLibrary.openDefault());
  }

  QuickPhraseBar(JTextArea target, ShortcutLibrary library) {
    super(new BorderLayout(0, 3));
    this.target = target;
    this.library = library;
    setOpaque(false);
    JPanel examRow = new JPanel(new GridBagLayout());
    examRow.setOpaque(false);
    for (int index = 0; index < VISIBLE_PHRASES; index++) {
      int phraseIndex = index;
      JButton button = button("");
      button.addActionListener(
          event -> {
            if (phraseIndex < phrases.size()) insertShortcut(phrases.get(phraseIndex));
          });
      examButtons.add(button);
      GridBagConstraints constraints = new GridBagConstraints();
      constraints.gridx = index % 3;
      constraints.gridy = index / 3;
      constraints.weightx = 1;
      constraints.fill = GridBagConstraints.HORIZONTAL;
      constraints.insets = new Insets(0, 0, 3, index % 3 == 2 ? 0 : 3);
      examRow.add(button, constraints);
    }
    configureSearch();
    JPanel top = new JPanel(new BorderLayout(0, 3));
    top.setOpaque(false);
    top.add(search, BorderLayout.NORTH);
    top.add(examRow, BorderLayout.CENTER);
    add(top, BorderLayout.NORTH);
    JPanel commonRow = new JPanel(new GridLayout(1, 3, 3, 0));
    commonRow.setOpaque(false);
    add = button("Add shortcut");
    add.setToolTipText("Highlight text in the instructions, then save it as a reusable shortcut");
    add.addActionListener(event -> addSelection(target));
    commonRow.add(add);
    more = button("More…");
    more.setToolTipText("All remaining shortcuts for this exam, including shared phrases");
    more.addActionListener(
        event -> {
          if (canInsert()) createMenu().show(more, 0, more.getHeight());
        });
    commonRow.add(more);
    manage = button("Manage…");
    manage.setToolTipText(
        "Search, edit, delete, pin, import or export shortcuts and view usage counts");
    manage.addActionListener(
        event -> {
          if (library.loadProblem() != null) {
            ComposerDialogSupport.showMessage(
                this, library.loadProblem(), "Shortcut library", JOptionPane.WARNING_MESSAGE);
          } else {
            ShortcutDialogs.manage(this, library, exam, this::libraryChanged);
          }
        });
    commonRow.add(manage);
    add(commonRow, BorderLayout.CENTER);
    JLabel hint = new JLabel("Quick add · click or press 1–9 for [choices] · Tab next");
    hint.setFont(hint.getFont().deriveFont(11f));
    configureChoiceStrip();
    JPanel footer = new JPanel(new BorderLayout(0, 3));
    footer.setOpaque(false);
    JPanel statusBlock = new JPanel(new BorderLayout());
    statusBlock.setOpaque(false);
    statusBlock.add(hint, BorderLayout.NORTH);
    JPanel statusRow = new JPanel(new BorderLayout());
    statusRow.setOpaque(false);
    saveStatus.setFont(saveStatus.getFont().deriveFont(11f));
    statusRow.add(saveStatus, BorderLayout.CENTER);
    retry.setFocusable(false);
    retry.setVisible(false);
    retry.addActionListener(
        event -> {
          library.retrySave();
          observeSave();
        });
    statusRow.add(retry, BorderLayout.EAST);
    statusBlock.add(statusRow, BorderLayout.SOUTH);
    footer.add(statusBlock, BorderLayout.NORTH);
    footer.add(choiceStrip, BorderLayout.SOUTH);
    add(footer, BorderLayout.SOUTH);
    target
        .getDocument()
        .addDocumentListener(
            new DocumentListener() {
              @Override
              public void insertUpdate(DocumentEvent event) {
                refreshBlankHighlights();
              }

              @Override
              public void removeUpdate(DocumentEvent event) {
                refreshBlankHighlights();
              }

              @Override
              public void changedUpdate(DocumentEvent event) {
                refreshBlankHighlights();
              }
            });
    target.addCaretListener(
        event -> {
          updateAddButton();
          refreshChoiceStrip();
        });
    target.addPropertyChangeListener(
        "enabled",
        event -> {
          updateAddButton();
          refreshChoiceStrip();
        });
    target.addPropertyChangeListener(
        "editable",
        event -> {
          updateAddButton();
          refreshChoiceStrip();
        });
    target.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mouseReleased(MouseEvent event) {
            if (!canInsert() || event.isPopupTrigger()) return;
            if (target.getSelectionStart() == target.getSelectionEnd()) {
              PhraseBlanks.atSelection(target.getText(), target.getCaretPosition(), target.getCaretPosition())
                  .ifPresent(blank -> target.select(blank.start(), blank.end()));
            }
          }
        });
    target.addKeyListener(
        new KeyAdapter() {
          @Override
          public void keyPressed(KeyEvent event) {
            swallowNextKeyTyped = false;
            if (handleEditorKeyPressed(event)) {
              event.consume();
            }
          }

          @Override
          public void keyTyped(KeyEvent event) {
            if (swallowNextKeyTyped) {
              swallowNextKeyTyped = false;
              event.consume();
            }
          }
        });
    setExam(ExamTemplate.GENERAL);
    setAvailable(false);
    if (library.loadProblem() != null) {
      saveStatus.setText("Shortcut library unavailable · see Manage…");
      saveStatus.setToolTipText(library.loadProblem());
    }
  }

  void setContext(ExamTemplate exam, String studyKey) {
    if (this.exam != exam || !Objects.equals(this.studyKey, studyKey)) {
      this.studyKey = studyKey;
      setExam(exam);
    }
  }

  void setExam(ExamTemplate exam) {
    dismissMenu();
    clearSnippet();
    clearSearch();
    this.exam = exam;
    contextVersion++;
    phrases = library.ranked(exam);
    for (int index = 0; index < examButtons.size(); index++) {
      JButton button = examButtons.get(index);
      boolean visible = index < phrases.size();
      button.setVisible(visible);
      if (visible) {
        Shortcut phrase = phrases.get(index);
        button.setText((phrase.pinned() ? "★ " : "") + shortLabel(phrase.label()));
        button.setToolTipText(
            phrase.label() + " · " + phrase.usesFor(exam) + " uses · " + phrase.text());
      }
    }
    revalidate();
    repaint();
  }

  void setAvailable(boolean available) {
    if (this.available && !available) contextVersion++;
    this.available = available;
    setEnabled(available);
    allButtons.forEach(button -> button.setEnabled(available));
    search.setEnabled(available);
    updateAddButton();
    if (!available) {
      dismissMenu();
      clearSnippet();
      clearSearch();
      hideChoiceStrip();
      refreshBlankHighlights();
    } else {
      refreshChoiceStrip();
      refreshBlankHighlights();
    }
  }

  private void configureSearch() {
    search.putClientProperty("JTextField.placeholderText", "Search phrases… (⌘K)");
    search.putClientProperty("JTextField.showClearButton", true);
    search.setFont(search.getFont().deriveFont(12f));
    search.setToolTipText(
        "Type any part of a phrase (letters in order work too) · ↑↓ choose · Enter insert · Esc"
            + " clear");
    search
        .getDocument()
        .addDocumentListener(
            new DocumentListener() {
              @Override
              public void insertUpdate(DocumentEvent event) {
                updateSearchResults();
              }

              @Override
              public void removeUpdate(DocumentEvent event) {
                updateSearchResults();
              }

              @Override
              public void changedUpdate(DocumentEvent event) {
                updateSearchResults();
              }
            });
    search.addKeyListener(
        new KeyAdapter() {
          @Override
          public void keyPressed(KeyEvent event) {
            switch (event.getKeyCode()) {
              case KeyEvent.VK_DOWN -> moveSearchSelection(1);
              case KeyEvent.VK_UP -> moveSearchSelection(-1);
              case KeyEvent.VK_ENTER -> insertSearchSelection();
              case KeyEvent.VK_ESCAPE -> {
                clearSearch();
                target.requestFocusInWindow();
              }
              default -> {
                return;
              }
            }
            event.consume();
          }
        });
    search.addFocusListener(
        new FocusAdapter() {
          @Override
          public void focusLost(FocusEvent event) {
            // Deferred so a click on a result is handled before the list closes.
            SwingUtilities.invokeLater(
                () -> {
                  if (!search.isFocusOwner()) hideSearchResults();
                });
          }
        });
    searchList.setFocusable(false);
    searchList.setFont(searchList.getFont().deriveFont(12f));
    searchList.setCellRenderer(
        new DefaultListCellRenderer() {
          @Override
          public Component getListCellRendererComponent(
              JList<?> list, Object value, int index, boolean selected, boolean focused) {
            super.getListCellRendererComponent(list, value, index, selected, focused);
            if (value instanceof Shortcut shortcut) {
              String text = shortcut.text().replace('\n', ' ');
              setText(
                  (shortcut.pinned() ? "★ " : "")
                      + shortcut.label()
                      + "  —  "
                      + (text.length() <= 70 ? text : text.substring(0, 69) + "…"));
            }
            return this;
          }
        });
    searchList.addMouseListener(
        new MouseAdapter() {
          @Override
          public void mousePressed(MouseEvent event) {
            int index = searchList.locationToIndex(event.getPoint());
            if (index >= 0) {
              searchList.setSelectedIndex(index);
              insertSearchSelection();
            }
          }
        });
    searchScroll.setFocusable(false);
  }

  private void updateSearchResults() {
    List<Shortcut> matches =
        canInsert()
            ? PhraseSearch.rank(
                search.getText(), phrases, Shortcut::label, Shortcut::text, SEARCH_RESULTS)
            : List.of();
    searchModel.clear();
    matches.forEach(searchModel::addElement);
    boolean noMatch = matches.isEmpty() && !search.getText().isBlank();
    search.putClientProperty("JComponent.outline", noMatch ? "error" : null);
    if (matches.isEmpty()) {
      hideSearchResults();
      return;
    }
    searchList.setSelectedIndex(0);
    showSearchResults();
  }

  private void showSearchResults() {
    if (!search.isShowing()) {
      hideSearchResults();
      return;
    }
    int rows = Math.min(searchModel.size(), SEARCH_RESULTS);
    Dimension cell =
        searchList
            .getCellRenderer()
            .getListCellRendererComponent(searchList, searchModel.get(0), 0, false, false)
            .getPreferredSize();
    Dimension size = new Dimension(Math.max(search.getWidth(), 320), cell.height * rows + 6);
    Point location = search.getLocationOnScreen();
    Point anchor = new Point(location.x, location.y + search.getHeight());
    if (searchPopup != null && size.equals(searchPopupSize) && anchor.equals(searchPopupLocation)) {
      searchList.revalidate();
      searchList.repaint();
      return;
    }
    hideSearchResults();
    searchScroll.setPreferredSize(size);
    searchPopupSize = size;
    searchPopupLocation = anchor;
    searchPopup = PopupFactory.getSharedInstance().getPopup(search, searchScroll, anchor.x, anchor.y);
    searchPopup.show();
  }

  private void hideSearchResults() {
    if (searchPopup != null) {
      searchPopup.hide();
      searchPopup = null;
      searchPopupSize = null;
      searchPopupLocation = null;
    }
  }

  private void moveSearchSelection(int delta) {
    if (searchModel.isEmpty()) return;
    int next =
        Math.floorMod(Math.max(searchList.getSelectedIndex(), 0) + delta, searchModel.size());
    searchList.setSelectedIndex(next);
    searchList.ensureIndexIsVisible(next);
  }

  private void insertSearchSelection() {
    Shortcut chosen = searchList.getSelectedValue();
    if (chosen == null && !searchModel.isEmpty()) chosen = searchModel.get(0);
    if (chosen == null) return;
    clearSearch();
    insertShortcut(chosen);
  }

  private void clearSearch() {
    hideSearchResults();
    if (!search.getText().isEmpty()) search.setText("");
    search.putClientProperty("JComponent.outline", null);
  }

  JTextField searchField() {
    return search;
  }

  void focusSearch() {
    if (!canInsert()) return;
    search.requestFocusInWindow();
    search.selectAll();
  }

  Optional<Blank> focusFirstBlank() {
    List<Blank> blanks = PhraseBlanks.findAll(target.getText());
    if (blanks.isEmpty()) return Optional.empty();
    Blank first = blanks.get(0);
    target.requestFocusInWindow();
    target.select(first.start(), first.end());
    refreshChoiceStrip();
    return Optional.of(first);
  }

  private void refreshBlankHighlights() {
    Highlighter highlighter = target.getHighlighter();
    for (Object tag : blankHighlights) {
      highlighter.removeHighlight(tag);
    }
    blankHighlights.clear();
    if (!available) return;
    for (Blank blank : PhraseBlanks.findAll(target.getText())) {
      try {
        blankHighlights.add(highlighter.addHighlight(blank.start(), blank.end(), BLANK_PAINTER));
      } catch (BadLocationException ignored) {
        // Ignore transient offsets while a document update is still in flight.
      }
    }
  }

  List<Shortcut> searchResults() {
    return java.util.Collections.list(searchModel.elements());
  }

  private JButton button(String label) {
    JButton button = new JButton(label);
    button.setFont(button.getFont().deriveFont(12f));
    button.setMargin(new Insets(3, 5, 3, 5));
    button.setMinimumSize(new Dimension(0, button.getPreferredSize().height));
    // Keep the editor selection and caret when inserting with the mouse.
    button.setFocusable(false);
    allButtons.add(button);
    return button;
  }

  /** The shortcuts not shown as buttons, under their category headings, unsorted ones last. */
  JPopupMenu createMenu() {
    dismissMenu();
    JPopupMenu menu = new JPopupMenu();
    Map<String, List<Shortcut>> groups = new LinkedHashMap<>();
    for (ShortcutCategory category : ShortcutCategory.values()) {
      groups.put(category.name(), new ArrayList<>());
    }
    groups.put(ShortcutCategory.NONE, new ArrayList<>());
    phrases.stream()
        .skip(VISIBLE_PHRASES)
        .forEach(phrase -> groups.get(phrase.category()).add(phrase));
    groups.forEach(
        (category, members) -> {
          if (members.isEmpty()) return;
          if (menu.getComponentCount() > 0) menu.addSeparator();
          menu.add(
              heading(
                  ShortcutCategory.of(category).map(ShortcutCategory::label).orElse("Unsorted")));
          members.forEach(phrase -> addMenuPhrase(menu, phrase));
        });
    if (menu.getComponentCount() == 0) {
      JMenuItem empty = new JMenuItem("All shortcuts are shown above");
      empty.setEnabled(false);
      menu.add(empty);
    }
    popup = menu;
    return menu;
  }

  private static JMenuItem heading(String text) {
    JMenuItem heading = new JMenuItem(text);
    heading.setEnabled(false);
    heading.setFont(heading.getFont().deriveFont(Font.BOLD));
    return heading;
  }

  private void addMenuPhrase(JPopupMenu menu, Shortcut phrase) {
    JMenuItem item = new JMenuItem((phrase.pinned() ? "★ " : "") + phrase.label());
    Shortcut latest = library.find(phrase.id()).orElse(phrase);
    item.setToolTipText(latest.usesFor(exam) + " uses · " + latest.text());
    item.addActionListener(
        event -> {
          // A menu opened for a previous study or exam must not edit the new study.
          if (popup == menu) insertShortcut(phrase);
        });
    menu.add(item);
  }

  private static String shortLabel(String label) {
    return label.length() <= 20 ? label : label.substring(0, 19) + "…";
  }

  private void updateAddButton() {
    if (add != null)
      add.setEnabled(
          canInsert()
              && library.loadProblem() == null
              && target.getSelectedText() != null
              && !target.getSelectedText().isBlank());
  }

  private void addSelection(JTextComponent source) {
    String selected = source.getSelectedText();
    if (!available
        || !source.isEnabled()
        || !source.isEditable()
        || selected == null
        || selected.isBlank()
        || library.loadProblem() != null) return;
    ShortcutDialogs.edit(this, library, exam, null, selected, this::libraryChanged);
  }

  private void libraryChanged() {
    // Explicit library edits can refresh the buttons immediately; mere use never reorders them.
    setExam(exam);
    observeSave();
  }

  private void insertShortcut(Shortcut shortcut) {
    if (!canInsert()) return;
    var current = library.find(shortcut.id());
    if (current.isEmpty() || !current.get().appliesTo(exam)) return;
    insert(current.get().phrase());
    library.recordUse(shortcut.id(), exam);
    InteractionRecorder.record(
        "phrase",
        Map.of(
            "id", shortcut.id(),
            "category", String.valueOf(current.get().category()),
            "exam", exam.name()));
    for (int i = 0; i < Math.min(examButtons.size(), phrases.size()); i++) {
      Shortcut latest = library.find(phrases.get(i).id()).orElse(phrases.get(i));
      examButtons
          .get(i)
          .setToolTipText(
              latest.label() + " · " + latest.usesFor(exam) + " uses · " + latest.text());
    }
    observeSave();
  }

  private void observeSave() {
    CompletableFuture<Void> saving = library.pendingSave();
    observedSave = saving;
    saveStatus.setText("Saving shortcuts…");
    retry.setVisible(false);
    saving.whenComplete(
        (ignored, error) ->
            SwingUtilities.invokeLater(
                () -> {
                  if (observedSave != saving) return;
                  saveStatus.setText(
                      error == null
                          ? "Shortcuts saved locally"
                          : "Shortcut save failed · kept in memory");
                  retry.setVisible(error != null);
                }));
  }

  void close() {
    hideSearchResults();
    library.close();
  }

  @Override
  public void removeNotify() {
    hideSearchResults();
    super.removeNotify();
  }

  void installTextMenus(Component root) {
    if (root instanceof JTextComponent text
        && text.isEditable()
        && !(text instanceof javax.swing.JPasswordField)
        && SwingUtilities.getAncestorOfClass(JSpinner.class, text) == null
        && SwingUtilities.getAncestorOfClass(JComboBox.class, text) == null
        && text.getClientProperty(QuickPhraseBar.class) == null) {
      text.putClientProperty(QuickPhraseBar.class, Boolean.TRUE);
      JPopupMenu menu = text.getComponentPopupMenu();
      if (menu == null) {
        menu = new JPopupMenu();
        JMenuItem cut = new JMenuItem("Cut");
        cut.addActionListener(event -> text.cut());
        JMenuItem copy = new JMenuItem("Copy");
        copy.addActionListener(event -> text.copy());
        JMenuItem paste = new JMenuItem("Paste");
        paste.addActionListener(event -> text.paste());
        JMenuItem select = new JMenuItem("Select all");
        select.addActionListener(event -> text.selectAll());
        menu.add(cut);
        menu.add(copy);
        menu.add(paste);
        menu.add(select);
        menu.addPopupMenuListener(
            new PopupMenuListener() {
              @Override
              public void popupMenuWillBecomeVisible(PopupMenuEvent event) {
                boolean selection = text.getSelectionStart() != text.getSelectionEnd();
                cut.setEnabled(text.isEnabled() && text.isEditable() && selection);
                copy.setEnabled(selection);
                paste.setEnabled(text.isEnabled() && text.isEditable());
                select.setEnabled(text.isEnabled());
              }

              @Override
              public void popupMenuWillBecomeInvisible(PopupMenuEvent event) {}

              @Override
              public void popupMenuCanceled(PopupMenuEvent event) {}
            });
        text.setComponentPopupMenu(menu);
      }
      if (menu.getComponentCount() > 0) menu.addSeparator();
      JMenuItem save = new JMenuItem("Add shortcut…");
      long[] openedContext = {-1};
      menu.addPopupMenuListener(
          new PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(PopupMenuEvent event) {
              openedContext[0] = contextVersion;
              String selected = text.getSelectedText();
              save.setEnabled(
                  available
                      && text.isEnabled()
                      && text.isEditable()
                      && library.loadProblem() == null
                      && selected != null
                      && !selected.isBlank());
            }

            @Override
            public void popupMenuWillBecomeInvisible(PopupMenuEvent event) {}

            @Override
            public void popupMenuCanceled(PopupMenuEvent event) {}
          });
      save.addActionListener(
          event -> {
            if (openedContext[0] == contextVersion) addSelection(text);
          });
      menu.add(save);
    }
    if (root instanceof Container container) {
      for (Component child : container.getComponents()) installTextMenus(child);
    }
  }

  private void dismissMenu() {
    if (popup != null) {
      popup.setVisible(false);
      popup = null;
    }
  }

  private boolean canInsert() {
    return available && isEnabled() && target.isEnabled() && target.isEditable();
  }

  void insert(Phrase phrase) {
    if (!canInsert()) return;
    clearSnippet();
    String text = target.getText();
    int start = target.getSelectionStart();
    int end = target.getSelectionEnd();
    // Only whole selected lines are replaced; otherwise the phrase goes on its own line after the
    // caret's line, so it never splits a line or a [detail] still selected in the last phrase.
    boolean wholeLines =
        start < end && isLineStart(text, start) && (isLineStart(text, end) || isLineEnd(text, end));
    if (!wholeLines) {
      start = end = isLineStart(text, end) ? end : lineEnd(text, end);
      target.select(start, end);
    }
    String before = isLineStart(text, start) ? "" : "\n";
    String after = isLineEnd(text, end) ? "" : "\n";
    target.replaceSelection(before + phrase.text() + after);
    int insertedStart = start + before.length();
    try {
      snippetStart = target.getDocument().createPosition(insertedStart);
      snippetEnd = target.getDocument().createPosition(insertedStart + phrase.text().length());
    } catch (BadLocationException error) {
      throw new IllegalStateException("Inserted quick phrase is outside the editor", error);
    }
    target.requestFocusInWindow();
    target.setCaretPosition(insertedStart);
    if (!selectNextDetail(false)) {
      target.setCaretPosition(insertedStart + phrase.text().length());
    }
    refreshChoiceStrip();
  }

  private void configureChoiceStrip() {
    choiceStrip.setBorder(
        BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(UIManager.getColor("Component.borderColor")),
            BorderFactory.createEmptyBorder(4, 6, 4, 6)));
    choiceStrip.setVisible(false);
    choiceTitle.setFont(choiceTitle.getFont().deriveFont(Font.BOLD, 11f));
    JPanel header = new JPanel(new BorderLayout(4, 0));
    header.setOpaque(false);
    header.add(choiceTitle, BorderLayout.CENTER);
    JPanel nav = new JPanel(new FlowLayout(FlowLayout.TRAILING, 2, 0));
    nav.setOpaque(false);
    prevBlankButton.setToolTipText("Previous blank (Shift+Tab)");
    prevBlankButton.addActionListener(event -> navigateBlank(true));
    nextBlankButton.setToolTipText("Next blank (Tab)");
    nextBlankButton.addActionListener(event -> navigateBlank(false));
    removeBlankButton.setToolTipText("Remove this blank");
    removeBlankButton.addActionListener(event -> removeActiveBlank());
    nav.add(prevBlankButton);
    nav.add(nextBlankButton);
    nav.add(removeBlankButton);
    header.add(nav, BorderLayout.EAST);
    choiceOptions.setOpaque(false);
    choiceStrip.add(header, BorderLayout.NORTH);
    choiceStrip.add(choiceOptions, BorderLayout.CENTER);
  }

  private static JButton miniButton(String text) {
    JButton button = new JButton(text);
    button.setFont(button.getFont().deriveFont(11f));
    button.setMargin(new Insets(1, 5, 1, 5));
    button.setFocusable(false);
    return button;
  }

  private static JButton choiceButton(String text) {
    JButton button = new JButton(text);
    button.setFont(button.getFont().deriveFont(11.5f));
    button.setMargin(new Insets(2, 6, 2, 6));
    button.setFocusable(false);
    return button;
  }

  private static JToggleButton multiChoiceButton(String text) {
    JToggleButton button = new JToggleButton(text);
    button.setFont(button.getFont().deriveFont(11.5f));
    button.setMargin(new Insets(2, 6, 2, 6));
    button.setFocusable(false);
    return button;
  }

  JPanel choiceStripPanel() {
    return choiceStrip;
  }

  Blank activeBlank() {
    return activeBlank;
  }

  private boolean handleEditorKeyPressed(KeyEvent event) {
    if (!canInsert()) return false;
    int modifiers = event.getModifiersEx();
    int code = event.getKeyCode();
    if (code == KeyEvent.VK_TAB && (modifiers & ~KeyEvent.SHIFT_DOWN_MASK) == 0) {
      if (activeBlank != null && activeBlank.kind() == Kind.MULTI_CHOICE && !multiPicked.isEmpty()) {
        applyMultiSelection();
        return true;
      }
      return selectNextDetail(event.isShiftDown());
    }
    if (activeBlank == null || modifiers != 0) return false;
    boolean fullSelected =
        target.getSelectionStart() == activeBlank.start()
            && target.getSelectionEnd() == activeBlank.end();
    if (code == KeyEvent.VK_ESCAPE) {
      int end = activeBlank.end();
      multiPicked.clear();
      target.setCaretPosition(Math.min(end, target.getDocument().getLength()));
      hideChoiceStrip();
      return true;
    }
    if (fullSelected && activeBlank.hasChoices()) {
      int digit = digitChoiceIndex(code);
      if (digit >= 0 && digit < activeBlank.options().size()) {
        swallowNextKeyTyped = true;
        if (activeBlank.kind() == Kind.SINGLE_CHOICE) {
          applyChoice(activeBlank.options().get(digit));
        } else {
          toggleMultiOption(activeBlank.options().get(digit));
        }
        return true;
      }
    }
    if (code == KeyEvent.VK_ENTER) {
      if (activeBlank.kind() == Kind.MULTI_CHOICE && !multiPicked.isEmpty()) {
        swallowNextKeyTyped = true;
        applyMultiSelection();
        return true;
      }
      if (fullSelected && activeBlank.kind() == Kind.OPTIONAL_DEFAULT) {
        swallowNextKeyTyped = true;
        applyChoice(activeBlank.inner());
        return true;
      }
    }
    return false;
  }

  private static int digitChoiceIndex(int keyCode) {
    if (keyCode >= KeyEvent.VK_1 && keyCode <= KeyEvent.VK_9) return keyCode - KeyEvent.VK_1;
    if (keyCode >= KeyEvent.VK_NUMPAD1 && keyCode <= KeyEvent.VK_NUMPAD9)
      return keyCode - KeyEvent.VK_NUMPAD1;
    return -1;
  }

  private void refreshChoiceStrip() {
    if (!canInsert()) {
      hideChoiceStrip();
      return;
    }
    String text = target.getText();
    Blank found =
        PhraseBlanks.atSelection(text, target.getSelectionStart(), target.getSelectionEnd())
            .orElse(null);
    if (found == null) {
      hideChoiceStrip();
      return;
    }
    boolean changed = !found.equals(activeBlank);
    activeBlank = found;
    if (changed) {
      multiPicked.clear();
    }
    List<Blank> allBlanks = PhraseBlanks.findAll(text);
    int position = allBlanks.indexOf(found);
    String counter =
        allBlanks.size() > 1 && position >= 0
            ? " · " + (position + 1) + "/" + allBlanks.size()
            : "";
    prevBlankButton.setVisible(allBlanks.size() > 1);
    nextBlankButton.setVisible(allBlanks.size() > 1);
    prevBlankButton.setEnabled(position > 0);
    nextBlankButton.setEnabled(position >= 0 && position < allBlanks.size() - 1);
    String heading =
        switch (found.kind()) {
          case SINGLE_CHOICE -> "Choose (click or 1–" + Math.min(9, found.options().size()) + ")" + counter;
          case MULTI_CHOICE -> "Pick 1 or more (Enter/Apply)" + counter;
          case OPTIONAL_DEFAULT -> "Optional detail" + counter;
          case FREE_FILL -> "Type [" + found.inner() + "]" + counter;
        };
    choiceTitle.setText(heading);
    rebuildChoiceButtons(found);
    choiceStrip.setVisible(true);
    choiceStrip.revalidate();
    choiceStrip.repaint();
    revalidate();
  }

  private void rebuildChoiceButtons(Blank blank) {
    choiceOptions.removeAll();
    switch (blank.kind()) {
      case SINGLE_CHOICE -> {
        for (int i = 0; i < blank.options().size(); i++) {
          String option = blank.options().get(i);
          String prefix = i < 9 ? (i + 1) + " " : "";
          JButton pill = choiceButton(prefix + option);
          pill.addActionListener(event -> applyChoice(option));
          choiceOptions.add(pill);
        }
      }
      case MULTI_CHOICE -> {
        for (int i = 0; i < blank.options().size(); i++) {
          String option = blank.options().get(i);
          String prefix = i < 9 ? (i + 1) + " " : "";
          JToggleButton pill = multiChoiceButton(prefix + option);
          pill.setSelected(multiPicked.contains(option));
          pill.addActionListener(event -> toggleMultiOption(option));
          choiceOptions.add(pill);
        }
        JButton apply =
            choiceButton(multiPicked.isEmpty() ? "Apply" : "Apply (" + multiPicked.size() + ")");
        apply.setEnabled(!multiPicked.isEmpty());
        apply.addActionListener(event -> applyMultiSelection());
        choiceOptions.add(apply);
      }
      case OPTIONAL_DEFAULT -> {
        JButton keep = choiceButton("↵ Keep \"" + shortLabel(blank.inner()) + "\"");
        keep.setToolTipText("Keep without brackets (Enter)");
        keep.addActionListener(event -> applyChoice(blank.inner()));
        choiceOptions.add(keep);
      }
      case FREE_FILL -> {
        JLabel note = new JLabel("Type directly to replace, or click × to remove.");
        note.setFont(note.getFont().deriveFont(11f));
        choiceOptions.add(note);
      }
    }
  }

  private void toggleMultiOption(String option) {
    if (activeBlank == null || activeBlank.kind() != Kind.MULTI_CHOICE) return;
    if (!multiPicked.remove(option)) {
      multiPicked.add(option);
    }
    rebuildChoiceButtons(activeBlank);
    choiceOptions.revalidate();
    choiceOptions.repaint();
  }

  private void applyMultiSelection() {
    if (activeBlank == null || multiPicked.isEmpty()) return;
    // Preserve the option order shown on the buttons.
    List<String> ordered =
        activeBlank.options().stream().filter(multiPicked::contains).toList();
    applyChoice(PhraseBlanks.formatMultiSelection(ordered));
  }

  private void applyChoice(String value) {
    if (!canInsert() || activeBlank == null) return;
    Blank targetBlank = activeBlank;
    multiPicked.clear();
    target.select(targetBlank.start(), targetBlank.end());
    target.replaceSelection(value);
    target.requestFocusInWindow();
    if (!advanceAfterEdit()) {
      refreshChoiceStrip();
    }
  }

  private void removeActiveBlank() {
    if (!canInsert() || activeBlank == null) return;
    Blank targetBlank = activeBlank;
    multiPicked.clear();
    String before = target.getText();
    EditResult edited = PhraseBlanks.remove(before, targetBlank);
    applyMinimalDiff(before, edited.text(), edited.caret());
    target.requestFocusInWindow();
    if (!advanceAfterEdit()) {
      refreshChoiceStrip();
    }
  }

  private void applyMinimalDiff(String before, String after, int caret) {
    int prefix = 0;
    int maxPrefix = Math.min(before.length(), after.length());
    while (prefix < maxPrefix && before.charAt(prefix) == after.charAt(prefix)) {
      prefix++;
    }
    int beforeEnd = before.length();
    int afterEnd = after.length();
    while (beforeEnd > prefix
        && afterEnd > prefix
        && before.charAt(beforeEnd - 1) == after.charAt(afterEnd - 1)) {
      beforeEnd--;
      afterEnd--;
    }
    target.select(prefix, beforeEnd);
    target.replaceSelection(after.substring(prefix, afterEnd));
    target.setCaretPosition(Math.max(0, Math.min(caret, target.getDocument().getLength())));
  }

  private boolean advanceAfterEdit() {
    if (selectNextDetail(false)) {
      refreshChoiceStrip();
      return true;
    }
    // If no more blanks forward in the current snippet, see if there is another blank on the same line.
    if (snippetStart != null && snippetEnd != null) {
      int pos = Math.min(snippetEnd.getOffset(), target.getDocument().getLength());
      target.setCaretPosition(pos);
    }
    return false;
  }

  private void navigateBlank(boolean backwards) {
    if (!canInsert()) return;
    if (selectNextDetail(backwards)) {
      target.requestFocusInWindow();
      refreshChoiceStrip();
      return;
    }
    // Allow Prev/Next buttons to walk across all blanks in the document.
    List<Blank> blanks = PhraseBlanks.findAll(target.getText());
    if (blanks.isEmpty()) return;
    int current = activeBlank == null ? -1 : blanks.indexOf(activeBlank);
    int next = backwards ? current - 1 : current + 1;
    if (next >= 0 && next < blanks.size()) {
      Blank chosen = blanks.get(next);
      target.select(chosen.start(), chosen.end());
      target.requestFocusInWindow();
      refreshChoiceStrip();
    }
  }

  private void hideChoiceStrip() {
    activeBlank = null;
    multiPicked.clear();
    if (choiceStrip.isVisible()) {
      choiceStrip.setVisible(false);
      choiceOptions.removeAll();
      revalidate();
      repaint();
    }
  }

  /** Wrapping flow panel whose preferred height accounts for its current width. */
  private static final class WrapPanel extends JPanel {
    private final int hgap;
    private final int vgap;

    WrapPanel(int hgap, int vgap) {
      super(new FlowLayout(FlowLayout.LEADING, hgap, vgap));
      this.hgap = hgap;
      this.vgap = vgap;
    }

    @Override
    public Dimension getPreferredSize() {
      int width = getWidth();
      if (width <= 0 && getParent() != null) width = getParent().getWidth();
      if (width <= 0) width = 380;
      Insets insets = getInsets();
      int maxWidth = Math.max(80, width - insets.left - insets.right - hgap * 2);
      int x = 0;
      int y = insets.top + vgap;
      int rowHeight = 0;
      for (Component child : getComponents()) {
        if (!child.isVisible()) continue;
        Dimension d = child.getPreferredSize();
        if (x > 0 && x + hgap + d.width > maxWidth) {
          y += rowHeight + vgap;
          x = 0;
          rowHeight = 0;
        }
        x += (x == 0 ? 0 : hgap) + d.width;
        rowHeight = Math.max(rowHeight, d.height);
      }
      y += rowHeight + vgap + insets.bottom;
      return new Dimension(width, y);
    }
  }

  private static boolean isLineStart(String text, int offset) {
    return offset == 0 || text.charAt(offset - 1) == '\n';
  }

  private static boolean isLineEnd(String text, int offset) {
    return offset == text.length() || text.charAt(offset) == '\n';
  }

  private static int lineEnd(String text, int offset) {
    int newline = text.indexOf('\n', offset);
    return newline < 0 ? text.length() : newline;
  }

  boolean selectNextDetail(boolean backwards) {
    if (!canInsert()) return false;
    String text = target.getText();
    boolean insideSnippet =
        snippetStart != null
            && snippetEnd != null
            && target.getSelectionStart() >= snippetStart.getOffset()
            && target.getSelectionEnd() <= snippetEnd.getOffset();
    int regionStart = insideSnippet ? snippetStart.getOffset() : 0;
    int regionEnd = insideSnippet ? snippetEnd.getOffset() : text.length();
    if (!insideSnippet && snippetStart != null && snippetEnd != null) {
      // Outside the snippet: only jump across document blanks if the user explicitly clicked one.
      if (activeBlank == null) return false;
    }
    Matcher matcher = DETAIL.matcher(text);
    matcher.region(regionStart, regionEnd);
    int start = -1;
    int end = -1;
    while (matcher.find()) {
      if (backwards && matcher.end() <= target.getSelectionStart()) {
        start = matcher.start();
        end = matcher.end();
      } else if (!backwards && matcher.start() >= target.getSelectionEnd()) {
        start = matcher.start();
        end = matcher.end();
        break;
      }
    }
    if (start < 0) return false;
    target.select(start, end);
    return true;
  }

  private void clearSnippet() {
    snippetStart = null;
    snippetEnd = null;
  }
}

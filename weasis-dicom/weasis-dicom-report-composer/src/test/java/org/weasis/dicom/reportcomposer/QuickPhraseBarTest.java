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

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.KeyEvent;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JButton;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.event.PopupMenuEvent;
import org.junit.jupiter.api.Test;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;
import org.weasis.dicom.reportcomposer.ReportQuickPhrases.Phrase;

class QuickPhraseBarTest {
  @Test
  void clickingAPhrasePreservesSurroundingInstructionsAndTriggersTheExistingSaveWatcher()
      throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.KNEE);
          f.text.setText("Keep this finding.\nKeep this instruction.");
          f.text.setCaretPosition("Keep this finding.".length());
          AtomicReference<String> saved = new AtomicReference<>();
          ComposerFormState.watch(f.text, () -> saved.set(f.text.getText()));
          button(f.bar, "Prepatellar edema").doClick(0);
          assertEquals(
              "Keep this finding.\nMild prepatellar soft tissue edema.\nKeep this instruction.",
              f.text.getText());
          assertEquals(f.text.getText(), saved.get());
          assertEquals(
              f.text.getText().indexOf("\nKeep this instruction."), f.text.getCaretPosition());
          menuItem(f.bar, "Motion limit").doClick(0);
          assertTrue(
              f.text
                  .getText()
                  .contains("edema.\nLimited exam due to motion.\nKeep this instruction."));
        });
  }

  @Test
  void replacingSelectedTextDoesNotEraseTheRestOfTheReport() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.KNEE);
          f.text.setText("Before.\nreplace me\nAfter.");
          f.text.select(8, 18);
          button(f.bar, "Quad tendinosis").doClick(0);
          assertEquals("Before.\nMild quadriceps tendinosis.\nAfter.", f.text.getText());
        });
  }

  @Test
  void aPhraseGoesOnItsOwnLineInsteadOfSplittingTheCaretsLine() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.KNEE);
          f.text.setText("Keep this finding.\nKeep this instruction.");
          f.text.setCaretPosition("Keep this".length());
          button(f.bar, "Quad tendinosis").doClick(0);
          assertEquals(
              "Keep this finding.\nMild quadriceps tendinosis.\nKeep this instruction.",
              f.text.getText());

          f.text.setCaretPosition(f.text.getText().indexOf("Keep this instruction."));
          button(f.bar, "Prepatellar edema").doClick(0);
          f.text.select(5, 9);
          menuItem(f.bar, "Motion limit").doClick(0);
          assertEquals(
              """
              Keep this finding.
              Limited exam due to motion.
              Mild quadriceps tendinosis.
              Mild prepatellar soft tissue edema.
              Keep this instruction.""",
              f.text.getText());
        });
  }

  @Test
  void aPhraseClickedWhileADetailIsSelectedLeavesTheDetailInPlace() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.SHOULDER);
          button(f.bar, "Paralabral cyst").doClick(0);
          assertEquals("[size]", f.text.getSelectedText());
          button(f.bar, "Cuff repair").doClick(0);
          assertEquals(
              "A [size] [location] paralabral cyst suggests an occult tear of the adjacent labrum.\n"
                  + "Postsurgical changes related to rotator cuff repair.",
              f.text.getText());
        });
  }

  @Test
  void detailsRemainNavigableAfterTypingAndOtherKeysRetainTheirNormalBehavior() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.SHOULDER);
          f.text.setText("Existing [unrelated] text.\n");
          f.text.setCaretPosition(f.text.getText().length());
          button(f.bar, "Paralabral cyst").doClick(0);
          assertEquals("[size]", f.text.getSelectedText());
          f.text.replaceSelection("9 mm");
          assertFalse(f.key(KeyEvent.VK_1, 0).isConsumed());
          assertFalse(f.key(KeyEvent.VK_TAB, KeyEvent.CTRL_DOWN_MASK).isConsumed());
          assertTrue(f.key(KeyEvent.VK_TAB, 0).isConsumed());
          assertEquals("[location]", f.text.getSelectedText());
          f.text.replaceSelection("superior posterior");
          assertFalse(f.key(KeyEvent.VK_TAB, 0).isConsumed());
          assertEquals(
              "Existing [unrelated] text.\nA 9 mm superior posterior paralabral cyst suggests an occult tear of the adjacent labrum.",
              f.text.getText());

          f.bar.insert(new Phrase("Details", "[side] at [level]."));
          assertEquals("[side]", f.text.getSelectedText());
          assertTrue(f.key(KeyEvent.VK_TAB, 0).isConsumed());
          assertEquals("[level]", f.text.getSelectedText());
          assertTrue(f.key(KeyEvent.VK_TAB, KeyEvent.SHIFT_DOWN_MASK).isConsumed());
          assertEquals("[side]", f.text.getSelectedText());
        });
  }

  @Test
  void examChangesUpdateButtonsAndMoreWithoutChangingExistingText() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.KNEE);
          f.text.setText("Existing study text.");
          JMenuItem extra = menuItem(f.bar, "ACL reconstruction");
          extra.doClick(0);
          assertTrue(f.text.getText().contains("Postsurgical changes of ACL reconstruction"));
          String before = f.text.getText();
          f.bar.setExam(ExamTemplate.ANKLE);
          assertEquals(before, f.text.getText());
          button(f.bar, "Post tib tenosyn").doClick(0);
          assertTrue(f.text.getText().contains("posterior tibial tenosynovitis."));
          extra.doClick(0);
          assertEquals(
              1, f.text.getText().split("ACL reconstruction", -1).length - 1);
        });
  }

  @Test
  void staleMenusAndPlaceholderNavigationCannotEditANewStudy() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.LUMBAR_SPINE);
          button(f.bar, "Hemangioma").doClick(0);
          assertEquals("[level]", f.text.getSelectedText());
          JMenuItem old = menuItem(f.bar, "Perineural cysts");
          f.bar.setAvailable(false);
          f.text.setEnabled(false);
          f.bar.insert(ReportQuickPhrases.MOTION);
          assertFalse(f.text.getText().contains("motion"));
          f.text.setText("New study instructions.");
          f.text.setEnabled(true);
          f.bar.setExam(ExamTemplate.LUMBAR_SPINE);
          f.bar.setAvailable(true);
          old.doClick(0);
          assertFalse(f.key(KeyEvent.VK_TAB, 0).isConsumed());
          assertEquals("New study instructions.", f.text.getText());
          f.text.setEditable(false);
          menuItem(f.bar, "Motion limit").doClick(0);
          assertEquals("New study instructions.", f.text.getText());
        });
  }

  @Test
  void usagePromotesPhrasesOnlyWhenTheStudyChangesAndPinsRemainFirst() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.KNEE);
          f.bar.setContext(ExamTemplate.KNEE, "study-a");
          String first = button(f.bar, "Prepatellar edema").getText();
          menuItem(f.bar, "ACL reconstruction").doClick(0);
          menuItem(f.bar, "ACL reconstruction").doClick(0);
          assertEquals(first, button(f.bar, "Prepatellar edema").getText());
          assertNull(button(f.bar, "ACL reconstruction"));
          f.bar.setContext(ExamTemplate.KNEE, "study-a");
          assertNull(button(f.bar, "ACL reconstruction"));
          var used =
              f.library
                  .duplicate(
                      ExamTemplate.KNEE.name(),
                      "Postsurgical changes of ACL reconstruction with metallic susceptibility artifact limiting evaluation of surrounding structures.",
                      null)
                  .orElseThrow();
          assertEquals(2, used.usesFor(ExamTemplate.KNEE));
          f.bar.setContext(ExamTemplate.KNEE, "study-b");
          assertNotNull(button(f.bar, "ACL reconstruction"));
          assertEquals(used.id(), f.library.ranked(ExamTemplate.KNEE).getFirst().id());
          var pinned =
              f.library.save(
                  null, ExamTemplate.KNEE.name(), "Custom", "exact shorthand [side]", true);
          f.bar.setContext(ExamTemplate.KNEE, "study-c");
          assertEquals(pinned.id(), f.library.ranked(ExamTemplate.KNEE).getFirst().id());
          button(f.bar, "★ Custom").doClick(0);
          assertEquals("[side]", f.text.getSelectedText());
          assertEquals(1, f.library.find(pinned.id()).orElseThrow().usesFor(ExamTemplate.KNEE));
        });
  }

  @Test
  void moreGroupsTheRemainingShortcutsUnderCategoryHeadingsWithUnsortedLast() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.KNEE);
          f.library.save(
              null, ExamTemplate.KNEE.name(), "Zz custom", "custom wording to file", false);
          f.bar.setExam(ExamTemplate.KNEE);
          List<JMenuItem> items =
              Arrays.stream(f.bar.createMenu().getComponents())
                  .filter(JMenuItem.class::isInstance)
                  .map(JMenuItem.class::cast)
                  .toList();
          List<String> headings =
              items.stream().filter(item -> !item.isEnabled()).map(JMenuItem::getText).toList();
          assertEquals("Unsorted", headings.getLast());
          assertEquals(
              Arrays.stream(ShortcutCategory.values())
                  .map(ShortcutCategory::label)
                  .filter(headings::contains)
                  .toList(),
              headings.subList(0, headings.size() - 1),
              "Categories appear in their fixed order.");
          List<String> texts = items.stream().map(JMenuItem::getText).toList();
          assertTrue(texts.indexOf("Zz custom") > texts.indexOf("Unsorted"));
          assertTrue(
              texts.indexOf("ACL reconstruction")
                  > texts.indexOf(ShortcutCategory.POSTOP_HARDWARE.label()));
          menuItem(f.bar, "Zz custom").doClick(0);
          assertEquals("custom wording to file", f.text.getText().strip());
        });
  }

  @Test
  void disabledAndStaleActionsDoNotCountOrInsert() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.KNEE);
          JMenuItem old = menuItem(f.bar, "Motion limit");
          f.bar.setContext(ExamTemplate.SHOULDER, "different-study");
          old.doClick(0);
          assertEquals("", f.text.getText());
          assertEquals(0, f.library.find("default-ALL-0").orElseThrow().totalUses());
          f.text.setEditable(false);
          menuItem(f.bar, "Motion limit").doClick(0);
          assertEquals(0, f.library.find("default-ALL-0").orElseThrow().totalUses());
        });
  }

  @Test
  void addSelectionRequiresNonblankEditableTextAndMenusDoNotChangeFormState() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.LUMBAR_SPINE);
          JButton add = button(f.bar, "Add shortcut");
          assertFalse(add.isEnabled());
          f.text.setText("T2 hyperint lesion L4 likely intraoss hemang");
          f.text.selectAll();
          assertTrue(add.isEnabled());
          assertFalse(add.isFocusable());
          String selected = f.text.getSelectedText();
          f.text.setEditable(false);
          assertFalse(add.isEnabled());
          f.text.setEditable(true);
          assertEquals(selected, f.text.getSelectedText());
          JPanel form = new JPanel();
          JTextField field = new JTextField("selected shorthand");
          JTextArea readonly = new JTextArea("preview");
          readonly.setEditable(false);
          JSpinner number = new JSpinner();
          form.add(field);
          form.add(readonly);
          form.add(number);
          var before = ComposerFormState.capture(form);
          f.bar.installTextMenus(form);
          f.bar.installTextMenus(form);
          assertNull(readonly.getComponentPopupMenu());
          assertNull(
              ((JSpinner.DefaultEditor) number.getEditor()).getTextField().getComponentPopupMenu());
          var menu = field.getComponentPopupMenu();
          assertNotNull(menu);
          assertEquals(6, menu.getComponentCount());
          field.selectAll();
          var event = new PopupMenuEvent(menu);
          for (var listener : menu.getPopupMenuListeners())
            listener.popupMenuWillBecomeVisible(event);
          JMenuItem save = (JMenuItem) menu.getComponent(menu.getComponentCount() - 1);
          assertTrue(save.isEnabled());
          f.bar.setContext(ExamTemplate.KNEE, "new-study");
          // An old menu cannot open a save dialog under the new exam category.
          save.doClick(0);
          assertEquals(before, ComposerFormState.capture(form));
          assertEquals(selected, f.text.getSelectedText());
        });
  }

  @Test
  void searchFindsPhrasesFuzzilyAndEnterInsertsTheTopMatchAtTheCaret() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.KNEE);
          f.text.setText("Before.\nAfter.");
          f.text.setCaretPosition("Before.".length());
          f.bar.searchField().setText("quad tend");
          assertEquals("Quad tendinosis", f.bar.searchResults().getFirst().label());
          f.bar.searchField().setText("qdtnd");
          assertEquals("Quad tendinosis", f.bar.searchResults().getFirst().label());
          assertTrue(f.searchKey(KeyEvent.VK_ENTER).isConsumed());
          assertEquals("Before.\nMild quadriceps tendinosis.\nAfter.", f.text.getText());
          assertEquals("", f.bar.searchField().getText());
          assertTrue(f.bar.searchResults().isEmpty());
        });
  }

  @Test
  void searchArrowKeysChooseAResultAndEscapeClears() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.KNEE);
          f.bar.searchField().setText("e");
          var results = f.bar.searchResults();
          assertTrue(results.size() > 1);
          f.searchKey(KeyEvent.VK_DOWN);
          assertTrue(f.searchKey(KeyEvent.VK_ENTER).isConsumed());
          assertTrue(f.text.getText().contains(results.get(1).text()));
          f.bar.searchField().setText("zzzz no such phrase");
          assertTrue(f.bar.searchResults().isEmpty());
          assertTrue(f.searchKey(KeyEvent.VK_ESCAPE).isConsumed());
          assertEquals("", f.bar.searchField().getText());
        });
  }

  @Test
  void searchIsDisabledAndClearedWithoutAnActiveStudy() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.KNEE);
          f.bar.searchField().setText("quad");
          f.bar.setAvailable(false);
          assertFalse(f.bar.searchField().isEnabled());
          assertEquals("", f.bar.searchField().getText());
          f.bar.searchField().setText("quad");
          assertTrue(f.bar.searchResults().isEmpty());
        });
  }

  @Test
  void bracketChooserSupportsSingleChoiceMultiSelectOptionalAndFreeFill() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.LUMBAR_SPINE);
          f.bar.insert(
              new Phrase(
                  "Modular",
                  "[Mild/Moderate/Severe] change at [L3-4+L4-5+L5-S1] measuring [size] cm [and posterior elements]."));
          assertTrue(f.bar.choiceStripPanel().isVisible());
          assertEquals("[Mild/Moderate/Severe]", f.text.getSelectedText());

          // Pressing 2 picks "Moderate" and jumps straight to the multi-select blank.
          assertTrue(f.key(KeyEvent.VK_2, 0).isConsumed());
          assertEquals("[L3-4+L4-5+L5-S1]", f.text.getSelectedText());

          // Toggle options 1 and 3, then press Enter to apply and advance to [size].
          assertTrue(f.key(KeyEvent.VK_1, 0).isConsumed());
          assertTrue(f.key(KeyEvent.VK_3, 0).isConsumed());
          assertTrue(f.key(KeyEvent.VK_ENTER, 0).isConsumed());
          assertEquals("[size]", f.text.getSelectedText());

          // Free-fill [size] does NOT consume digit keys so measurements can be typed directly.
          assertFalse(f.key(KeyEvent.VK_1, 0).isConsumed());
          f.text.replaceSelection("1.4");
          assertTrue(f.key(KeyEvent.VK_TAB, 0).isConsumed());
          assertEquals("[and posterior elements]", f.text.getSelectedText());

          // Clicking Remove strips the optional blank and cleans up stray space before the period.
          JButton remove = button(f.bar.choiceStripPanel(), "×");
          assertNotNull(remove);
          remove.doClick(0);
          assertEquals("Moderate change at L3-4 and L5-S1 measuring 1.4 cm.", f.text.getText());
          assertFalse(f.bar.choiceStripPanel().isVisible());
        });
  }

  @Test
  void optionalBlankCanBeKeptWithEnterAndClickingChoicePillReplacesIt() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.CERVICAL_SPINE);
          f.bar.insert(
              new Phrase("Fusion", "Congenital fusion of [C4-5/C5-6] [and posterior elements]."));
          assertEquals("[C4-5/C5-6]", f.text.getSelectedText());
          JButton pill = button(f.bar.choiceStripPanel(), "2 C5-6");
          assertNotNull(pill);
          pill.doClick(0);
          assertEquals("[and posterior elements]", f.text.getSelectedText());
          assertTrue(f.key(KeyEvent.VK_ENTER, 0).isConsumed());
          assertEquals("Congenital fusion of C5-6 and posterior elements.", f.text.getText());
          assertFalse(f.bar.choiceStripPanel().isVisible());
        });
  }

  @Test
  void highlightsUnfilledBlanksAndFocusFirstBlankFindsRemainingOnes() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture(ExamTemplate.LUMBAR_SPINE);
          f.text.setText("First line.\nA [size] cm [right/left] cyst.");
          assertEquals(2, f.text.getHighlighter().getHighlights().length);

          var first = f.bar.focusFirstBlank();
          assertTrue(first.isPresent());
          assertEquals("[size]", first.get().raw());
          assertEquals("[size]", f.text.getSelectedText());
          assertTrue(f.bar.choiceStripPanel().isVisible());

          f.text.setText("All blanks filled.");
          assertEquals(0, f.text.getHighlighter().getHighlights().length);
          assertTrue(f.bar.focusFirstBlank().isEmpty());
        });
  }

  private static JMenuItem menuItem(QuickPhraseBar bar, String label) {
    for (Component component : bar.createMenu().getComponents()) {
      if (component instanceof JMenuItem item && item.getText().equals(label)) return item;
    }
    throw new AssertionError("Missing menu item: " + label);
  }

  private static JButton button(Container root, String label) {
    for (Component component : root.getComponents()) {
      if (component instanceof JButton button && button.getText().equals(label)) return button;
      if (component instanceof Container child) {
        JButton match = button(child, label);
        if (match != null) return match;
      }
    }
    return null;
  }

  private static final class Fixture {
    final JTextArea text = new JTextArea();
    final ShortcutLibrary library = new ShortcutLibrary(null);
    final QuickPhraseBar bar = new QuickPhraseBar(text, library);

    Fixture(ExamTemplate exam) {
      bar.setExam(exam);
      bar.setAvailable(true);
    }

    KeyEvent searchKey(int code) {
      JTextField field = bar.searchField();
      KeyEvent event =
          new KeyEvent(field, KeyEvent.KEY_PRESSED, 0, 0, code, KeyEvent.CHAR_UNDEFINED);
      for (var listener : field.getKeyListeners()) listener.keyPressed(event);
      return event;
    }

    KeyEvent key(int code, int modifiers) {
      KeyEvent event =
          new KeyEvent(text, KeyEvent.KEY_PRESSED, 0, modifiers, code, KeyEvent.CHAR_UNDEFINED);
      for (var listener : text.getKeyListeners()) listener.keyPressed(event);
      return event;
    }
  }
}

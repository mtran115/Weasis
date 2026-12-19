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
import static org.mockito.Mockito.*;

import java.awt.Component;
import java.awt.Window;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.SpineRegion;

class ChordModeTest {
  @Test
  void escapeAndSingleLineEnterReturnFromFormTextBoxesWithoutBreakingMultilineEnter()
      throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture();
          f.toggleOn();

          // Esc in a JTextField returns to viewer/chords.
          f.focus.set(f.detailField);
          assertTrue(f.tap(KeyEvent.VK_ESCAPE, 0));
          assertEquals(List.of(true), f.exits);

          // Enter in a single-line JTextField also returns to viewer/chords.
          f.focus.set(f.detailField);
          assertTrue(f.tap(KeyEvent.VK_ENTER, 0));
          assertEquals(List.of(true, true), f.exits);

          // Enter in a multi-line JTextArea still inserts a newline; Esc exits it.
          f.focus.set(f.freeTextArea);
          assertFalse(f.press(KeyEvent.VK_ENTER, 0));
          assertEquals(2, f.exits.size());
          assertTrue(f.tap(KeyEvent.VK_ESCAPE, 0));
          assertEquals(List.of(true, true, true), f.exits);

          // Non-form text boxes (e.g. report instructions) are never hijacked.
          f.focus.set(f.otherText);
          assertFalse(f.press(KeyEvent.VK_ESCAPE, 0));
          assertFalse(f.press(KeyEvent.VK_ENTER, 0));
          assertEquals(3, f.exits.size());
        });
  }

  @Test
  void chordFormTextBoxesStillExitOnEscapeWhenChordModeIsOff() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture();
          assertFalse(f.mode.isOn());

          f.focus.set(f.chordFormField);
          assertTrue(f.tap(KeyEvent.VK_ESCAPE, 0));
          assertEquals(List.of(false), f.exits);

          f.focus.set(f.chordFormField);
          assertTrue(f.tap(KeyEvent.VK_ENTER, 0));
          assertEquals(List.of(false, false), f.exits);

          // Spine/shoulder text boxes stay with their own FormShortcuts when Chord Mode is off.
          f.focus.set(f.detailField);
          assertFalse(f.press(KeyEvent.VK_ESCAPE, 0));
          assertEquals(2, f.exits.size());
        });
  }

  @Test
  void cmdEnterAndCtrlEnterSubmitStructuredFormFromViewerOrFormTextWhileInChordMode()
      throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture();
          f.focus.set(f.viewer);

          // Ignored while Chord Mode is off.
          assertFalse(f.press(KeyEvent.VK_ENTER, InputEvent.META_DOWN_MASK));
          assertEquals(0, f.submits.get());

          f.toggleOn();
          f.engine.type('s');
          f.engine.type('p');
          assertTrue(f.engine.wantsEnter());

          // Cmd+Enter from viewer closes spondylosis line and submits the form.
          assertTrue(f.tap(KeyEvent.VK_ENTER, InputEvent.META_DOWN_MASK));
          assertFalse(f.engine.wantsEnter());
          assertEquals(1, f.submits.get());
          assertTrue(f.exits.isEmpty());

          // Ctrl+Enter from inside a form text box submits and exits the text box.
          f.focus.set(f.detailField);
          assertTrue(f.tap(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK));
          assertEquals(2, f.submits.get());
          assertEquals(List.of(true), f.exits);

          // Non-form text box is never hijacked by Cmd+Enter.
          f.focus.set(f.otherText);
          assertFalse(f.press(KeyEvent.VK_ENTER, InputEvent.META_DOWN_MASK));
          assertEquals(2, f.submits.get());
        });
  }

  @Test
  void cheatSheetStartsVisibleAndTogglesWithSlashOrQuestionMark() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Fixture f = new Fixture();
          assertTrue(f.mode.isCheatSheetVisible());
          f.toggleOn();

          assertTrue(f.tap(KeyEvent.VK_SLASH, 0));
          assertFalse(f.mode.isCheatSheetVisible());

          assertTrue(f.tap(KeyEvent.VK_SLASH, InputEvent.SHIFT_DOWN_MASK));
          assertTrue(f.mode.isCheatSheetVisible());
        });
  }

  private static final class Fixture {
    final JPanel composer = new JPanel();
    final JPanel viewer = new JPanel();
    final JTextField detailField = new JTextField();
    final JTextArea freeTextArea = new JTextArea();
    final JTextField chordFormField = new JTextField();
    final JTextArea otherText = new JTextArea();
    final Window viewerWindow = mock(Window.class);
    final SpineFormPanel spineForm = new SpineFormPanel(SpineRegion.LUMBAR);
    final ChordEngine engine = new ChordEngine(spineForm);
    final AtomicReference<Component> focus = new AtomicReference<>(viewer);
    final List<Boolean> exits = new ArrayList<>();
    final AtomicInteger submits = new AtomicInteger();
    final ChordMode mode;

    Fixture() {
      mode =
          spy(
              new ChordMode(
                  composer,
                  () -> engine,
                  window -> window == viewerWindow,
                  component ->
                      component == detailField
                          || component == freeTextArea
                          || component == chordFormField,
                  component -> component == chordFormField,
                  exits::add,
                  submits::incrementAndGet));
      doNothing().when(mode).showLine();
      doReturn(viewerWindow).when(mode).activeWindow();
      doAnswer(ignored -> focus.get()).when(mode).focusOwner();
    }

    void toggleOn() {
      fFocusNonText();
      assertTrue(tap(ChordMode.TOGGLE_KEY, InputEvent.SHIFT_DOWN_MASK));
      assertTrue(mode.isOn());
    }

    private void fFocusNonText() {
      focus.set(viewer);
    }

    boolean press(int keyCode, int modifiers) {
      return mode.dispatchKeyEvent(
          new KeyEvent(
              focus.get(), KeyEvent.KEY_PRESSED, 0, modifiers, keyCode, KeyEvent.CHAR_UNDEFINED));
    }

    boolean tap(int keyCode, int modifiers) {
      boolean pressed = press(keyCode, modifiers);
      boolean released =
          mode.dispatchKeyEvent(
              new KeyEvent(
                  focus.get(),
                  KeyEvent.KEY_RELEASED,
                  0,
                  modifiers,
                  keyCode,
                  KeyEvent.CHAR_UNDEFINED));
      return pressed && released;
    }
  }
}

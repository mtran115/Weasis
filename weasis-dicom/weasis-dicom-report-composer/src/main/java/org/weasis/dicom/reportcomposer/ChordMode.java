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

import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javax.swing.JTextField;
import javax.swing.MenuSelectionManager;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.text.JTextComponent;
import org.weasis.core.ui.editor.image.DefaultView2d;
import org.weasis.core.ui.editor.image.ViewCanvasOverlay;
import org.weasis.dicom.reportcomposer.ChordGrammar.Outcome;

/**
 * Chord mode for the visible spine or shoulder form: the tilde key (Shift+back-quote) turns it on
 * and off. While on, letters and top-row digits go to its {@link ChordGrammar} wherever the
 * keyboard focus is, and the chord line shows at the bottom of each viewport. M (measure), the
 * numeric keypad, arrows and modified keys still reach the viewer.
 */
final class ChordMode implements KeyEventDispatcher {
  /** Pressed with Shift; the bare key is left to other tools. */
  static final int TOGGLE_KEY = KeyEvent.VK_BACK_QUOTE;

  private static final String OVERLAY = "chord-line";
  private static final int ACTIVE_MS = 1500;
  private static final int REJECT_MS = 600;
  private static ChordMode current;

  private final Component composer;
  private final Supplier<ChordGrammar> grammar;
  private final Predicate<Window> viewerWindow;
  private final Predicate<Component> formTextFocus;
  private final Predicate<Component> chordFormTextFocus;
  private final Consumer<Boolean> exitTextFocus;
  private final Runnable submitForm;
  private final Set<Integer> heldKeys = new HashSet<>();
  private final ViewCanvasOverlay line = this::paintLine;
  private final Timer fade = new Timer(REJECT_MS, event -> repaintLine());
  private boolean on;
  private boolean showCheatSheet = true;
  private boolean swallowTyped;
  private long lastKey;
  private long rejectedAt;

  ChordMode(Component composer, Supplier<ChordGrammar> grammar, Predicate<Window> viewerWindow) {
    this(
        composer,
        grammar,
        viewerWindow,
        component -> false,
        component -> false,
        chordModeOn -> {},
        null);
  }

  ChordMode(
      Component composer,
      Supplier<ChordGrammar> grammar,
      Predicate<Window> viewerWindow,
      Predicate<Component> formTextFocus,
      Predicate<Component> chordFormTextFocus,
      Consumer<Boolean> exitTextFocus,
      Runnable submitForm) {
    this.composer = composer;
    this.grammar = grammar;
    this.viewerWindow = viewerWindow;
    this.formTextFocus = formTextFocus;
    this.chordFormTextFocus = chordFormTextFocus;
    this.exitTextFocus = exitTextFocus;
    this.submitForm = submitForm;
    fade.setRepeats(false);
  }

  void install() {
    current = this;
    KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(this);
  }

  void uninstall() {
    if (current == this) current = null;
    KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(this);
    setOn(false);
    heldKeys.clear();
  }

  /** Whether chord mode will take this key press, so handlers that run earlier leave it alone. */
  static boolean claims(KeyEvent event) {
    return current != null && current.wants(event);
  }

  boolean isOn() {
    return on;
  }

  boolean isCheatSheetVisible() {
    return showCheatSheet;
  }

  /** Puts the line on the visible viewports, as after a study or layout change. */
  void showLine() {
    for (var viewport : DicomContextReader.visibleCanvases()) {
      DefaultView2d<?> canvas = viewport.canvas();
      if (on && !ComposerOverlays.has(canvas, OVERLAY)) ComposerOverlays.set(canvas, OVERLAY, line);
      else if (!on) ComposerOverlays.remove(canvas, OVERLAY);
      else canvas.repaint();
    }
  }

  private void setOn(boolean on) {
    this.on = on;
    lastKey = System.currentTimeMillis();
    showLine();
  }

  private void repaintLine() {
    if (on) showLine();
  }

  private boolean wants(KeyEvent event) {
    if (event.getID() != KeyEvent.KEY_PRESSED || event.isConsumed()) return false;
    Component focus = focusOwner();
    if (wantsTextExit(event, focus)) return true;
    if (on && wantsSubmit(event, focus)) return true;
    return reachable(focus)
        && (event.getKeyCode() == TOGGLE_KEY && event.getModifiersEx() == InputEvent.SHIFT_DOWN_MASK
            || on && engineKey(event));
  }

  Window activeWindow() {
    return KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
  }

  Component focusOwner() {
    return KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
  }

  private boolean activeWindowMatches() {
    Window active = activeWindow();
    return active != null
        && (active == SwingUtilities.getWindowAncestor(composer) || viewerWindow.test(active))
        && MenuSelectionManager.defaultManager().getSelectedPath().length == 0;
  }

  private boolean activeGrammar() {
    ChordGrammar chords = grammar.get();
    return chords != null && chords.enabled() && activeWindowMatches();
  }

  /** A structured form is up, nothing is being typed into, and the composer or viewer is in front. */
  private boolean reachable(Component focus) {
    return activeGrammar() && !(focus instanceof JTextComponent);
  }

  private boolean wantsTextExit(KeyEvent event, Component focus) {
    if (!(focus instanceof JTextComponent) || event.getModifiersEx() != 0 || !activeWindowMatches()) {
      return false;
    }
    int key = event.getKeyCode();
    boolean exitKey =
        key == KeyEvent.VK_ESCAPE || (key == KeyEvent.VK_ENTER && focus instanceof JTextField);
    if (!exitKey) return false;
    if (on) return activeGrammar() && formTextFocus.test(focus);
    return chordFormTextFocus.test(focus);
  }

  private boolean wantsSubmit(KeyEvent event, Component focus) {
    if (submitForm == null || !isSubmitKey(event) || !activeGrammar()) return false;
    return !(focus instanceof JTextComponent) || formTextFocus.test(focus);
  }

  private static boolean isSubmitKey(KeyEvent event) {
    if (event.getKeyCode() != KeyEvent.VK_ENTER) return false;
    int modifiers = event.getModifiersEx();
    return modifiers == InputEvent.META_DOWN_MASK || modifiers == InputEvent.CTRL_DOWN_MASK;
  }

  private static boolean isCheatSheetToggle(KeyEvent event) {
    if (event.getKeyCode() != KeyEvent.VK_SLASH) return false;
    int modifiers = event.getModifiersEx();
    return modifiers == 0 || modifiers == InputEvent.SHIFT_DOWN_MASK;
  }

  private boolean engineKey(KeyEvent event) {
    if (isCheatSheetToggle(event)) return true;
    if (event.getModifiersEx() != 0) return false;
    int key = event.getKeyCode();
    return key == KeyEvent.VK_BACK_SPACE
        || key == KeyEvent.VK_ESCAPE
            && (!grammar.get().pending().isEmpty() || grammar.get().wantsEnter())
        || key == KeyEvent.VK_ENTER && grammar.get().wantsEnter()
        || SpineFormShortcuts.isTopRowDigit(event)
        || key >= KeyEvent.VK_A && key <= KeyEvent.VK_Z && key != KeyEvent.VK_M;
  }

  @Override
  public boolean dispatchKeyEvent(KeyEvent event) {
    if (event.isConsumed()) return false;
    if (event.getID() == KeyEvent.KEY_RELEASED) {
      swallowTyped = false;
      return heldKeys.remove(event.getKeyCode()) && consume(event);
    }
    if (event.getID() == KeyEvent.KEY_TYPED) {
      if (!swallowTyped) return false;
      swallowTyped = false;
      return consume(event);
    }
    if (!wants(event)) return false;
    if (heldKeys.add(event.getKeyCode())) handle(event);
    swallowTyped = true;
    return consume(event);
  }

  private void handle(KeyEvent event) {
    int key = event.getKeyCode();
    Component focus = focusOwner();
    if (wantsTextExit(event, focus)) {
      exitTextFocus.accept(on);
      if (on) {
        lastKey = System.currentTimeMillis();
        rejectedAt = 0;
        fade.setInitialDelay(ACTIVE_MS);
        fade.restart();
        showLine();
      }
      return;
    }
    if (on && wantsSubmit(event, focus)) {
      ChordGrammar engine = grammar.get();
      if (engine != null && engine.wantsEnter()) engine.enter();
      submitForm.run();
      if (focus instanceof JTextComponent) exitTextFocus.accept(true);
      lastKey = System.currentTimeMillis();
      rejectedAt = 0;
      fade.setInitialDelay(ACTIVE_MS);
      fade.restart();
      showLine();
      return;
    }
    if (key == TOGGLE_KEY) {
      setOn(!on);
      return;
    }
    if (isCheatSheetToggle(event)) {
      showCheatSheet = !showCheatSheet;
      lastKey = System.currentTimeMillis();
      rejectedAt = 0;
      fade.setInitialDelay(ACTIVE_MS);
      fade.restart();
      showLine();
      return;
    }
    ChordGrammar engine = grammar.get();
    boolean accepted =
        switch (key) {
          case KeyEvent.VK_BACK_SPACE -> engine.backspace();
          case KeyEvent.VK_ESCAPE -> engine.escape();
          case KeyEvent.VK_ENTER -> engine.enter();
          default -> engine.type(keyChar(key)) != Outcome.REJECTED;
        };
    lastKey = System.currentTimeMillis();
    rejectedAt = accepted ? 0 : lastKey;
    fade.setInitialDelay(accepted ? ACTIVE_MS : REJECT_MS);
    fade.restart();
    showLine();
  }

  private static char keyChar(int key) {
    return key <= KeyEvent.VK_9 ? (char) ('0' + key - KeyEvent.VK_0) : (char) ('a' + key - 'A');
  }

  private static boolean consume(KeyEvent event) {
    event.consume();
    return true;
  }

  private void paintLine(Graphics2D g, DefaultView2d<?> canvas) {
    ChordGrammar engine = grammar.get();
    if (!on || engine == null) return;
    long now = System.currentTimeMillis();
    boolean rejected = now - rejectedAt < REJECT_MS;
    boolean idle = engine.pending().isEmpty() && now - lastKey >= ACTIVE_MS;
    String text = engine.lineText();
    String hint = engine.hint();

    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    g.setRenderingHint(
        RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

    Font base = canvas.getFont();
    Font pillFont = base.deriveFont(Font.BOLD, 11.5f);
    Font hintFont = base.deriveFont(Font.PLAIN, 10f);
    int maxHintWidth = Math.max(120, canvas.getWidth() - 28);

    g.setFont(hintFont);
    FontMetrics hintMetrics = g.getFontMetrics();
    List<String> hintLines = hint.isEmpty() ? List.of() : wrapHint(hint, hintMetrics, maxHintWidth);
    int hintPadY = 2;
    int hintGap = hintLines.isEmpty() ? 0 : 3;
    int hintHeight =
        hintLines.isEmpty() ? 0 : hintLines.size() * (hintMetrics.getHeight() + 1) + hintPadY * 2;

    g.setFont(pillFont);
    FontMetrics pillMetrics = g.getFontMetrics();
    int pillPadX = 10;
    int pillPadY = 3;
    int pillWidth = pillMetrics.stringWidth(text) + pillPadX * 2;
    int pillHeight = pillMetrics.getHeight() + pillPadY * 2;
    int bottomMargin = 14;
    int totalBottomHeight = pillHeight + hintGap + hintHeight;
    int pillX = (canvas.getWidth() - pillWidth) / 2;
    int pillY = canvas.getHeight() - totalBottomHeight - bottomMargin;

    g.setColor(rejected ? new Color(170, 30, 30, 215) : new Color(0, 0, 0, idle ? 78 : 175));
    g.fillRoundRect(pillX, pillY, pillWidth, pillHeight, pillHeight, pillHeight);
    g.setColor(new Color(255, 255, 255, idle ? 125 : 242));
    g.drawString(text, pillX + pillPadX, pillY + pillPadY + pillMetrics.getAscent());

    if (!hintLines.isEmpty()) {
      g.setFont(hintFont);
      int hintPadX = 8;
      int widestHint = 0;
      for (String lineText : hintLines) {
        widestHint = Math.max(widestHint, hintMetrics.stringWidth(lineText));
      }
      int hintBoxWidth = widestHint + hintPadX * 2;
      int hintX = (canvas.getWidth() - hintBoxWidth) / 2;
      int hintY = pillY + pillHeight + hintGap;
      g.setColor(new Color(0, 0, 0, idle ? 52 : 140));
      g.fillRoundRect(hintX, hintY, hintBoxWidth, hintHeight, 10, 10);
      g.setColor(new Color(218, 232, 248, idle ? 110 : 225));
      int lineStep = hintMetrics.getHeight() + 1;
      int drawY = hintY + hintPadY + hintMetrics.getAscent();
      for (String lineText : hintLines) {
        int lineX = hintX + (hintBoxWidth - hintMetrics.stringWidth(lineText)) / 2;
        g.drawString(lineText, lineX, drawY);
        drawY += lineStep;
      }
    }

    if (showCheatSheet && canvas.getWidth() >= 220) {
      paintCheatSheet(g, base, engine.cheatSheet(), canvas.getWidth(), pillY, idle);
    }
  }

  private static void paintCheatSheet(
      Graphics2D g, Font base, List<String> rawLines, int canvasWidth, int pillTop, boolean idle) {
    if (rawLines.isEmpty()) return;
    Font sheetFont = base.deriveFont(Font.PLAIN, 9.5f);
    g.setFont(sheetFont);
    FontMetrics metrics = g.getFontMetrics();
    int maxTextWidth = Math.max(140, Math.min(canvasWidth - 28, 340));
    List<String> lines = new ArrayList<>();
    for (String line : rawLines) {
      lines.addAll(wrapHint(line, metrics, maxTextWidth));
    }
    int widest = 0;
    for (String line : lines) {
      widest = Math.max(widest, metrics.stringWidth(line));
    }
    int padX = 7;
    int padY = 4;
    int lineStep = metrics.getHeight() + 1;
    int boxW = widest + padX * 2;
    int boxH = lines.size() * lineStep + padY * 2;
    int x = 10;
    int y = 74;
    if (y + boxH > pillTop - 8) {
      y = Math.max(10, pillTop - boxH - 8);
    }
    if (y + boxH > pillTop - 4) return;

    g.setColor(new Color(0, 0, 0, idle ? 48 : 92));
    g.fillRoundRect(x, y, boxW, boxH, 8, 8);
    g.setColor(new Color(255, 255, 255, idle ? 22 : 42));
    g.drawRoundRect(x, y, boxW, boxH, 8, 8);
    g.setColor(new Color(235, 240, 248, idle ? 105 : 178));
    int drawY = y + padY + metrics.getAscent();
    for (String line : lines) {
      g.drawString(line, x + padX, drawY);
      drawY += lineStep;
    }
  }

  private static List<String> wrapHint(String text, FontMetrics metrics, int maxWidth) {
    if (metrics.stringWidth(text) <= maxWidth) return List.of(text);
    String[] parts = text.split(" · ");
    if (parts.length <= 1) return List.of(text);
    List<String> lines = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    for (String part : parts) {
      String candidate = current.isEmpty() ? part : current + " · " + part;
      if (!current.isEmpty() && metrics.stringWidth(candidate) > maxWidth) {
        lines.add(current.toString());
        current.setLength(0);
        current.append(part);
      } else {
        current.setLength(0);
        current.append(candidate);
      }
    }
    if (!current.isEmpty()) lines.add(current.toString());
    return lines;
  }
}

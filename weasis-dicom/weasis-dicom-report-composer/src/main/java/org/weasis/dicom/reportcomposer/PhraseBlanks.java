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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses and edits bracketed blanks inside quick phrases:
 *
 * <ul>
 *   <li>Single-choice: {@code [mild/moderate/severe]} (split on {@code /})
 *   <li>Multi-select: {@code [L3-4+L4-5+L5-S1]} (split on {@code +}, joined as natural English)
 *   <li>Optional default: {@code [and posterior elements]} (can be kept without brackets or removed)
 *   <li>Free-fill placeholder: {@code [size]}, {@code [location]} (typed over directly, or removed)
 * </ul>
 */
final class PhraseBlanks {
  static final Pattern BLANK_PATTERN = Pattern.compile("\\[([^\\[\\]\\r\\n]+)\\]");

  private static final Set<String> FREE_PLACEHOLDERS =
      Set.of(
          "size",
          "number",
          "location",
          "area",
          "bone",
          "carpal bone",
          "carpal bones",
          "tendon",
          "muscle",
          "muscles",
          "joint",
          "level",
          "levels",
          "sequence",
          "sinus name",
          "side",
          "degree",
          "severity");

  enum Kind {
    SINGLE_CHOICE,
    MULTI_CHOICE,
    OPTIONAL_DEFAULT,
    FREE_FILL
  }

  record Blank(int start, int end, String raw, String inner, Kind kind, List<String> options) {
    boolean hasChoices() {
      return kind == Kind.SINGLE_CHOICE || kind == Kind.MULTI_CHOICE;
    }
  }

  record EditResult(String text, int caret) {}

  private PhraseBlanks() {}

  static List<Blank> findAll(String text) {
    if (text == null || text.isEmpty()) return List.of();
    return findInRange(text, 0, text.length());
  }

  static List<Blank> findInRange(String text, int regionStart, int regionEnd) {
    if (text == null || text.isEmpty()) return List.of();
    int start = Math.max(0, Math.min(regionStart, text.length()));
    int end = Math.max(start, Math.min(regionEnd, text.length()));
    List<Blank> result = new ArrayList<>();
    Matcher matcher = BLANK_PATTERN.matcher(text);
    matcher.region(start, end);
    while (matcher.find()) {
      result.add(parse(matcher.start(), matcher.end(), matcher.group(0), matcher.group(1)));
    }
    return List.copyOf(result);
  }

  static Optional<Blank> atSelection(String text, int selectionStart, int selectionEnd) {
    if (text == null || text.isEmpty()) return Optional.empty();
    int start = Math.min(selectionStart, selectionEnd);
    int end = Math.max(selectionStart, selectionEnd);
    for (Blank blank : findAll(text)) {
      if (start == blank.start() && end == blank.end()) {
        return Optional.of(blank);
      }
      if (start == end && start >= blank.start() && start <= blank.end()) {
        return Optional.of(blank);
      }
      if (start >= blank.start() && end <= blank.end()) {
        return Optional.of(blank);
      }
    }
    return Optional.empty();
  }

  static Blank parse(int start, int end, String raw, String inner) {
    String trimmed = inner.strip();
    if (trimmed.contains("/")) {
      List<String> options = splitOptions(trimmed, "/");
      if (options.size() > 1) {
        return new Blank(start, end, raw, trimmed, Kind.SINGLE_CHOICE, options);
      }
    }
    if (trimmed.contains("+")) {
      List<String> options = splitOptions(trimmed, "\\+");
      if (options.size() > 1) {
        return new Blank(start, end, raw, trimmed, Kind.MULTI_CHOICE, options);
      }
    }
    String lower = trimmed.toLowerCase(Locale.ROOT);
    if ("side".equals(lower)) {
      return new Blank(
          start, end, raw, trimmed, Kind.SINGLE_CHOICE, List.of("right", "left", "bilateral"));
    }
    if ("degree".equals(lower) || "severity".equals(lower)) {
      return new Blank(
          start, end, raw, trimmed, Kind.SINGLE_CHOICE, List.of("mild", "moderate", "severe"));
    }
    if (FREE_PLACEHOLDERS.contains(lower)) {
      return new Blank(start, end, raw, trimmed, Kind.FREE_FILL, List.of());
    }
    return new Blank(start, end, raw, trimmed, Kind.OPTIONAL_DEFAULT, List.of());
  }

  static String formatMultiSelection(List<String> picked) {
    List<String> clean =
        picked.stream().map(String::strip).filter(item -> !item.isEmpty()).toList();
    if (clean.isEmpty()) return "";
    if (clean.size() == 1) return clean.get(0);
    if (clean.size() == 2) return clean.get(0) + " and " + clean.get(1);
    return String.join(", ", clean.subList(0, clean.size() - 1))
        + ", and "
        + clean.get(clean.size() - 1);
  }

  static EditResult replace(String text, Blank blank, String replacement) {
    String value = replacement == null ? "" : replacement;
    if (value.isEmpty()) {
      return remove(text, blank);
    }
    String before = text.substring(0, blank.start());
    String after = text.substring(blank.end());
    String updated = before + value + after;
    return new EditResult(updated, before.length() + value.length());
  }

  /**
   * Removes an optional blank and tidies adjacent whitespace or stray spaces before punctuation.
   */
  static EditResult remove(String text, Blank blank) {
    String before = text.substring(0, blank.start());
    String after = text.substring(blank.end());
    boolean atLineStart = before.isEmpty() || before.endsWith("\n");
    if (atLineStart) {
      int trim = 0;
      while (trim < after.length() && after.charAt(trim) == ' ') trim++;
      after = after.substring(trim);
      if (!after.isEmpty() && Character.isLowerCase(after.charAt(0))) {
        after = Character.toUpperCase(after.charAt(0)) + after.substring(1);
      }
      return new EditResult(before + after, before.length());
    }
    if (before.endsWith(" ") && !after.isEmpty() && (after.startsWith(" ") || isPunctuation(after.charAt(0)))) {
      before = before.substring(0, before.length() - 1);
    } else if (!before.isEmpty() && !before.endsWith(" ") && after.startsWith(" ") && after.length() > 1 && isPunctuation(after.charAt(1))) {
      after = after.substring(1);
    }
    return new EditResult(before + after, before.length());
  }

  private static boolean isPunctuation(char c) {
    return c == '.' || c == ',' || c == ';' || c == ':' || c == ')' || c == '!' || c == '?';
  }

  private static List<String> splitOptions(String inner, String delimiterRegex) {
    String[] parts = inner.split(delimiterRegex);
    List<String> options = new ArrayList<>();
    for (String part : parts) {
      String cleaned = part.strip();
      if (!cleaned.isEmpty()) options.add(cleaned);
    }
    return List.copyOf(options);
  }
}

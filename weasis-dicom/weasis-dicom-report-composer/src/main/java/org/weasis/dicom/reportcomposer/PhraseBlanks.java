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

  private static final Pattern SIZE_TOKEN =
      Pattern.compile("\\b\\d+(?:\\.\\d+)?\\s*(cm|mm)\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern SEVERITY_TOKEN =
      Pattern.compile("\\b(minimal|mild|moderate|severe)\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern SIDE_TOKEN =
      Pattern.compile("\\b(right|left|bilateral)\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern SHORT_SIDE_TOKEN = Pattern.compile("(?<=\\s)(R|L)(?=\\s)");
  private static final Pattern LUMBAR_DISC_TOKEN =
      Pattern.compile("\\bL[1-5]\\s*-\\s*(?:L?[2-5]|S1)\\b");
  private static final Pattern CERVICAL_DISC_TOKEN =
      Pattern.compile("\\bC[2-7]\\s*-\\s*(?:C?[3-7]|T1)\\b");

  /**
   * Converts common hardcoded measurements, sides, severities, and disc levels outside existing
   * brackets into modular {@code [...]} blanks.
   */
  static String autoModularize(String text) {
    if (text == null || text.isBlank()) return text == null ? "" : text;
    StringBuilder out = new StringBuilder();
    Matcher existing = BLANK_PATTERN.matcher(text);
    int cursor = 0;
    while (existing.find()) {
      out.append(modularizePlainSegment(text.substring(cursor, existing.start())));
      out.append(existing.group(0));
      cursor = existing.end();
    }
    out.append(modularizePlainSegment(text.substring(cursor)));
    return out.toString();
  }

  private static String modularizePlainSegment(String segment) {
    if (segment.isEmpty()) return segment;
    // Apply sequentially without re-matching inside newly inserted brackets.
    String s = applyOutsideBrackets(segment, SIZE_TOKEN, m -> "[size] " + m.group(1).toLowerCase(Locale.ROOT));
    s =
        applyOutsideBrackets(
            s,
            SEVERITY_TOKEN,
            m ->
                Character.isUpperCase(m.group(1).charAt(0))
                    ? "[Mild/Moderate/Severe]"
                    : "[mild/moderate/severe]");
    s =
        applyOutsideBrackets(
            s,
            SIDE_TOKEN,
            m ->
                Character.isUpperCase(m.group(1).charAt(0))
                    ? "[Right/Left/Bilateral]"
                    : "[right/left/bilateral]");
    s = applyOutsideBrackets(s, SHORT_SIDE_TOKEN, m -> "[right/left]");
    s = applyOutsideBrackets(s, LUMBAR_DISC_TOKEN, m -> "[L1-2+L2-3+L3-4+L4-5+L5-S1]");
    s = applyOutsideBrackets(s, CERVICAL_DISC_TOKEN, m -> "[C2-3+C3-4+C4-5+C5-6+C6-7+C7-T1]");
    return s;
  }

  private static String applyOutsideBrackets(
      String text, Pattern pattern, java.util.function.Function<Matcher, String> replacer) {
    StringBuilder out = new StringBuilder();
    Matcher brackets = BLANK_PATTERN.matcher(text);
    int cursor = 0;
    while (brackets.find()) {
      out.append(replaceAll(text.substring(cursor, brackets.start()), pattern, replacer));
      out.append(brackets.group(0));
      cursor = brackets.end();
    }
    out.append(replaceAll(text.substring(cursor), pattern, replacer));
    return out.toString();
  }

  private static String replaceAll(
      String text, Pattern pattern, java.util.function.Function<Matcher, String> replacer) {
    Matcher matcher = pattern.matcher(text);
    StringBuilder out = new StringBuilder();
    while (matcher.find()) {
      matcher.appendReplacement(out, Matcher.quoteReplacement(replacer.apply(matcher)));
    }
    matcher.appendTail(out);
    return out.toString();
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

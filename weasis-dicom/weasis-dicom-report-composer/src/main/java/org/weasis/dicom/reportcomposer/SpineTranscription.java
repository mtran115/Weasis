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

import java.util.List;
import java.util.regex.Pattern;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.SpineRegion;

/** Reader-selected transcription rules. A match proposes wording, never a clinical decision. */
final class SpineTranscription {
  private SpineTranscription() {}

  record Suggestion(String text, String withLevels) {}

  private static final String LEVEL = "[CTL]\\d{1,2}\\s*[-–—]\\s*[CTLS]?\\d{1,2}";
  private static final String LEVELS =
      LEVEL + "(?:(?:,\\s*(?:and )?| (?:and|to|through) )" + LEVEL + ")*";
  private static final String DISC = "(?:intervertebral )?dis[ck]s?";
  private static final String DEGREE = "(?:(?:early|slight|minimal|mild|multilevel|diffuse) )*";
  private static final String SIGNAL =
      "(?:" + DISC + " T2 signal|T2 " + DISC + " signal|T2 signal (?:of|in) (?:the )?" + DISC + ")";
  private static final String DESICCATION =
      "(?:"
          + DISC
          + " (?:desiccation|dehydration)|desiccation of (?:the )?"
          + DISC
          + "|(?:the )?"
          + DISC
          + " (?:is|are) "
          + DEGREE
          + "(?:mildly |slightly )?desiccated)";
  private static final Pattern DISC_SITE =
      Pattern.compile(
          "(?i)(?:(?<levels>"
              + LEVELS
              + ")(?: "
              + DISC
              + ")?|(?:(?:cervical|thoracic|lumbar) )?"
              + "(?:"
              + DISC
              + "|spine|disc signal|spondylosis)|general)");
  private static final Pattern DISC_CHANGE =
      Pattern.compile(
          "(?i)(?:there is )?"
              + DEGREE
              + "(?:"
              + DESICCATION
              + "|(?:reduction in |loss of |reduced |decreased |diminished )"
              + SIGNAL
              + "|T2 signal loss (?:of|in) (?:the )?"
              + DISC
              + "|"
              + SIGNAL
              + " (?:loss|reduction)"
              + "|(?:cervical |lumbar |thoracic )?spondylosis)"
              + "(?:(?: at | from |,? (?:most apparent|greatest|most pronounced) at )(?<levels>"
              + LEVELS
              + ")(?: and to a lesser extent at "
              + LEVELS
              + ")?)?"
              + "(?:,? consistent with "
              + DEGREE
              + DESICCATION
              + ")?[.]?");
  private static final Pattern REGION = Pattern.compile("(?i)\\b(cervical|thoracic|lumbar)\\b");
  private static final Pattern DISC_HEADING = Pattern.compile("(?i)\\b" + DISC + "\\b");

  // Match a complete isolated finding, not the word "signal" or a substring in a mixed finding.
  // Use only the positive sentence for localization. Normal levels are often mentioned later.
  static Suggestion overview(
      SpineRegion region, String location, String detail, String confidence, boolean alsoCheck) {
    if (alsoCheck || !("high".equals(confidence) || "medium".equals(confidence))) return null;
    String first = AstraShorthand.singlePositive(detail);
    if (first == null) return null;
    var site = DISC_SITE.matcher(location);
    // Supply the subject only when the heading explicitly identifies the discs.
    if (DISC_HEADING.matcher(location).find() && !DISC_HEADING.matcher(first).find()) {
      first = first.replaceFirst("(?i)\\bT2 signal\\b", "disc T2 signal");
    }
    var change = DISC_CHANGE.matcher(first);
    if (!site.matches() || !change.matches()) return null;
    var anatomy = REGION.matcher(location + " " + first);
    while (anatomy.find()) {
      if (!region.anatomicAdjective().equalsIgnoreCase(anatomy.group())) return null;
    }
    var named = LumbarShorthand.levelsIn(first);
    var heading = LumbarShorthand.levelsIn(location);
    if (!region.levels().containsAll(named) || !region.levels().containsAll(heading)) return null;
    if (!heading.isEmpty() && !named.isEmpty() && !heading.equals(named)) {
      // A range in the heading may be spelled out in the observation.
      if (!location.matches("(?i).* (through|to) .*") || heading.size() != 2) return null;
      var bounds = List.copyOf(heading);
      int start = region.levels().indexOf(bounds.getFirst());
      int end = region.levels().indexOf(bounds.getLast());
      if (start >= end || !region.levels().subList(start, end + 1).containsAll(named)) return null;
    }
    String levels = site.group("levels");
    if (levels == null && change.group("levels") != null) {
      levels = change.group("levels");
      if (!LumbarShorthand.levelsIn(levels).equals(named)) {
        if (first.matches("(?i).* (through|to) .*")) return null;
        levels = String.join(", ", region.levels().stream().filter(named::contains).toList());
      }
    }
    return new Suggestion("Spondylosis.", levels == null ? null : "Spondylosis at " + levels + ".");
  }

  // When the existing qualifier checks allow separate decisions for the same level,
  // map only an independently stated disc change. Leave every focal row in place.
  static Suggestion separatedPhrase(
      SpineRegion region, AstraReview.Observation source, String phrase) {
    int colon = phrase.indexOf(": ");
    if (colon < 1) return null;
    String level = phrase.substring(0, colon);
    if (!region.levels().contains(level)
        || !DISC_SITE.matcher(source.location()).matches()
        || !LumbarShorthand.levelsIn(source.location()).contains(level)) return null;
    String term = phrase.substring(colon + 2).replaceFirst("[.]$", "");
    if (!Pattern.compile("(?i)(?:^|[.]\\s+)" + Pattern.quote(term) + "(?:[.]| (?:and|with) |,|$)")
        .matcher(source.detail())
        .find()) return null;
    return overview(region, level, term, source.confidence(), source.alsoCheck());
  }
}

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

import static org.weasis.dicom.reportcomposer.AiSchema.arrayOf;
import static org.weasis.dicom.reportcomposer.AiSchema.entry;
import static org.weasis.dicom.reportcomposer.AiSchema.enumOf;
import static org.weasis.dicom.reportcomposer.AiSchema.object;
import static org.weasis.dicom.reportcomposer.AiSchema.type;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.SpineRegion;

/** Local, editable transcription view. The original findings and evidence stay intact. */
final class LumbarShorthand {
  static final String INSTRUCTIONS =
      """

      For each spine finding also return phrases for a separate transcription view. Keep the
      detailed finding, uncertainty, grades, limitations and citations complete as above.
      In phrases, give one concise positive observation per entry, with a single level and
      no level prefix in the text. Use general for non-level findings or ambiguous localization.
      Preserve uncertainty, measurements, laterality and severity. Use standard terminology.
      Give short noun phrases, without explanations, citations or repeated impressions. For example,
      keep a disc finding and foraminal narrowing in separate entries at the same level.
      Do not add interpretations. Keep normal statements and coverage details in the full read.
      Do not assign levels when numbering is uncertain without stating that in limitations.
      """;

  private static final String GENERAL = "general";

  static SpineRegion region(String overview) {
    for (SpineRegion region : SpineRegion.values()) {
      if (overview.startsWith(region.examTemplate() + " • ")) return region;
    }
    return null;
  }

  private static final Pattern UNCERTAINTY =
      Pattern.compile(
          "(?i)\\b(possible|possibly|suspect(?:ed)?|may|might|suggests?|questionable|uncertain|equivocal|cannot exclude|likely|probable)\\b");
  private static final Pattern NUMBERING =
      Pattern.compile(
          "(?i)transitional|sacrali[sz]|lumbari[sz]|numbering|enumeration|provisional|level designation");
  private static final Pattern LEVEL =
      Pattern.compile("(?i)\\b([CTL]\\d{1,2})\\s*[-–—]\\s*([CTLS]?\\d{1,2})\\b");
  private static final String GRADE_VALUE =
      "grade[- ]*(?:[1-4]|iv|i{1,3})(?: *[-–/] *(?:[1-4]|iv|i{1,3}))?";
  private static final Pattern GRADE =
      Pattern.compile(
          "(?i)\\b(?:(?:mild|moderate|severe) +)?(?:"
              + GRADE_VALUE
              + " +)?anterolisthesis\\b"
              + "(?:,? +(?:\\("
              + GRADE_VALUE
              + "\\)|"
              + GRADE_VALUE
              + "\\b))?");
  private static final Pattern BULGE =
      Pattern.compile(
          "(?i)\\b(?:(?:shallow|slight|small|minimal|mild|tiny|subtle|posterior) +)*"
              + "(?:(right|left)[- ]eccentric +)?(?:posterior +)?(?:dis[ck](?:al)? +bulg(?:e|ing)|bulging +dis[ck]|bulge|(?<=posterior )bulging)\\b");
  private static final Pattern NF =
      Pattern.compile(
          "(?i)\\b(?:(?:neural|neuro)\\s*)?foraminal (?:narrowing|stenosis)\\b|\\bnf (?:narrowing|stenosis)\\b");
  private static final Pattern BILATERAL = Pattern.compile("(?i)\\b(?:bilateral|bilat|bl)\\b");
  private static final Map<String, String> ALIASES =
      Map.of("endplate", "endp", "hyperintense", "hyperint", "nonspecific", "nonspec");

  private LumbarShorthand() {}

  static boolean isLumbar(String overview) {
    return overview.startsWith(ExamTemplate.LUMBAR_SPINE + " • ");
  }

  static Map<String, Object> phraseSchema(SpineRegion region) {
    List<String> choices = new ArrayList<>(region.levels());
    choices.add(GENERAL);
    return arrayOf(object(entry("level", enumOf(choices)), entry("text", type("string"))));
  }

  // Only known spelling pairs can be learned. No arbitrary history text enters a draft or request.
  record Style(Map<String, String> aliases) {
    static Style learn(Set<String> instructions) {
      Map<String, String> learned = new LinkedHashMap<>();
      ALIASES.forEach(
          (word, shortForm) -> {
            long shortCount = votes(instructions, shortForm);
            if (shortCount >= 5 && shortCount >= 2 * votes(instructions, word)) {
              learned.put(word, shortForm);
            }
          });
      return new Style(Map.copyOf(learned));
    }

    private static long votes(Set<String> texts, String word) {
      Pattern token = Pattern.compile("(?i)\\b" + Pattern.quote(word) + "\\b");
      return texts.stream().filter(s -> token.matcher(s).find()).count();
    }

    String phrase(String raw) {
      String text = raw.strip().replaceAll("\\s+", " ").replaceFirst("[.]+$", "");
      text = GRADE.matcher(text).replaceAll("anterolisthesis");
      text =
          BULGE
              .matcher(text)
              .replaceAll(
                  m ->
                      m.group(1) == null
                          ? "disc bulge"
                          : ("right".equalsIgnoreCase(m.group(1)) ? "R" : "L")
                              + " eccentric disc bulge");
      text = NF.matcher(text).replaceAll("NF stenosis");
      text = BILATERAL.matcher(text).replaceAll("bl");
      text = text.replaceAll("(?i)\\b(?:hypertrophic )?facet arthropathy\\b", "facet arthrosis");
      for (var pair : aliases.entrySet()) {
        text = text.replaceAll("(?i)\\b" + pair.getKey() + "\\b", pair.getValue());
      }
      if (text.isBlank()) return "";
      if (!text.startsWith("bl ")) text = Character.toUpperCase(text.charAt(0)) + text.substring(1);
      return text + ".";
    }
  }

  record Draft(String text, boolean checkNumbering, boolean legacy, List<Integer> review) {}

  static boolean checkNumbering(JsonNode answer) {
    return NUMBERING.matcher(answer.toString()).find();
  }

  static String numberingNote(JsonNode answer) {
    for (JsonNode limitation : answer.path("limitations")) {
      if (NUMBERING.matcher(limitation.asText()).find()) return limitation.asText();
    }
    return "";
  }

  static Draft format(JsonNode answer, Style style) {
    return format(answer, style, false, SpineRegion.LUMBAR);
  }

  // Review each structured phrase separately. If shortening might lose a qualification or
  // contradict the source level, fall back to the complete finding for manual editing.
  static List<String> reviewPhrases(JsonNode finding, Style style, SpineRegion region) {
    if (UNCERTAINTY.matcher(finding.path("finding").asText()).find()) return List.of();
    var one = JsonNodeFactory.instance.objectNode();
    one.putArray("findings").add(finding);
    Draft draft = format(one, style, true, region);
    if (!draft.legacy() && !draft.review().isEmpty()) return List.of();
    return draft.text().lines().toList();
  }

  private static Draft format(JsonNode answer, Style style, boolean separate, SpineRegion region) {
    Map<String, Set<String>> lines = new LinkedHashMap<>();
    lines.put(GENERAL, new LinkedHashSet<>());
    region.levels().forEach(level -> lines.put(level, new LinkedHashSet<>()));
    boolean legacy = false;
    List<Integer> review = new ArrayList<>();
    int index = 0;
    for (var finding : answer.path("findings")) {
      index++;
      // Subtle candidates require an individual decision in AI Review. Do not merge their
      // abbreviated wording into the alternate lumbar transcription preview.
      if ("also_check".equals(finding.path("review_group").asText())) {
        review.add(index);
        continue;
      }
      // The scratch view has no row decisions. Flag overview conversions for comparison.
      if (!separate) {
        var overview =
            SpineTranscription.overview(
                region,
                finding.path("location").asText("").strip(),
                finding.path("finding").asText("").strip(),
                finding.path("confidence").asText(),
                false);
        if (overview != null) {
          lines.get(GENERAL).add(overview.text());
          review.add(index);
          legacy |= !finding.path("phrases").isArray();
          continue;
        }
      }
      if (!finding.path("phrases").isArray()) {
        legacy = true;
        legacyPhrases(finding, lines, style);
        review.add(index);
        continue;
      }
      String detail = finding.path("finding").asText();
      boolean check =
          finding.path("phrases").isEmpty() || "low".equals(finding.path("confidence").asText());
      var location = LEVEL.matcher(finding.path("location").asText().toUpperCase(Locale.ROOT));
      String first = location.find() ? canonicalLevel(location) : "";
      boolean singleLevel = !first.isEmpty() && !location.find();
      if (UNCERTAINTY.matcher(detail).find()) check = true;
      for (var phrase : finding.path("phrases")) {
        String level = phrase.path("level").asText();
        String text = style.phrase(phrase.path("text").asText(""));
        if (singleLevel && !GENERAL.equals(level) && !first.equals(level)) {
          check = true;
          continue;
        }
        if (lines.containsKey(level) && !text.isEmpty()) {
          lines.get(level).add(text);
        } else check = true;
      }
      if (check) review.add(index);
    }
    List<String> output = new ArrayList<>();
    lines.forEach(
        (level, phrases) -> {
          if (phrases.isEmpty()) return;
          String prefix = level.equals(GENERAL) ? "" : level + ": ";
          var sorted =
              phrases.stream().sorted(Comparator.comparingInt(LumbarShorthand::order)).toList();
          if (separate) sorted.forEach(text -> output.add(prefix + text));
          else output.add(prefix + String.join(" ", sorted));
        });
    return new Draft(
        String.join("\n", output), checkNumbering(answer), legacy, List.copyOf(review));
  }

  // Preserve order within each group, matching the form's disc, facet, canal, foramen sequence.
  static int order(String phrase) {
    String lower = phrase.toLowerCase(Locale.ROOT);
    if (lower.contains("listhesis")) return 0;
    if (lower.contains("disc ") || lower.contains("annular fissure")) return 1;
    if (lower.contains("facet")) return 2;
    if (lower.contains("canal")) return 3;
    if (lower.contains("nf stenosis")) return 4;
    return 5;
  }

  // Legacy packets have no per-finding phrases. Only lift recognized positive clauses.
  private static final Pattern LEGACY_POSITIVE =
      Pattern.compile(
          "(?i)(?:"
              + GRADE_VALUE
              + " )?(?:antero|retro)listhesis"
              + "|(?:(?:prominent|mild|moderate|severe|bilateral|left|right|hypertrophic) )*facet (?:arthropathy|arthrosis|hypertrophy)"
              + "|(?:slight|mild|moderate|severe) (?:bilateral|right|left) (?:neural )?foraminal (?:narrowing|stenosis)"
              + "|(?:slight|mild|moderate|severe) (?:right|left|bilateral) lateral recess narrowing"
              + "|(?:mild|moderate|severe) (?:spinal )?canal stenosis");
  private static final Pattern DISC_CONTEXT =
      Pattern.compile(
          "(?i)^(?:(?:the )?disc (?:is desiccated|desiccation)|(?:mild|moderate|severe) disc desiccation)"
              + "(?: and (?:slight |mild |moderate |severe )?disc height loss)?,? with ");
  private static final Pattern RECESS =
      Pattern.compile(
          "(?i)^(slight|mild|moderate|severe) encroachment (?:on|upon) (?:the )?(right|left|bilateral) lateral recess(?:es)?$");
  private static final Pattern QUALIFIERS =
      Pattern.compile("(?i) (?:without |related to |(?:minimally |slightly )?indenting ).+$");

  static Set<String> levelsIn(String text) {
    var levels = new LinkedHashSet<String>();
    var matches = LEVEL.matcher(text.toUpperCase(Locale.ROOT));
    while (matches.find()) levels.add(canonicalLevel(matches));
    return levels;
  }

  private static String canonicalLevel(java.util.regex.Matcher match) {
    return match.group(1) + "-" + match.group(2).replace(match.group(1).substring(0, 1), "");
  }

  private static void legacyPhrases(JsonNode finding, Map<String, Set<String>> lines, Style style) {
    var match = LEVEL.matcher(finding.path("location").asText().toUpperCase(Locale.ROOT));
    if (!match.find()) return;
    String level = canonicalLevel(match);
    if (match.find() || !lines.containsKey(level)) return;
    for (String sentence : finding.path("finding").asText().split("(?<=[.])\\s+")) {
      String clause =
          DISC_CONTEXT.matcher(sentence.strip().replaceFirst("\\.$", "")).replaceFirst("");
      clause = QUALIFIERS.matcher(clause).replaceFirst("");
      List<String> terms = new ArrayList<>();
      for (String part : clause.split("(?i) (?:with|and) ")) {
        String term =
            RECESS
                .matcher(part.replaceFirst("(?i)^an? ", ""))
                .replaceFirst("$1 $2 lateral recess narrowing");
        if (term.matches("(?i)(?:mild |slight )?uncovering")) continue;
        if (!BULGE.matcher(term).matches() && !LEGACY_POSITIVE.matcher(term).matches()) {
          terms.clear();
          break;
        }
        terms.add(style.phrase(term));
      }
      lines.get(level).addAll(terms);
    }
  }
}

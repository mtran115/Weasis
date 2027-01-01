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
import java.util.Locale;
import java.util.regex.Pattern;
import org.weasis.dicom.reportcomposer.AstraReview.Observation;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.SpineRegion;

/**
 * Only shorten recognized observations. Keep the source intact for review and for all fallbacks.
 */
final class AstraShorthand {
  private static final Pattern QUALIFIER =
      Pattern.compile(
          "(?i)\\b(right|left|bilateral|bl|mild|moderate|severe|trace|marked|partial|complete|high[- ]grade|low[- ]grade|\\d+(?:[.]\\d+)?\\s*(?:mm|cm|%))(?=\\W|$)");
  private static final Pattern CAUTION =
      Pattern.compile(
          "(?i)\\b(no|not|without|neither|negative|cannot|unlikely|questionable|possible|possibly|suggest\\w*|may|might|could|suspicious|suspect\\w*|uncertain|indeterminate|equivocal|likely|probable|perhaps|provisional\\w*|transitional|numbering|if|versus|vs)\\b");
  private static final Pattern CUFF =
      Pattern.compile(
          "(?i)^(?:(mild|moderate|severe) )?tendinosis of (?:the )?((?:(?:left|right) )?(?:supraspinatus|infraspinatus|subscapularis))(?: tendon)?[.]?$");
  private static final Pattern EFFUSION =
      Pattern.compile(
          "(?i)^(?:(trace|small|moderate|large) )?(?:(left|right) )?(?:knee )?joint effusion[.]?$");
  private static final Pattern LEAD =
      Pattern.compile("(?i)^(?:there (?:is|are)|findings demonstrate) (?:a |an )?");
  // Only omit whole, recognized routine sentences from the proposed positive wording.
  // Never strip a negation out of a clause or promote a rejected model phrase.
  private static final String STENOSIS =
      "(?:(?:central |spinal )?canal(?: or (?:neural )?foraminal)?|(?:neural )?foraminal) (?:stenosis|narrowing)";
  private static final Pattern ROUTINE =
      Pattern.compile(
          "(?i)(?:no (?:(?:significant|convincing|appreciable|definite) )?(?:"
              + STENOSIS
              + "|spondylolisthesis)(?: is (?:seen|evident))?"
              + "|(?:dorsal )?CSF is preserved, without cord deformation or significant "
              + STENOSIS
              + "|vertebral body heights(?: and craniocervical alignment)? are maintained(?:, without (?:convincing )?focal marrow edema)?"
              + "|disc heights are (?:largely )?(?:maintained|preserved)"
              + "|(?:the )?(?:[CTL]\\d{1,2}-[CTLS]?\\d{1,2} and )?[CTL]\\d{1,2}-[CTLS]?\\d{1,2} discs retain (?:relatively )?preserved signal and contour)[.]?");
  private static final Pattern SPINE_POSITIVE =
      Pattern.compile(
          "(?i)\\b(disc bulge|disc desiccation|anterolisthesis|facet arthropathy|straightening of the (?:normal )?(?:cervical|lumbar) lordosis|(?:neural )?foraminal (?:stenosis|narrowing))\\b");
  // A short phrase returned by the model is not itself evidence of a local wording match.
  private static final Pattern SPINE_TERM =
      Pattern.compile(
          "(?i)\\b(disc (?:bulge|protrusion|extrusion|herniation|desiccation|height loss)|annular fissure|(?:antero|retro)listhesis|facet (?:arthrosis|arthropathy|hypertrophy)|(?:canal|NF|foraminal|lateral recess) (?:narrowing|stenosis)|spondylosis|straightening of the (?:cervical|lumbar) lordosis|endp|hyperint|nonspec)\\b");

  private AstraShorthand() {}

  static String singlePositive(String detail) {
    String[] sentences = detail.split("(?<=[.])\\s+");
    for (int i = 1; i < sentences.length; i++) {
      if (!ROUTINE.matcher(sentences[i]).matches()) return null;
    }
    return sentences[0];
  }

  // Mixed positive/negative observations stay one decision with all their original evidence.
  // Shorten the source itself, so a mismatched level, severity or side in the model's short
  // phrases cannot enter this fallback.
  static String spineWording(Observation source, LumbarShorthand.Style style, SpineRegion region) {
    String original = wording(region.examTemplate(), source);
    if (source.alsoCheck() || source.confidence().equals("low")) return original;
    String first = singlePositive(source.detail());
    if (first == null || first.equals(source.detail())) return original;
    String location = source.location();
    if (!SPINE_POSITIVE.matcher(first).find() || CAUTION.matcher(location + " " + first).find())
      return original;
    String positive = conciseSpineText(LEAD.matcher(first).replaceFirst(""));
    String prefix = location + " — ";
    var levels = LumbarShorthand.levelsIn(location);
    if (!region.levels().containsAll(LumbarShorthand.levelsIn(location + " " + first)))
      return original;
    if (location.matches("(?i)[CTL]\\d{1,2}\\s*[-–—]\\s*[CTLS]?\\d{1,2}")) {
      String level = levels.iterator().next();
      if (!levels.containsAll(LumbarShorthand.levelsIn(first))) return original;
      prefix = level + ": ";
    } else if (location.matches(
            "(?i)[CTL]\\d{1,2}-[CTLS]?\\d{1,2} through [CTL]\\d{1,2}-[CTLS]?\\d{1,2} (?:intervertebral )?discs")
        && positive.toLowerCase(Locale.ROOT).contains("disc desiccation")
        && LumbarShorthand.levelsIn(first).containsAll(levels)) {
      prefix = "";
    } else if (location.matches("(?i)(cervical|lumbar) alignment")
        && positive
            .toLowerCase(Locale.ROOT)
            .contains(location.split(" ")[0].toLowerCase(Locale.ROOT) + " lordosis")) {
      prefix = "";
      positive =
          positive.replaceFirst("(?i)^straightening of the normal ", "Straightening of the ");
    }
    String text = prefix + style.phrase(positive);
    if (!terms(location + " " + first).equals(terms(text))
        || !LumbarShorthand.levelsIn(location + " " + first).equals(LumbarShorthand.levelsIn(text)))
      return original;
    return text.replaceAll("\\bright of midline\\b", "R of midline")
        .replaceAll("\\bleft of midline\\b", "L of midline");
  }

  private static String conciseSpineText(String text) {
    return text.replaceFirst(
            "(?i)\\bindentation of the ventral thecal sac\\b", "ventral thecal sac indentation")
        .replaceFirst("(?i)\\bthinning of the ventral CSF space\\b", "ventral CSF space thinning")
        .replaceFirst(
            "(?i)\\bdisc bulge, slightly more conspicuous (right|left) of midline, with ",
            "disc bulge slightly greater $1 of midline, ");
  }

  private static java.util.Set<String> concepts(String text) {
    var found = new java.util.HashSet<String>();
    var matcher = SPINE_TERM.matcher(text.toLowerCase(Locale.ROOT));
    while (matcher.find()) found.add(matcher.group());
    return found;
  }

  static boolean preservesQualifiers(
      Observation source, List<String> phrases, LumbarShorthand.Style style) {
    String original = source.location() + " " + source.detail();
    if (CAUTION.matcher(original).find() || source.confidence().equals("low")) return false;
    String result = String.join(" ", phrases);
    if (phrases.stream().anyMatch(p -> !SPINE_TERM.matcher(p).find())
        || !concepts(style.phrase(source.detail())).equals(concepts(result))) return false;
    var qualifiers = terms(original);
    // A bag of qualifiers cannot verify the assignment of side-specific grades across levels.
    if (qualifiers.contains("right") && qualifiers.contains("left")
        || LumbarShorthand.levelsIn(original).size() > 1) return false;
    return !CAUTION.matcher(result).find()
        && LumbarShorthand.levelsIn(original).equals(LumbarShorthand.levelsIn(result))
        && qualifiers.equals(terms(result));
  }

  private static java.util.Set<String> terms(String text) {
    var result = new java.util.HashSet<String>();
    var matcher = QUALIFIER.matcher(text.toLowerCase(Locale.ROOT));
    while (matcher.find()) result.add(matcher.group().replace("bilateral", "bl").replace(" ", ""));
    return result;
  }

  static String wording(ExamTemplate exam, Observation source) {
    String detail = source.detail();
    String location = source.location();
    if (!source.alsoCheck()
        && !source.confidence().equals("low")
        && !CAUTION.matcher(location + " " + detail).find()
        && (exam == ExamTemplate.SHOULDER || exam == ExamTemplate.KNEE)) {
      String concise = LEAD.matcher(detail).replaceFirst("");
      if (exam == ExamTemplate.SHOULDER) {
        var cuff = CUFF.matcher(concise);
        if (!cuff.matches()) return source.original();
        concise =
            (cuff.group(1) == null ? "" : cuff.group(1) + " ") + cuff.group(2) + " tendinosis.";
      } else if (EFFUSION.matcher(concise).matches()) {
        concise = concise.replaceFirst("(?i)\\bknee joint effusion", "joint effusion");
      } else if (!concise.matches("(?i)\\d+(?:\\.\\d+)? (?:mm|cm) cyst[.]?")) {
        return source.original();
      }
      if (!concise.isBlank() && !concise.equals(detail))
        detail = Character.toUpperCase(concise.charAt(0)) + concise.substring(1);
      // Suppress only a redundant anatomic heading. Retain sides and more specific sites.
      if (exam == ExamTemplate.SHOULDER
          && location.matches(
              "(?i)(?:rotator cuff|(?:supraspinatus|infraspinatus|subscapularis) tendon)")
          && (location.equalsIgnoreCase("rotator cuff")
              || detail
                  .toLowerCase(Locale.ROOT)
                  .contains(location.toLowerCase(Locale.ROOT).split(" ")[0]))
          && detail.matches("(?i).*(?:supraspinatus|infraspinatus|subscapularis) tendinosis[.]?"))
        return detail;
      if (exam == ExamTemplate.KNEE
          && location.matches("(?i)(knee|joint|knee joint|joint fluid)")
          && EFFUSION.matcher(detail).matches()) return detail;
    }
    return original(location, detail);
  }

  static String original(String location, String detail) {
    return detail.toLowerCase(Locale.ROOT).contains(location.toLowerCase(Locale.ROOT))
        ? detail
        : location + " — " + detail;
  }
}

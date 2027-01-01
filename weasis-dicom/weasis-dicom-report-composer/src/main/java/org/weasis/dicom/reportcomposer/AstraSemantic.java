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

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.weasis.dicom.reportcomposer.AstraMappings.Key;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

/** Retrieval only. Similarity never authorizes editing, accepting or saving a finding. */
final class AstraSemantic {
  private AstraSemantic() {}

  // Pilot cutoffs for ranking, not clinical confidence.
  static final double MIN_SCORE = .84;
  static final double MIN_MARGIN = .05;
  private static final Pattern EXCLUDE =
      Pattern.compile(
          "\\b(?:no|not|without|neither|nor|negative|cannot|unlikely|questionable|possible|possibly|probabl\\w*|potential\\w*|concern\\w*|favou?r\\w*|consider\\w*|apparently|apparent|doubt\\w*|borderline|versus|suggest\\w*|may|might|could|suspicious|suspect\\w*|uncertain|indeterminate|equivocal|likely|perhaps|provisional\\w*|transitional|numbering|if|vs|absent|absence|exclude\\w*|free|normal|intact|preserved|resolved|prior|previous\\w*|interval|stable|worsen\\w*|improv\\w*|new|post\\w*operative|acute|chronic|and|or|but|except|grade|tearing|torn|detached|displaced|recurrent|postsurgical|multiple|numerous|complex|atypical|malignan\\w*|increas\\w*|decreas\\w*|unchanged|question|none|lack\\w*)\\b|[?;!%/<>\\n]|\\.(?!\\d)(?=\\s*\\S)");
  private static final Pattern TYPE =
      Pattern.compile(
          "\\b(?:degenerative|arthrosis|osteoarthritis|degeneration|tendinosis|bursitis|effusion|cyst|lipoma|ganglion|osteophytes?|edema|synovitis|chondromalacia|spondylosis|hemangioma|disc bulge|stenosis|tear|rupture|fracture|protrusion|extrusion|compression|mass|lesion|nodule)\\b");
  private static final Pattern PROTECTED =
      Pattern.compile(
          "\\b(?:right|left|bilateral|slight|minimal|mild|moderate|severe|trace|marked|small|tiny|large|subtle|early|advanced|partial|complete|high|low|full|thickness|focal|diffuse|anterior|posterior|medial|lateral|superior|inferior|proximal|distal|central|paracentral|foraminal|canal|acromioclavicular|glenohumeral|subacromial|subdeltoid|subcoracoid|supraspinatus|infraspinatus|subscapularis|biceps|patellar|quadriceps|meniscus|meniscal|acl|pcl|mcl|lcl|labral|labrum|humeral|femoral|tibial|patellofemoral|radial|ulnar|volar|dorsal|plantar|\\d+(?:\\.\\d+)?\\s*(?:mm|cm|ml))\\b");
  private static final Pattern DIGITS = Pattern.compile("\\d");
  private static final Pattern LEVEL = Pattern.compile("\\b[ctl]\\d{1,2}-[ctls]?\\d{1,2}\\b");

  record Match(Key example, String wording, double score) {}

  // Fixed vocabulary only. These labels describe words present, not a clinical classification.
  static String feedbackTopic(String observation) {
    var matches = TYPE.matcher(normalize(observation));
    if (!matches.find()) return "other";
    var first = matches.group();
    return matches.find() ? "multiple terms" : first;
  }

  private record Scope(
      ExamTemplate exam,
      String site,
      String confidence,
      String type,
      Set<String> qualifiers,
      Set<String> levels) {}

  private record Candidate(Key key, String wording, String text) {}

  @FunctionalInterface
  interface Encoder {
    Map<String, float[]> encode(List<String> queries, List<String> examples)
        throws IOException, InterruptedException;
  }

  static String normalize(String value) {
    return value
        .toLowerCase(Locale.ROOT)
        .replace('–', '-')
        .replace('—', '-')
        .replaceAll("\\bac\\b", "acromioclavicular")
        .replaceAll("\\b(?:oa|osteoarthrosis)\\b", "osteoarthritis")
        .replaceAll("\\bosteoarthritic\\b", "degenerative")
        .replaceAll("\\b(?:bl|bilat)\\b", "bilateral")
        .replaceAll("\\b(?:r|rt)\\b", "right")
        .replaceAll("\\b(?:l|lt)\\b(?!\\d)", "left")
        .replaceAll("\\bnf\\b", "foraminal")
        .replaceAll("\\bmod\\b", "moderate")
        .replaceAll("\\bsev\\b", "severe")
        .strip();
  }

  private static Scope scope(Key key, String observation, boolean replacement) {
    if (key.alsoCheck()
        || !Set.of("medium", "high").contains(key.confidence())
        || observation.length() > 512
        || key.location().isBlank()) return null;
    String site = normalize(key.location());
    String text = normalize(observation);
    String full = replacement ? text : site + " " + text;
    if (EXCLUDE.matcher(full).find() || text.length() > 512) return null;
    var types = TYPE.matcher(text);
    if (!types.find()) return null;
    String type = types.group();
    if (types.find()
        || Set.of("tear", "rupture", "fracture", "compression", "mass", "lesion", "nodule")
            .contains(type)) return null;
    if (Set.of("arthrosis", "degenerative", "degeneration", "osteoarthritis").contains(type))
      type = "degeneration";
    var levels = LumbarShorthand.levelsIn(full);
    if (levels.size() > 1) return null;
    String rest = LEVEL.matcher(full).replaceAll(" ");
    var qualifiers = new java.util.HashSet<String>();
    var words = PROTECTED.matcher(rest);
    while (words.find()) qualifiers.add(words.group().replace(" ", ""));
    // Unrecognized numbers and compound measurements are out of scope.
    if (DIGITS.matcher(words.replaceAll(" ")).find()) return null;
    if (qualifiers.stream().filter(Set.of("right", "left", "bilateral")::contains).count() > 1)
      return null;
    return new Scope(key.exam(), site, key.confidence(), type, qualifiers, levels);
  }

  static Map<Key, Match> find(List<Key> requested, Map<Key, String> library, Encoder encoder)
      throws IOException, InterruptedException {
    if (requested.isEmpty() || library.isEmpty()) return Map.of();
    var queries = new LinkedHashMap<Key, Scope>();
    for (var key : requested) {
      if (library.containsKey(key)) continue;
      var scope = scope(key, key.observation(), false);
      if (scope != null) queries.put(key, scope);
    }
    if (queries.isEmpty()) return Map.of();
    var scopes = Set.copyOf(queries.values());
    Map<Scope, List<Candidate>> groups = new HashMap<>();
    for (var entry : library.entrySet()) {
      var key = entry.getKey();
      if (scopes.stream().noneMatch(s -> s.exam() == key.exam())) continue;
      var scope = scope(key, key.observation(), false);
      if (scope == null
          || !scopes.contains(scope)
          || !scope.equals(scope(key, entry.getValue(), true))) continue;
      groups
          .computeIfAbsent(scope, k -> new ArrayList<>())
          .add(new Candidate(key, entry.getValue(), normalize(key.observation())));
    }
    if (groups.isEmpty()) return Map.of();
    var texts =
        queries.entrySet().stream()
            .filter(e -> groups.containsKey(e.getValue()))
            .map(e -> normalize(e.getKey().observation()))
            .distinct()
            .toList();
    var examples =
        groups.values().stream().flatMap(List::stream).map(Candidate::text).distinct().toList();
    var vectors = encoder.encode(texts, examples);
    Map<Key, Match> result = new HashMap<>();
    for (var q : queries.entrySet()) {
      if (!groups.containsKey(q.getValue())) continue;
      float[] vector = vectors.get(normalize(q.getKey().observation()));
      Map<String, Match> choices = new HashMap<>();
      for (var candidate : groups.get(q.getValue())) {
        float[] other = vectors.get(candidate.text());
        double score = 0;
        for (int i = 0; i < vector.length; i++) score += vector[i] * other[i];
        var match = new Match(candidate.key(), candidate.wording(), Math.min(1, score));
        choices.merge(candidate.wording(), match, (a, b) -> a.score() >= b.score() ? a : b);
      }
      var top =
          choices.values().stream()
              .sorted(java.util.Comparator.comparingDouble(Match::score).reversed())
              .limit(2)
              .toList();
      var best = top.getFirst();
      if (best.score() >= MIN_SCORE
          && (top.size() == 1 || best.score() - top.getLast().score() >= MIN_MARGIN))
        result.put(q.getKey(), best);
    }
    return Map.copyOf(result);
  }
}

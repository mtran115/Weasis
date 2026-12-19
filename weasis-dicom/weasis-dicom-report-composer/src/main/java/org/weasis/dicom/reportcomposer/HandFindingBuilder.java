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
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.GeneratedFinding;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.KeyedFinding;

final class HandFindingBuilder {
  private static final String EDEMA_CAUSE = " may be related to bony contusion or osteoarthrosis";

  private HandFindingBuilder() {}

  static List<GeneratedFinding> generate(Selection selection) {
    return generateKeyed(selection).stream().map(KeyedFinding::finding).toList();
  }

  static List<KeyedFinding> generateKeyed(Selection selection) {
    Objects.requireNonNull(selection);
    List<KeyedFinding> findings = new ArrayList<>();
    if (selection.normal() && !selection.hasStructuredPositiveFinding()) {
      addFinding(findings, "normal", "Normal MRI of the hand");
    }
    if (selection.limitedExam() != LimitedExam.NONE) {
      addFinding(findings, "limited", selection.limitedExam().phrase());
    }
    if (selection.firstCmcOa().hasFinding()) {
      addFinding(findings, "first-cmc-oa", firstCmcOaDescription(selection.firstCmcOa()));
    }
    selection
        .metacarpals()
        .forEach(
            (digit, finding) ->
                addBoneFindings(
                    findings,
                    "metacarpal:" + digit.name(),
                    bonePartPhrase(digit.ordinalWord() + " metacarpal", finding.part()),
                    finding));
    selection
        .phalanges()
        .forEach(
            (digit, finding) -> {
              PhalanxSegment segment =
                  finding.segment() == PhalanxSegment.NONE
                      ? PhalanxSegment.PROXIMAL
                      : finding.segment();
              String name = digit.ordinalWord() + " " + segment.phrase() + " phalanx";
              addBoneFindings(
                  findings,
                  "phalanx:" + digit.name(),
                  bonePartPhrase(name, finding.bone().part()),
                  finding.bone());
            });
    selection
        .carpals()
        .forEach(
            (bone, finding) ->
                addBoneFindings(findings, "carpal:" + bone.name(), "the " + bone.phrase(), finding));
    selection
        .tendons()
        .forEach(
            (digit, finding) -> {
              if (finding.tenosynovitis() != Degree.NONE) {
                String tendon = finding.extensor() ? "extensor tendon" : "flexor tendon";
                String text =
                    finding.tenosynovitis().phrase()
                        + " tenosynovitis of the "
                        + tendon
                        + " of the "
                        + digit.ordinalWord()
                        + " digit";
                addFinding(
                    findings, "tendon:" + digit.name(), withExtras(text, finding.extras()));
              }
            });
    selection
        .joints()
        .forEach(
            (digit, finding) -> {
              if (finding.effusion() != EffusionSize.NONE) {
                JointLevel level =
                    finding.level() == JointLevel.NONE ? JointLevel.MCP : finding.level();
                String jointName =
                    digit == Digit.FIRST && level == JointLevel.PIP
                        ? "interphalangeal"
                        : level.phrase();
                String text =
                    finding.effusion().phrase()
                        + " "
                        + digit.ordinalWord()
                        + " "
                        + jointName
                        + " joint effusion, nonspecific and potentially inflammatory";
                addFinding(findings, "joint:" + digit.name(), withExtras(text, finding.extras()));
              }
            });
    if (selection.cyst().hasFinding()) {
      addFinding(findings, "cyst", cystDescription(selection.cyst()));
    }
    if (!selection.swelling().isEmpty()) {
      String text = "Soft tissue swelling along the " + sides(selection.swelling()) + " hand";
      addFinding(findings, "swelling", withExtras(text, selection.swellingExtras()));
    }
    if (ComposerText.hasText(selection.freeText())) {
      findings.add(
          new KeyedFinding(
              "free-text", new GeneratedFinding(ComposerText.sentence(selection.freeText()), "")));
    }
    return List.copyOf(findings);
  }

  private static String firstCmcOaDescription(FirstCmcOaSelection oa) {
    String prefix = oa.degree() == Degree.NONE ? "" : oa.degree().phrase() + " ";
    StringBuilder text = new StringBuilder(prefix).append("osteoarthrosis of the 1st CMC joint");
    if (oa.edema() && oa.cysticChange()) {
      text.append(" with surrounding bone marrow edema and cystic change");
    } else if (oa.edema()) {
      text.append(" with surrounding bone marrow edema");
    } else if (oa.cysticChange()) {
      text.append(" with cystic change");
    }
    if (oa.subluxation()) {
      text.append(" and radial subluxation");
    }
    return withExtras(text.toString(), oa.extras());
  }

  private static String bonePartPhrase(String boneName, BonePart part) {
    return switch (part) {
      case HEAD -> "the " + boneName + " head";
      case BASE -> "the base of the " + boneName;
      case NONE -> "the " + boneName;
    };
  }

  private static void addBoneFindings(
      List<KeyedFinding> findings, String keyPrefix, String bonePhrase, BoneSelection finding) {
    List<Map.Entry<String, String>> sentences = new ArrayList<>();
    String degree = finding.degree() == Degree.NONE ? "" : finding.degree().phrase() + " ";
    if (finding.fracture()) {
      sentences.add(
          Map.entry(
              "fracture",
              degree + "bony contusion and/or nondisplaced fracture of " + bonePhrase));
    }
    if (finding.edema()) {
      String changes =
          finding.cysticChange() ? "bone marrow edema and cystic change" : "bone marrow edema";
      sentences.add(
          Map.entry("edema", degree + changes + " involving " + bonePhrase + EDEMA_CAUSE));
    } else {
      if (!finding.fracture() && finding.degree() != Degree.NONE) {
        sentences.add(Map.entry("contusion", degree + "bony contusion of " + bonePhrase));
      }
      if (finding.cysticChange()) {
        sentences.add(Map.entry("cystic", "Cystic change of " + bonePhrase));
      }
    }
    for (var sentence : sentences) {
      boolean first = sentence == sentences.getFirst();
      addFinding(
          findings,
          keyPrefix + ":" + sentence.getKey(),
          first ? withExtras(sentence.getValue(), finding.extras()) : sentence.getValue());
    }
  }

  private static String cystDescription(CystSelection cyst) {
    String size = ComposerText.clean(cyst.size());
    StringBuilder text = new StringBuilder();
    if (!size.isEmpty()) {
      text.append("A ").append(size).append(" ganglion or synovial cyst");
    } else {
      text.append("A ganglion or synovial cyst");
    }
    if (!cyst.sides().isEmpty()) {
      text.append(" along the ").append(sides(cyst.sides())).append(" hand");
    }
    String level = ComposerText.clean(cyst.level());
    if (!level.isEmpty()) {
      String lower = level.toLowerCase(Locale.ROOT);
      if (lower.startsWith("at ") || lower.startsWith("along ") || lower.startsWith("over ")) {
        text.append(' ').append(level);
      } else {
        text.append(" at the level of the ").append(level);
      }
    }
    return text.toString();
  }

  private static String sides(List<HandSide> selected) {
    List<String> names = selected.stream().map(HandSide::phrase).toList();
    if (names.size() == 1) return names.getFirst();
    if (names.size() == 2) return names.get(0) + " and " + names.get(1);
    return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.getLast();
  }

  private static String withExtras(String sentence, String extras) {
    String clean = ComposerText.clean(extras);
    return clean.isEmpty() ? sentence : sentence + ", " + clean;
  }

  private static void addFinding(List<KeyedFinding> findings, String key, String text) {
    String sentence = ComposerText.sentence(capitalize(text));
    findings.add(new KeyedFinding(key, new GeneratedFinding(sentence, "")));
  }

  private static String capitalize(String text) {
    String clean = ComposerText.clean(text);
    if (clean.isEmpty()) return "";
    return Character.toUpperCase(clean.charAt(0)) + clean.substring(1);
  }

  enum Digit {
    FIRST("1st", "1st digit"),
    SECOND("2nd", "2nd digit"),
    THIRD("3rd", "3rd digit"),
    FOURTH("4th", "4th digit"),
    FIFTH("5th", "5th digit");

    private final String ordinalWord;
    private final String label;

    Digit(String ordinalWord, String label) {
      this.ordinalWord = ordinalWord;
      this.label = label;
    }

    String ordinalWord() {
      return ordinalWord;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  enum Degree {
    NONE("None", ""),
    MINIMAL("Minimal", "minimal"),
    MILD("Mild", "mild"),
    MODERATE("Moderate", "moderate"),
    SEVERE("Severe", "severe");

    private final String label;
    private final String phrase;

    Degree(String label, String phrase) {
      this.label = label;
      this.phrase = phrase;
    }

    String phrase() {
      return phrase;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  enum EffusionSize {
    NONE("None", ""),
    SMALL("Small", "small"),
    MODERATE("Moderate", "moderate");

    private final String label;
    private final String phrase;

    EffusionSize(String label, String phrase) {
      this.label = label;
      this.phrase = phrase;
    }

    String phrase() {
      return phrase;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  enum JointLevel {
    NONE("None", ""),
    MCP("MCP", "MCP"),
    PIP("PIP", "PIP"),
    DIP("DIP", "DIP"),
    CMC("CMC", "CMC");

    private final String label;
    private final String phrase;

    JointLevel(String label, String phrase) {
      this.label = label;
      this.phrase = phrase;
    }

    String phrase() {
      return phrase;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  enum BonePart {
    NONE("Whole", ""),
    HEAD("Head", "head"),
    BASE("Base", "base");

    private final String label;
    private final String phrase;

    BonePart(String label, String phrase) {
      this.label = label;
      this.phrase = phrase;
    }

    String phrase() {
      return phrase;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  enum PhalanxSegment {
    NONE("None", ""),
    PROXIMAL("Proximal", "proximal"),
    MIDDLE("Middle", "middle"),
    DISTAL("Distal", "distal");

    private final String label;
    private final String phrase;

    PhalanxSegment(String label, String phrase) {
      this.label = label;
      this.phrase = phrase;
    }

    String phrase() {
      return phrase;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  enum CarpalBone {
    DISTAL_RADIUS("Distal radius", "distal radius"),
    DISTAL_ULNA("Distal ulna", "distal ulna"),
    SCAPHOID("Scaphoid", "scaphoid"),
    LUNATE("Lunate", "lunate"),
    TRIQUETRUM("Triquetrum", "triquetrum"),
    TRAPEZIUM("Trapezium", "trapezium"),
    TRAPEZOID("Trapezoid", "trapezoid"),
    CAPITATE("Capitate", "capitate"),
    HAMATE("Hamate", "hamate"),
    PISIFORM("Pisiform", "pisiform");

    private final String label;
    private final String phrase;

    CarpalBone(String label, String phrase) {
      this.label = label;
      this.phrase = phrase;
    }

    String phrase() {
      return phrase;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  enum HandSide {
    DORSAL("Dorsal", "dorsal"),
    VOLAR("Volar", "volar"),
    RADIAL("Radial", "radial"),
    ULNAR("Ulnar", "ulnar");

    private final String label;
    private final String phrase;

    HandSide(String label, String phrase) {
      this.label = label;
      this.phrase = phrase;
    }

    String phrase() {
      return phrase;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  enum LimitedExam {
    NONE("None", ""),
    MOTION("Motion", "Limited exam due to motion"),
    ARTIFACT("Artifact", "Limited exam due to artifact");

    private final String label;
    private final String phrase;

    LimitedExam(String label, String phrase) {
      this.label = label;
      this.phrase = phrase;
    }

    String phrase() {
      return phrase;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  record FirstCmcOaSelection(
      Degree degree, boolean edema, boolean cysticChange, boolean subluxation, String extras) {
    static final FirstCmcOaSelection EMPTY =
        new FirstCmcOaSelection(Degree.NONE, false, false, false, "");

    FirstCmcOaSelection {
      degree = degree == null ? Degree.NONE : degree;
      extras = ComposerText.clean(extras);
    }

    boolean hasFinding() {
      return degree != Degree.NONE || edema || cysticChange || subluxation;
    }
  }

  record BoneSelection(
      Degree degree,
      boolean fracture,
      boolean edema,
      boolean cysticChange,
      BonePart part,
      String extras) {
    static final BoneSelection EMPTY =
        new BoneSelection(Degree.NONE, false, false, false, BonePart.NONE, "");

    BoneSelection {
      degree = degree == null ? Degree.NONE : degree;
      part = part == null ? BonePart.NONE : part;
      extras = ComposerText.clean(extras);
    }

    boolean hasFinding() {
      return degree != Degree.NONE || fracture || edema || cysticChange;
    }
  }

  record PhalanxSelection(PhalanxSegment segment, BoneSelection bone) {
    static final PhalanxSelection EMPTY =
        new PhalanxSelection(PhalanxSegment.NONE, BoneSelection.EMPTY);

    PhalanxSelection {
      segment = segment == null ? PhalanxSegment.NONE : segment;
      bone = bone == null ? BoneSelection.EMPTY : bone;
    }

    boolean hasFinding() {
      return bone.hasFinding();
    }
  }

  record TendonSelection(Degree tenosynovitis, boolean extensor, String extras) {
    static final TendonSelection EMPTY = new TendonSelection(Degree.NONE, false, "");

    TendonSelection {
      tenosynovitis = tenosynovitis == null ? Degree.NONE : tenosynovitis;
      extras = ComposerText.clean(extras);
    }

    boolean hasFinding() {
      return tenosynovitis != Degree.NONE;
    }
  }

  record JointSelection(JointLevel level, EffusionSize effusion, String extras) {
    static final JointSelection EMPTY =
        new JointSelection(JointLevel.NONE, EffusionSize.NONE, "");

    JointSelection {
      level = level == null ? JointLevel.NONE : level;
      effusion = effusion == null ? EffusionSize.NONE : effusion;
      extras = ComposerText.clean(extras);
    }

    boolean hasFinding() {
      return effusion != EffusionSize.NONE;
    }
  }

  record CystSelection(List<HandSide> sides, String size, String level) {
    static final CystSelection EMPTY = new CystSelection(List.of(), "", "");

    CystSelection {
      sides = sides == null ? List.of() : List.copyOf(sides);
      size = ComposerText.clean(size);
      level = ComposerText.clean(level);
    }

    boolean hasFinding() {
      return !sides.isEmpty() || !size.isEmpty() || !level.isEmpty();
    }
  }

  record Selection(
      boolean normal,
      LimitedExam limitedExam,
      FirstCmcOaSelection firstCmcOa,
      Map<Digit, BoneSelection> metacarpals,
      Map<Digit, PhalanxSelection> phalanges,
      Map<CarpalBone, BoneSelection> carpals,
      Map<Digit, TendonSelection> tendons,
      Map<Digit, JointSelection> joints,
      CystSelection cyst,
      List<HandSide> swelling,
      String swellingExtras,
      String freeText) {

    Selection {
      limitedExam = limitedExam == null ? LimitedExam.NONE : limitedExam;
      firstCmcOa = firstCmcOa == null ? FirstCmcOaSelection.EMPTY : firstCmcOa;
      metacarpals = copyFiltered(Digit.class, metacarpals, BoneSelection::hasFinding);
      phalanges = copyFiltered(Digit.class, phalanges, PhalanxSelection::hasFinding);
      carpals = copyFiltered(CarpalBone.class, carpals, BoneSelection::hasFinding);
      tendons = copyFiltered(Digit.class, tendons, TendonSelection::hasFinding);
      joints = copyFiltered(Digit.class, joints, JointSelection::hasFinding);
      cyst = cyst == null ? CystSelection.EMPTY : cyst;
      swelling = swelling == null ? List.of() : List.copyOf(swelling);
      swellingExtras = ComposerText.clean(swellingExtras);
      freeText = ComposerText.clean(freeText);
    }

    boolean hasStructuredPositiveFinding() {
      return limitedExam != LimitedExam.NONE
          || firstCmcOa.hasFinding()
          || !metacarpals.isEmpty()
          || !phalanges.isEmpty()
          || !carpals.isEmpty()
          || !tendons.isEmpty()
          || !joints.isEmpty()
          || cyst.hasFinding()
          || !swelling.isEmpty();
    }

    boolean hasFinding() {
      return normal || hasStructuredPositiveFinding() || !freeText.isEmpty();
    }

    private static <K extends Enum<K>, V> Map<K, V> copyFiltered(
        Class<K> keyType, Map<K, V> source, java.util.function.Predicate<V> active) {
      Map<K, V> copy = new EnumMap<>(keyType);
      if (source != null) {
        source.forEach(
            (key, value) -> {
              if (key != null && value != null && active.test(value)) {
                copy.put(key, value);
              }
            });
      }
      return Collections.unmodifiableMap(copy);
    }
  }
}

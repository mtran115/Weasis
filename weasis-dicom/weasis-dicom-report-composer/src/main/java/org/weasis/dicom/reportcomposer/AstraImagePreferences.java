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

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.weasis.dicom.reportcomposer.AiPacketGeometry.Plane;
import org.weasis.dicom.reportcomposer.AiPacketPlan.Series;
import org.weasis.dicom.reportcomposer.AstraEvidence.Target;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.SpineRegion;

/**
 * Presentation preferences only. Never sample a series or infer a finding or point from position.
 */
record AstraImagePreferences(Map<String, Plane> planes, List<String> centers) {
  private static final Pattern T2 = Pattern.compile("\\bT2(?:W|FS)?\\b");
  private static final Pattern OTHER =
      Pattern.compile("\\b(?:T1W?|T1FS|STIR|TIRM|FLAIR|GRE|T2STAR|DWI|ADC|SWI|PD|PDFS)\\b");

  static AstraImagePreferences from(AiPacketPlan plan) {
    return from(plan, Map.of());
  }

  static boolean t2(String description) {
    return T2.matcher(description).find() && !OTHER.matcher(description).find();
  }

  static AstraImagePreferences from(
      AiPacketPlan plan, Map<AstraImageHistory.Protocol, String> history) {
    var exam = plan.study().template();
    var planes = new LinkedHashMap<String, Plane>();
    var centers = new ArrayList<String>();
    var adjacent = new ArrayList<String>();
    var typical = new ArrayList<String>();
    boolean spine = SpineRegion.fromExam(exam).isPresent();
    for (var series : plan.series()) {
      if (spine || exam == ExamTemplate.SHOULDER || exam == ExamTemplate.KNEE)
        planes.put(series.id(), series.plane());
      if (!spine || !regularSagittalT2(series)) continue;
      int n = series.slices().size();
      // Compare instance numbers only inside the geometry-derived window.
      String preferred =
          history.getOrDefault(
              new AstraImageHistory.Protocol(series.seriesNumber(), n),
              exam == ExamTemplate.LUMBAR_SPINE && n == 12 ? "7" : "");
      // The historical series/image pairs only break ties between geometric centers.
      var frequent =
          switch (exam) {
            case CERVICAL_SPINE -> Set.of("3/9/5", "6/9/5", "2/15/8", "301/13/7");
            case LUMBAR_SPINE -> Set.of("6/11/6");
            case THORACIC_SPINE -> Set.of("6/13/7");
            default -> Set.<String>of();
          };
      for (var slice : series.slices()) {
        int distance = Math.abs(2 * slice.number() - n - 1);
        if (distance > 2) continue;
        boolean vote = !preferred.isEmpty() && preferred.equals(slice.reference().instanceNumber());
        if (vote) typical.add(0, slice.id());
        else if (distance == 0
            && frequent.contains(
                series.seriesNumber() + "/" + n + "/" + slice.reference().instanceNumber()))
          typical.add(slice.id());
        else if (distance <= 1) centers.add(slice.id());
        else adjacent.add(slice.id());
      }
    }
    centers.addAll(0, typical);
    centers.addAll(adjacent);
    return new AstraImagePreferences(Map.copyOf(planes), List.copyOf(centers));
  }

  private static boolean regularSagittalT2(Series s) {
    int n = s.slices().size();
    if (s.plane() != Plane.SAGITTAL || n < 5 || !t2(s.description())) return false;
    var first = s.slices().getFirst().reference();
    var base = first.geometry();
    if (first.seriesInstanceUid().isBlank()
        || base.frameOfReferenceUid().isBlank()
        || Math.abs(LumbarLevelMap.normal(base)[0]) < .9) return false;
    double prev = 0, step = 0;
    Set<String> frames = new HashSet<>();
    for (var slice : s.slices()) {
      var ref = slice.reference();
      var g = ref.geometry();
      if (ref.seriesSize() != n
          || !ref.seriesInstanceUid().equals(first.seriesInstanceUid())
          || ref.sopInstanceUid().isBlank()
          || ref.sourceFrameIndex() == null
          || !frames.add(ref.sopInstanceUid() + "/" + ref.sourceFrameIndex())
          || !base.frameOfReferenceUid().equals(g.frameOfReferenceUid())
          || g.rows() != base.rows()
          || g.columns() != base.columns()
          || !g.pixelSpacing().equals(base.pixelSpacing())) return false;
      for (int j = 0; j < 6; j++)
        if (Math.abs(base.imageOrientationPatient().get(j) - g.imageOrientationPatient().get(j))
            > .001) return false;
      double pos = AiPacketGeometry.stackKey(g, Plane.SAGITTAL);
      if (slice.number() == 2) step = pos - prev;
      if (slice.number() > 1 && (step <= .01 || Math.abs(pos - prev - step) > .1 * step))
        return false;
      prev = pos;
    }
    return true;
  }

  String hint(ExamTemplate exam) {
    String choice =
        switch (exam) {
          case SHOULDER -> "Favor coronal views, especially for the second image.";
          case KNEE ->
              "Consider a sagittal first view and a complementary sagittal or coronal view.";
          case CERVICAL_SPINE, LUMBAR_SPINE, THORACIC_SPINE ->
              centers.isEmpty()
                  ? ""
                  : "For an overview compare sagittal T2 candidates "
                      + String.join(", ", centers)
                      + " with neighboring slices. Verify actual midline anatomy and image quality. "
                      + "Stack center alone does not establish midline. "
                      + switch (exam) {
                        case LUMBAR_SPINE ->
                            "Consider flanking sagittal views if each illustrates additional evidence.";
                        case CERVICAL_SPINE ->
                            "Consider an axial view at the pertinent level next.";
                        default -> "A single informative overview can suffice.";
                      };
          default -> "";
        };
    return choice.isEmpty()
        ? ""
        : "\nKey image preferences after full review only. "
            + choice
            + " Prioritize evidence over preferences. Never infer a finding or arrow from a preference.";
  }

  static AstraImagePreferences read(JsonNode manifest) {
    var node = manifest.path("key_image_preferences");
    Map<String, Plane> planes = new LinkedHashMap<>();
    for (var e : node.path("planes").properties()) {
      for (Plane p : Plane.values())
        if (p.name().equals(e.getValue().asText())) planes.put(e.getKey(), p);
    }
    List<String> centers = new ArrayList<>();
    for (var id : node.path("centers"))
      if (planes.get(seriesOf(id.asText())) == Plane.SAGITTAL) centers.add(id.asText());
    return new AstraImagePreferences(planes, centers);
  }

  private static String seriesOf(String id) {
    int dash = id.indexOf('-');
    return dash < 0 ? "" : id.substring(0, dash);
  }

  // Use only bound, cited frames, even for a local overview without an Astra point.
  List<Target> rank(
      ExamTemplate exam, JsonNode answer, Map<String, AstraEvidence.Binding> bindings) {
    List<Target> remaining = new ArrayList<>(AstraEvidence.candidates(answer, bindings));
    if (remaining.size() < 4 && remaining.stream().noneMatch(t -> centers.contains(t.id()))) {
      overview:
      for (String id : centers) {
        if (!bindings.containsKey(id)) continue;
        int index = 0;
        for (var f : answer.path("findings")) {
          if (!"also_check".equals(f.path("review_group").asText())
              && f.path("image_ids").valueStream().anyMatch(i -> id.equals(i.asText().strip()))) {
            remaining.add(
                new Target(index, id, "Local sagittal T2 overview · verify midline", null));
            break overview;
          }
          index++;
        }
      }
    }
    List<Target> chosen = new ArrayList<>();
    Set<Integer> findings = new HashSet<>();
    while (!remaining.isEmpty() && chosen.size() < 4) {
      var next =
          remaining.stream()
              .max(
                  Comparator.comparing((Target t) -> !findings.contains(t.finding()))
                      .thenComparingInt(t -> priority(exam, t, chosen)))
              .orElseThrow();
      chosen.add(next);
      findings.add(next.finding());
      remaining.remove(next);
    }
    return List.copyOf(chosen);
  }

  private int priority(ExamTemplate exam, Target t, List<Target> chosen) {
    var plane = planes.get(seriesOf(t.id()));
    if (plane == null) return 0;
    if (chosen.isEmpty()) {
      int index = centers.indexOf(t.id());
      if (index >= 0) return 1000 - index;
    }
    return switch (exam) {
      case CERVICAL_SPINE -> chosen.size() == 1 && plane == Plane.AXIAL ? 1 : 0;
      case LUMBAR_SPINE -> {
        if (chosen.isEmpty() || plane != Plane.SAGITTAL) yield 0;
        var first = chosen.getFirst().id();
        if (chosen.size() == 2
            && centers.contains(first)
            && seriesOf(first).equals(seriesOf(t.id()))
            && seriesOf(first).equals(seriesOf(chosen.get(1).id()))
            && Integer.signum(t.id().compareTo(first))
                != Integer.signum(chosen.get(1).id().compareTo(first))) yield 2;
        yield chosen.size() < 3 ? 1 : 0;
      }
      case SHOULDER -> chosen.size() < 2 && plane == Plane.CORONAL ? 1 : 0;
      case KNEE -> chosen.isEmpty() && plane == Plane.SAGITTAL ? 1 : 0;
      default -> 0;
    };
  }
}

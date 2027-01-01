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
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.Point;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Private, local bindings. No DICOM identifiers or file paths enter the shareable packet. */
final class AstraEvidence {
  private static final ObjectMapper JSON = new ObjectMapper();

  private AstraEvidence() {}

  record Binding(String identity, String geometry, String png) {
    boolean matches(String studyKey, String id, ImageReference ref) {
      return valid(ref)
          && identity.equals(identityOf(studyKey, id, ref))
          && geometry.equals(geometryOf(identity, ref));
    }

    boolean verifies(byte[] bytes) {
      return png.equals(digest(bytes));
    }
  }

  private static boolean valid(ImageReference ref) {
    var g = ref.geometry();
    return !ref.seriesInstanceUid().isBlank()
        && !ref.sopInstanceUid().isBlank()
        && ref.sourceFrameIndex() != null
        && g.rows() > 1
        && g.columns() > 1
        && LumbarLevelMap.validGeometry(g);
  }

  private static String identityOf(String study, String id, ImageReference ref) {
    return identityOf(
        study, id, ref.seriesInstanceUid(), ref.sopInstanceUid(), ref.sourceFrameIndex());
  }

  static String identityOf(String study, String id, String series, String instance, int frame) {
    return AiReports.hash(String.join("\n", study, id, series, instance, Integer.toString(frame)));
  }

  private static String geometryOf(String identity, ImageReference ref) {
    var g = ref.geometry();
    return AiReports.hash(
        identity
            + "\n"
            + g.rows()
            + "x"
            + g.columns()
            + "\n"
            + g.imageOrientationPatient()
            + "\n"
            + g.imagePositionPatient()
            + "\n"
            + g.pixelSpacing()
            + "\n"
            + g.frameOfReferenceUid());
  }

  static Binding bind(String study, String id, ImageReference ref, byte[] png) {
    if (study.isBlank() || !valid(ref)) return null;
    String identity = identityOf(study, id, ref);
    return new Binding(identity, geometryOf(identity, ref), digest(png));
  }

  static String digest(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static Path file(Path packet) {
    return packet.resolveSibling("." + packet.getFileName() + ".frames.json");
  }

  static String readMap(Path packet) {
    try {
      return Files.readString(file(packet));
    } catch (IOException unavailable) {
      return "";
    }
  }

  static void save(AstraStudy study, String answer) {
    if (study.bindings().isEmpty()) return;
    try {
      JSON.writeValue(
          file(study.directory()).toFile(),
          Map.of(
              "inventory",
              study.inventory(),
              "manifest",
              study.manifestHash(),
              "answer",
              AiReports.hash(answer),
              "frames",
              study.bindings()));
    } catch (IOException unavailable) {
      // A local navigation failure must not lose a completed read or prompt another paid request.
    }
  }

  static Map<String, Binding> load(String savedMap, String manifest, String answer) {
    try {
      JsonNode map = JSON.readTree(savedMap);
      if (map == null
          || !AiReports.hash(manifest).equals(map.path("manifest").asText())
          || !AiReports.hash(answer).equals(map.path("answer").asText())) return Map.of();
      Map<String, Binding> result = new LinkedHashMap<>();
      for (var field : map.path("frames").properties()) {
        var value = field.getValue();
        String identity = value.path("identity").asText();
        String geometry = value.path("geometry").asText();
        String png = value.path("png").asText();
        if (identity.matches("[0-9a-f]{64}")
            && geometry.matches("[0-9a-f]{64}")
            && png.matches("[0-9a-f]{64}")) {
          result.put(field.getKey(), new Binding(identity, geometry, png));
        }
      }
      return Map.copyOf(result);
    } catch (IOException unavailable) {
      return Map.of();
    }
  }

  record Tip(double x, double y) {}

  record Target(int finding, String id, String reason, Tip tip) {
    Target(int finding, String id, String reason, double x, double y) {
      this(finding, id, reason, new Tip(x, y));
    }

    boolean localized() {
      return tip != null;
    }

    SourceArrowPlacement source(ImageGeometry g) {
      double col = tip.x() * (g.columns() - 1);
      double row = tip.y() * (g.rows() - 1);
      Point tail =
          ArrowAnnotationDialog.automaticTailFor(
              new Point((int) Math.round(col), (int) Math.round(row)), g.columns(), g.rows());
      return new SourceArrowPlacement(tail.x, tail.y, col, row, true);
    }
  }

  static List<Target> targets(JsonNode answer, Map<String, Binding> bindings) {
    return new AstraImagePreferences(Map.of(), List.of())
        .rank(MriFindingCatalog.ExamTemplate.GENERAL, answer, bindings);
  }

  static List<Target> candidates(JsonNode answer, Map<String, Binding> bindings) {
    if (!answer.path("key_images").isArray()) return List.of();
    Set<String> images = new HashSet<>();
    List<Target> chosen = new ArrayList<>();

    for (var node : answer.path("key_images")) {
      var number = node.path("finding_number");
      if (!number.isIntegralNumber() || !number.canConvertToInt() || number.intValue() < 1)
        continue;
      int index = number.intValue() - 1;
      String id = node.path("image_id").asText("");
      String reason = node.path("reason").asText("").strip();
      if (!bindings.containsKey(id)
          || reason.isBlank()
          || !coordinate(node.path("x"))
          || !coordinate(node.path("y"))) continue;
      var citations = answer.path("findings").path(index).path("image_ids");
      if (!citations.isArray()
          || citations.valueStream().noneMatch(c -> id.equals(c.asText().strip()))
          || !images.add(id)) continue;
      var target =
          new Target(index, id, reason, node.get("x").doubleValue(), node.get("y").doubleValue());
      chosen.add(target);
    }
    return List.copyOf(chosen);
  }

  private static boolean coordinate(JsonNode value) {
    return value.isNumber() && value.doubleValue() >= 0 && value.doubleValue() <= 1;
  }
}

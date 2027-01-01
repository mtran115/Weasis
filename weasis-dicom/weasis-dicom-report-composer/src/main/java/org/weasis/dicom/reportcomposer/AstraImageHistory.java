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

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.weasis.core.api.gui.util.AppProperties;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.SpineRegion;

/** Count the actual first exported image, including replacements. Only tie-break central views. */
final class AstraImageHistory {
  private static final ObjectMapper JSON = new ObjectMapper();
  private final Path path;

  AstraImageHistory() {
    this(AppProperties.WEASIS_PATH.resolve("data/report-composer/overview-history.jsonl"));
  }

  AstraImageHistory(Path path) {
    this.path = path.toAbsolutePath().normalize();
  }

  record Protocol(String series, int size) {}

  private record Vote(String study, ExamTemplate exam, Protocol protocol, String instance) {}

  synchronized void record(ExamTemplate exam, ReportPacket packet) {
    if (exam == null
        || SpineRegion.fromExam(exam).isEmpty()
        || packet.context().studyInstanceUid().isBlank()) return;
    ImageReference ref =
        packet.keyImages().isEmpty() ? null : packet.keyImages().getFirst().reference();
    record(exam, packet.context().studyInstanceUid(), ref);
  }

  synchronized void record(ExamTemplate exam, String study, ImageReference ref) {
    boolean valid =
        ref != null
            && ref.seriesNumber().matches("[0-9]{1,9}(-[0-9]{1,4})?")
            && ref.instanceNumber().matches("[0-9]{1,9}")
            && ref.seriesSize() >= 5
            && Math.abs(2L * ref.displayIndex() - ref.seriesSize() - 1) <= 2
            && AiPacketGeometry.plane(ref.geometry()).orElse(null)
                == AiPacketGeometry.Plane.SAGITTAL
            && AstraImagePreferences.t2(
                ref.seriesDescription()
                    .toUpperCase(Locale.ROOT)
                    .replace("T2*", "T2STAR")
                    .replaceAll("[^A-Z0-9]+", " "));
    var vote =
        new Vote(
            AiReports.hash(study),
            exam,
            valid ? new Protocol(ref.seriesNumber(), ref.seriesSize()) : null,
            valid ? ref.instanceNumber() : "");
    try {
      Files.createDirectories(path.getParent());
      Files.writeString(
          path,
          JSON.writeValueAsString(vote) + "\n",
          StandardOpenOption.CREATE,
          StandardOpenOption.APPEND);
    } catch (IOException ignored) {
      // Optional preference history must never block an export.
    }
  }

  synchronized Map<Protocol, String> preferences(ExamTemplate exam, String currentStudy) {
    if (SpineRegion.fromExam(exam).isEmpty()) return Map.of();
    var latest = new HashMap<String, Vote>();
    String exclude = AiReports.hash(currentStudy);
    try (var reader = Files.newBufferedReader(path)) {
      for (String line; (line = reader.readLine()) != null; ) {
        try {
          Vote vote = JSON.readValue(line, Vote.class);
          if (vote != null && vote.study() != null && !exclude.equals(vote.study()))
            latest.put(vote.study(), vote);
        } catch (IOException ignored) {
          // Ignore a truncated local line.
        }
      }
    } catch (IOException unavailable) {
      return Map.of();
    }
    Map<Protocol, Map<String, Integer>> counts = new HashMap<>();
    for (Vote v : latest.values()) {
      if (v.exam() == exam && v.protocol() != null && v.instance() != null)
        counts
            .computeIfAbsent(v.protocol(), p -> new HashMap<>())
            .merge(v.instance(), 1, Integer::sum);
    }
    var preferred = new HashMap<Protocol, String>();
    counts.forEach(
        (protocol, votes) -> {
          int total = votes.values().stream().mapToInt(Integer::intValue).sum();
          votes.forEach(
              (instance, count) -> {
                if (count >= 5 && count >= 2 * (total - count)) preferred.put(protocol, instance);
              });
        });
    return Map.copyOf(preferred);
  }
}

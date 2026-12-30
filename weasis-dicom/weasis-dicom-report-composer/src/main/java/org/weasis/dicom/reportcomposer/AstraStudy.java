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
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import org.dcm4che3.data.UID;
import org.weasis.dicom.reportcomposer.AiPacketPlan.SourceSeries;

/** One snapshot of the loaded MR stacks. Only these reviewed bytes can go on the wire. */
record AstraStudy(
    Path directory,
    String overview,
    List<String> exclusions,
    List<Frame> frames,
    long estimatedTokens) {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Set<String> SEQUENCES =
      Set.of(
          "T1", "T1W", "T2", "T2W", "PD", "STIR", "TIRM", "FS", "FATSAT", "DIXON", "FLAIR", "GRE",
          "TSE", "FSE", "DWI", "ADC", "SWI", "T2STAR", "SPAIR", "SPIR", "T1FS", "T2FS", "PDFS");

  record Frame(String id, String label, String source, byte[] png) {}

  static boolean mrStorage(String uid) {
    return UID.MRImageStorage.equals(uid)
        || UID.EnhancedMRImageStorage.equals(uid)
        || UID.LegacyConvertedEnhancedMRImageStorage.equals(uid);
  }

  static AstraStudy prepare(AiPacketSources.Collected study, Path root, Clock clock)
      throws IOException {
    List<String> excluded = new ArrayList<>();
    List<SourceSeries> accepted = new ArrayList<>();
    for (SourceSeries source : study.series()) {
      Optional<String> reason =
          mrStorage(source.sopClassUid())
              ? AiPacketPlan.exclusionReason(source)
              : Optional.of("not MR image storage");
      String number =
          source.seriesNumber().matches("[0-9]{1,9}(-[0-9]{1,4})?") ? source.seriesNumber() : "?";
      if (reason.isPresent()) {
        excluded.add("Series " + number + " (" + source.slices().size() + ") — " + reason.get());
        continue;
      }
      // Preserve known sequence tokens and numeric acquisition parameters, never raw free text.
      String sequence =
          Arrays.stream(source.description().toUpperCase(Locale.ROOT).split("[^A-Z0-9]+"))
              .filter(SEQUENCES::contains)
              .distinct()
              .collect(Collectors.joining(" "));
      accepted.add(
          new SourceSeries(
              number,
              sequence,
              source.sopClassUid(),
              source.imageType(),
              source.burnedInAnnotation(),
              source.parameters(),
              source.slices()));
    }
    if (accepted.isEmpty()) {
      throw new IOException("No eligible MRI series. " + String.join("\n", excluded));
    }
    AiPacketPlan plan = AiPacketPlan.build(study.study(), accepted, Optional.empty());
    int count = plan.series().stream().mapToInt(s -> s.slices().size()).sum();
    if (count > AiProvider.OPENAI.maxImages()) {
      throw new IOException("Too many images for one request. No slices were sampled.");
    }
    String overview =
        study.study().template()
            + " • "
            + count
            + " native matrix PNGs, per-slice windowing. "
            + excluded.size()
            + " loaded series excluded.\n"
            + plan.series().stream()
                .map(AiPacketPlan.Series::summary)
                .collect(Collectors.joining("\n"));
    Path partial = AiPacketExporter.startPacket(root, clock);
    try {
      List<Frame> frames = new ArrayList<>();
      long bytes = 0;
      long tokens = 0;
      for (var series : plan.series()) {
        for (var slice : series.slices()) {
          Frame frame = render(series, slice);
          bytes += 4L * ((frame.png().length + 2) / 3);
          if (bytes > AiProvider.OPENAI.maxImageBytes()) {
            throw new IOException("Packet exceeds the image budget. No slices were sampled.");
          }
          var geometry = slice.reference().geometry();
          tokens += AiPacketExporter.imageTokens(geometry.columns(), geometry.rows());
          Files.write(partial.resolve("images/" + frame.id() + ".png"), frame.png());
          frames.add(frame);
        }
      }
      var request = AstraRead.request(overview, frames, false);
      tokens += JSON.writeValueAsBytes(request).length / 4;
      var writer = JSON.writerWithDefaultPrettyPrinter();
      writer.writeValue(partial.resolve("request.json").toFile(), request);
      writer.writeValue(
          partial.resolve("manifest.json").toFile(),
          Map.of(
              "overview",
              overview,
              "excluded_series",
              excluded,
              "estimated_input_tokens",
              tokens,
              "images",
              frames.stream().map(f -> Map.of("id", f.id(), "source", f.source())).toList()));
      return new AstraStudy(
          AiPacketExporter.finishPacket(partial),
          overview,
          List.copyOf(excluded),
          List.copyOf(frames),
          tokens);
    } catch (IOException | RuntimeException e) {
      AiPacketExporter.deleteRecursively(partial);
      throw e;
    }
  }

  private static Frame render(AiPacketPlan.Series series, AiPacketPlan.Slice slice)
      throws IOException {
    BufferedImage image;
    try {
      image = slice.renderer().get();
    } catch (RuntimeException e) {
      throw new IOException(
          slice.id()
              + " failed the image safety check or could not be rendered. No packet prepared.",
          e);
    }
    ImageReference ref = slice.reference();
    if (image == null
        || image.getWidth() != ref.geometry().columns()
        || image.getHeight() != ref.geometry().rows()) {
      throw new IOException(slice.id() + " does not match the acquired matrix.");
    }
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    if (!ImageIO.write(image, "png", buffer)) {
      throw new IOException("PNG encoder unavailable.");
    }
    String source =
        "series "
            + series.seriesNumber()
            + ", image "
            + number(ref.instanceNumber())
            + (ref.sourceFrameIndex() == null ? "" : ", frame " + (1 + ref.sourceFrameIndex()));
    return new Frame(slice.id(), slice.label(), source, buffer.toByteArray());
  }

  private static String number(String value) {
    return value != null && value.matches("[0-9]{1,9}") ? value : "?";
  }
}

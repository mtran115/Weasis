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
import java.util.LinkedHashMap;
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
    long estimatedTokens,
    String manifestHash,
    Map<String, AstraEvidence.Binding> bindings,
    AstraRead.Mode mode,
    String inventory,
    String fingerprint) {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Set<String> SEQUENCES =
      Set.of(
          "T1", "T1W", "T2", "T2W", "PD", "STIR", "TIRM", "FS", "FATSAT", "DIXON", "FLAIR", "GRE",
          "TSE", "FSE", "DWI", "ADC", "SWI", "T2STAR", "SPAIR", "SPIR", "T1FS", "T2FS", "PDFS");

  record Frame(String id, String label, String source, byte[] png) {}

  /** Only controlled messages may be displayed in a multi-study dialog. */
  static final class PreparationIssue extends IOException {
    PreparationIssue(String message) {
      super(message);
    }
  }

  static boolean mrStorage(String uid) {
    return UID.MRImageStorage.equals(uid)
        || UID.EnhancedMRImageStorage.equals(uid)
        || UID.LegacyConvertedEnhancedMRImageStorage.equals(uid);
  }

  static AstraStudy prepare(
      AiPacketSources.Collected study, Path root, Clock clock, String studyKey) throws IOException {
    return prepare(study, root, clock, studyKey, AstraRead.Mode.STANDARD);
  }

  static AstraStudy prepare(
      AiPacketSources.Collected study, Path root, Clock clock, String studyKey, AstraRead.Mode mode)
      throws IOException {
    return prepare(study, root, clock, studyKey, mode, Map.of());
  }

  static AstraStudy prepare(
      AiPacketSources.Collected study,
      Path root,
      Clock clock,
      String studyKey,
      AstraRead.Mode mode,
      Map<AstraImageHistory.Protocol, String> history)
      throws IOException {
    Path partial = AiPacketExporter.startPacket(root, clock);
    try {
      return build(study, partial, studyKey, mode, true, history);
    } catch (IOException | RuntimeException failure) {
      AiPacketExporter.deleteRecursively(partial);
      throw failure;
    }
  }

  // Include excluded series too. Display order, local filenames and viewer settings can change.
  static String inventory(AiPacketSources.Collected study) {
    var series =
        study.series().stream()
            .map(
                s -> {
                  var frames =
                      s.slices().stream()
                          .map(
                              slice -> {
                                var r = slice.reference();
                                return String.join(
                                    "|",
                                    r.seriesInstanceUid(),
                                    r.sopInstanceUid(),
                                    String.valueOf(r.sourceFrameIndex()),
                                    r.geometry().toString());
                              })
                          .sorted()
                          .collect(Collectors.joining("\n"));
                  return AiReports.hash(
                      s.seriesNumber()
                          + "\n"
                          + s.sopClassUid()
                          + "\n"
                          + s.description()
                          + "\n"
                          + s.imageType()
                          + "\n"
                          + s.burnedInAnnotation()
                          + "\n"
                          + s.parameters()
                          + "\n"
                          + frames);
                })
            .sorted()
            .collect(Collectors.joining("\n"));
    return AiReports.hash(study.study().template().name() + "\n" + series);
  }

  // Retain only a small approval while waiting. Re-render from this study and compare every byte
  // with the reviewed snapshot before dispatch. Never reconstruct a request from editable JSON.
  record Approval(
      Path directory,
      String studyKey,
      AstraRead.Mode mode,
      String exam,
      String inventory,
      String fingerprint,
      String manifestHash,
      long estimatedTokens) {
    AstraStudy recheck(AiPacketSources.Collected loaded) throws IOException {
      if (loaded == null || !inventory.equals(AstraStudy.inventory(loaded)))
        throw new IOException("Study changed.");
      var current = build(loaded, directory, studyKey, mode, false, Map.of());
      if (!manifestHash.equals(current.manifestHash())
          || !fingerprint.equals(current.fingerprint()))
        throw new IOException("Reviewed packet changed.");
      return current;
    }
  }

  Approval approval(String studyKey) {
    return new Approval(
        directory,
        studyKey,
        mode,
        overview.split(" • ", 2)[0],
        inventory,
        fingerprint,
        manifestHash,
        estimatedTokens);
  }

  private static AstraStudy build(
      AiPacketSources.Collected study,
      Path partial,
      String studyKey,
      AstraRead.Mode mode,
      boolean write,
      Map<AstraImageHistory.Protocol, String> history)
      throws IOException {
    Map<String, AstraEvidence.Binding> bindings = new LinkedHashMap<>();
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
          Arrays.stream(
                  source
                      .description()
                      .toUpperCase(Locale.ROOT)
                      .replace("T2*", "T2STAR")
                      .split("[^A-Z0-9]+"))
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
      throw new PreparationIssue("No eligible MRI series. " + String.join("\n", excluded));
    }
    AiPacketPlan plan = AiPacketPlan.build(study.study(), accepted, Optional.empty());
    int count = plan.series().stream().mapToInt(s -> s.slices().size()).sum();
    if (count > AiProvider.OPENAI.maxImages()) {
      throw new PreparationIssue("Too many images for one request. No slices were sampled.");
    }
    var preferences = AstraImagePreferences.from(plan);
    String overview =
        study.study().template()
            + " • "
            + count
            + " native matrix PNGs, per-slice windowing. "
            + excluded.size()
            + " loaded series excluded.\n"
            + plan.series().stream()
                .map(AiPacketPlan.Series::summary)
                .collect(Collectors.joining("\n"))
            + preferences.hint(study.study().template());
    String inventory = inventory(study);
    List<String> pixels = new ArrayList<>();
    List<Frame> frames = new ArrayList<>();
    long bytes = 0;
    long tokens = 0;
    for (var series : plan.series()) {
      for (var slice : series.slices()) {
        Frame frame = render(series, slice);
        bytes += 4L * ((frame.png().length + 2) / 3);
        if (bytes > AiProvider.OPENAI.maxImageBytes()) {
          throw new PreparationIssue("Packet exceeds the image budget. No slices were sampled.");
        }
        var geometry = slice.reference().geometry();
        tokens += AiPacketExporter.imageTokens(geometry.columns(), geometry.rows());
        var destination = partial.resolve("images/" + frame.id() + ".png");
        if (write) Files.write(destination, frame.png());
        else if (!Arrays.equals(Files.readAllBytes(destination), frame.png()))
          throw new IOException("Saved or source pixels changed.");
        pixels.add(AstraEvidence.digest(frame.png()));
        frames.add(frame);
        var binding = AstraEvidence.bind(studyKey, frame.id(), slice.reference(), frame.png());
        if (binding != null) bindings.put(frame.id(), binding);
      }
    }
    var request = AstraRead.request(overview, frames, false, mode);
    tokens += JSON.writeValueAsBytes(request).length / 4;
    var writer = JSON.writerWithDefaultPrettyPrinter();
    var requestFile = partial.resolve("request.json");
    if (write) {
      writer.writeValue(requestFile.toFile(), request);
      writer.writeValue(
          partial.resolve("manifest.json").toFile(),
          Map.of(
              "overview",
              overview,
              "key_image_preferences",
              // Freeze local ordering at preview. History never changes a paid request.
              history.isEmpty() ? preferences : AstraImagePreferences.from(plan, history),
              "read_mode",
              mode.name(),
              "excluded_series",
              excluded,
              "estimated_input_tokens",
              tokens,
              "images",
              frames.stream().map(f -> Map.of("id", f.id(), "source", f.source())).toList()));
    } else if (!JSON.readTree(requestFile.toFile())
        .equals(JSON.readTree(JSON.writeValueAsBytes(request)))) {
      throw new IOException("Request changed.");
    }
    // Canonical keys make matching repeat requests stable across JVM restarts. Image order matters.
    String canonical =
        JSON.writer()
            .with(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .writeValueAsString(JSON.convertValue(request, Map.class));
    String fingerprint =
        AiReports.hash(
            studyKey + "\n" + inventory + "\n" + canonical + "\n" + String.join("\n", pixels));
    String manifestHash = AiReports.hash(Files.readString(partial.resolve("manifest.json")));
    return new AstraStudy(
        write ? AiPacketExporter.finishPacket(partial) : partial,
        overview,
        List.copyOf(excluded),
        List.copyOf(frames),
        tokens,
        manifestHash,
        Map.copyOf(bindings),
        mode,
        inventory,
        fingerprint);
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
      throw new PreparationIssue(slice.id() + " does not match the acquired matrix.");
    }
    String source =
        "series "
            + series.seriesNumber()
            + ", image "
            + number(ref.instanceNumber())
            + (ref.sourceFrameIndex() == null ? "" : ", frame " + (1 + ref.sourceFrameIndex()));
    return new Frame(slice.id(), slice.label(), source, png(image));
  }

  static byte[] png(BufferedImage image) throws IOException {
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    if (!ImageIO.write(image, "png", buffer)) throw new IOException("PNG encoder unavailable.");
    return buffer.toByteArray();
  }

  private static String number(String value) {
    return value != null && value.matches("[0-9]{1,9}") ? value : "?";
  }
}

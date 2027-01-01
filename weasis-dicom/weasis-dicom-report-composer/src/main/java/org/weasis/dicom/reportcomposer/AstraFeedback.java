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
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import javax.swing.SwingUtilities;
import org.weasis.dicom.reportcomposer.AstraReview.Decision;
import org.weasis.dicom.reportcomposer.AstraReview.Item;
import org.weasis.dicom.reportcomposer.AstraReview.Proposal;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

/** Latest local decisions per saved read. Only pending wording pairs contain free text. */
final class AstraFeedback {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final ExecutorService IO =
      Executors.newSingleThreadExecutor(
          Thread.ofPlatform().daemon().name("composer-feedback").factory());
  private static final Pattern IMAGE =
      Pattern.compile(
          "series ([0-9]{1,9}(?:-[0-9]{1,4})?), image ([0-9]{1,9}|\\?)(?:, frame ([0-9]{1,9}))?");
  private final Path folder;
  private final AstraMappings mappings;
  private final Clock clock;
  private long lastCleanup;

  AstraFeedback(Path folder, AstraMappings mappings) {
    this(folder, mappings, Clock.systemUTC());
  }

  AstraFeedback(Path folder, AstraMappings mappings, Clock clock) {
    this.folder = folder;
    this.mappings = mappings;
    this.clock = clock;
  }

  enum Outcome {
    UNCHANGED,
    REWRITTEN,
    ORIGINAL,
    SEVERITY,
    REJECTED,
    DEFERRED
  }

  record Example(AstraMappings.Key key, String wording) {
    boolean accepts(String target) {
      return ComposerText.hasText(target)
          && !key.alsoCheck()
          && !target.strip().equals(AstraShorthand.original(key.location(), key.observation()));
    }
  }

  record Row(String confidence, boolean alsoCheck, String topic, Outcome outcome, Example example) {
    Row withoutText() {
      return new Row(confidence, alsoCheck, topic, outcome, null);
    }
  }

  record Image(
      String proposed,
      String selected,
      boolean replaced,
      AstraEvidence.Tip tip,
      List<ArrowPlacement> arrows) {
    String action() {
      if (selected.isEmpty()) return "Rejected";
      if (replaced) return "Replaced";
      if (tip == null) return arrows.isEmpty() ? "Overview" : "Arrow added";
      if (arrows.isEmpty()) return "Arrow removed";
      if (arrows.size() > 1) return "Multiple arrows";
      var a = arrows.getFirst();
      return Math.abs(a.tipX() - tip.x()) < 1e-6 && Math.abs(a.tipY() - tip.y()) < 1e-6
          ? "Tip kept"
          : "Tip moved";
    }
  }

  record Record(
      int schema,
      ExamTemplate exam,
      Map<Integer, Row> rows,
      Map<Integer, Image> images,
      Map<Integer, Long> expires) {}

  record Summary(List<Record> reads, Map<Example, Integer> candidates, int unreadable) {}

  private static Row row(Item item) {
    Outcome outcome =
        switch (item.decision()) {
          case REJECTED -> Outcome.REJECTED;
          case DEFERRED -> Outcome.DEFERRED;
          case ACCEPTED, APPLIED ->
              item.severityConfirmed()
                  ? Outcome.SEVERITY
                  : item.wording().strip().equals(item.suggestion().strip())
                      ? Outcome.UNCHANGED
                      : item.originalWording() ? Outcome.ORIGINAL : Outcome.REWRITTEN;
          case PENDING -> null;
        };
    if (outcome == null) return null;
    var source = item.source;
    String confidence =
        Set.of("high", "medium", "low").contains(source.confidence())
            ? source.confidence()
            : "unknown";
    Example example =
        outcome == Outcome.REWRITTEN
                && item.mappingKey() != null
                && item.savedMapping() == null
                && (item.semantic == null || !item.wording().equals(item.semantic.wording()))
                && !source.alsoCheck()
                && !item.wording().equals(item.withLevels)
                && !item.wording().strip().equals(source.original().strip())
            ? new Example(item.mappingKey(), item.wording().strip())
            : null;
    return new Row(
        confidence,
        source.alsoCheck(),
        AstraSemantic.feedbackTopic(source.detail()),
        outcome,
        example);
  }

  private static String view(AstraReview.Citation citation) {
    var matcher = IMAGE.matcher(citation.source());
    if (!matcher.matches()) return "unknown";
    return (citation.plane() == null ? "" : citation.plane().name() + " ")
        + matcher.group(1)
        + "/"
        + matcher.group(2)
        + (matcher.group(3) == null ? "" : " f" + matcher.group(3));
  }

  private static Image image(AstraReview read, Proposal p) {
    if (!p.skipped && !p.kept()) return null;
    var item = read.linkedItem(p, null);
    var original =
        item.source.citations().stream().filter(c -> c.proposal() == p).findFirst().orElseThrow();
    return new Image(
        view(original),
        p.skipped ? "" : view(p.citation(item)),
        p.replacement != null,
        p.target.tip(),
        p.arrows);
  }

  // Compute deltas on the EDT. Never write individual keystrokes, count a reopened read again,
  // or turn a prior approval into a new example when the mapping library changes.
  final class Session {
    private final AstraReview read;
    private final Path file;
    private final Runnable failure;

    private record Choice(Decision decision, String acceptedWording) {}

    private final Map<Integer, Choice> decisions = new HashMap<>();
    private final Map<Integer, Image> images = new HashMap<>();

    Session(AstraReview read, Runnable failure) {
      this.read = read;
      this.failure = failure;
      file = folder.resolve(AiReports.hash(read.version()) + ".json");
      snapshot(false);
    }

    void changed() {
      snapshot(true);
    }

    private void snapshot(boolean save) {
      var rowChanges = new HashMap<Integer, Row>();
      var imageChanges = new HashMap<Integer, Image>();
      for (int n = 0; n < read.items().size(); n++) {
        var item = read.items().get(n);
        // An accepted edit returns to pending before it can be accepted again. Applying it
        // or deleting an unrelated library entry must not revive a dismissed candidate.
        var decision = item.decision();
        var choice = new Choice(decision, decision == Decision.ACCEPTED ? item.wording() : "");
        if (!choice.equals(decisions.put(n, choice)) && decision != Decision.APPLIED)
          rowChanges.put(n, row(item));
      }
      for (int n = 0; n < read.proposals().size(); n++) {
        var p = read.proposals().get(n);
        if (p.applied) continue;
        var next = image(read, p);
        if (!java.util.Objects.equals(next, images.put(n, next))) imageChanges.put(n, next);
      }
      if (!save || rowChanges.isEmpty() && imageChanges.isEmpty()) return;
      var exam = read.exam();
      submit(
              () -> {
                var old =
                    Files.exists(file)
                        ? load(file)
                        : new Record(1, exam, new HashMap<>(), new HashMap<>(), new HashMap<>());
                if (old.exam() != exam) throw new IOException();
                rowChanges.forEach(
                    (index, value) -> {
                      old.expires.remove(index);
                      if (value == null) old.rows.remove(index);
                      else {
                        old.rows.put(index, value);
                        if (value.example != null)
                          old.expires.put(index, clock.millis() + Duration.ofDays(5).toMillis());
                      }
                    });
                imageChanges.forEach(
                    (index, value) -> {
                      if (value == null) old.images.remove(index);
                      else old.images.put(index, value);
                    });
                write(file, old);
                if (clock.millis() - lastCleanup > Duration.ofHours(24).toMillis()) {
                  scan(null);
                  lastCleanup = clock.millis();
                }
                return null;
              })
          .exceptionally(
              error -> {
                SwingUtilities.invokeLater(failure);
                return null;
              });
    }
  }

  private Record load(Path file) throws IOException {
    Record record = JSON.readValue(Files.readString(file), Record.class);
    if (record == null
        || record.schema != 1
        || record.exam == null
        || record.rows == null
        || record.images == null
        || record.expires == null) throw new IOException();
    for (var row : record.rows.values()) {
      if (row == null || row.outcome == null || row.topic == null || row.confidence == null)
        throw new IOException();
      if (row.example != null) {
        var key = row.example.key;
        if (key == null
            || key.exam() != record.exam
            || key.location() == null
            || !ComposerText.hasText(key.observation())
            || !ComposerText.hasText(key.confidence())
            || !ComposerText.hasText(row.example.wording)
            || row.outcome != Outcome.REWRITTEN) throw new IOException();
      }
    }
    for (var i : record.images.values())
      if (i == null
          || i.proposed == null
          || i.selected == null
          || i.arrows == null
          || i.arrows.contains(null)) throw new IOException();
    return record;
  }

  private void write(Path file, Record record) throws IOException {
    if (record.rows.isEmpty() && record.images.isEmpty()) {
      Files.deleteIfExists(file);
      return;
    }
    var temp = Files.createTempFile(folder, ".feedback-", ".tmp");
    try {
      JSON.writeValue(temp.toFile(), record);
      Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } finally {
      Files.deleteIfExists(temp);
    }
  }

  private List<Path> files() throws IOException {
    try (var stream = Files.list(folder)) {
      return stream.filter(p -> p.getFileName().toString().matches("[a-f0-9]{64}\\.json")).toList();
    }
  }

  // Drop candidate text after approval, dismissal or expiry. Keep only aggregate inputs.
  private Summary scan(Example dismiss) throws IOException {
    Set<AstraMappings.Key> mapped;
    try {
      mapped = mappings.read().keySet();
    } catch (IOException invalidLibrary) {
      // Keep examples available for dismissal. Explicit promotion rechecks the library.
      mapped = Set.of();
    }
    var reads = new ArrayList<Record>();
    var candidates = new LinkedHashMap<Example, Integer>();
    int unreadable = 0;
    for (var file : files()) {
      Record data;
      try {
        data = load(file);
      } catch (IOException | RuntimeException damaged) {
        unreadable++;
        continue;
      }
      boolean dirty = false;
      for (var entry : data.rows.entrySet()) {
        var example = entry.getValue().example;
        if (example == null) continue;
        if (example.equals(dismiss)
            || mapped.contains(example.key())
            || data.expires.getOrDefault(entry.getKey(), 0L) <= clock.millis()) {
          entry.setValue(entry.getValue().withoutText());
          data.expires.remove(entry.getKey());
          dirty = true;
        } else candidates.merge(example, 1, Integer::sum);
      }
      if (dirty) write(file, data);
      reads.add(data);
    }
    return new Summary(List.copyOf(reads), Map.copyOf(candidates), unreadable);
  }

  CompletableFuture<Summary> summary() {
    return submit(() -> scan(null));
  }

  CompletableFuture<Summary> resolve(Example example, String approved) {
    return submit(
        () -> {
          if (approved != null) {
            if (!scan(null).candidates.containsKey(example) || !example.accepts(approved))
              throw new IOException();
            // Existing mappings always win. Never silently replace a rule from this inbox.
            mappings.replace(example.key, null, approved);
          }
          return scan(example);
        });
  }

  CompletableFuture<Summary> clear() {
    return submit(
        () -> {
          for (var file : files()) Files.delete(file);
          return scan(null);
        });
  }

  private <T> CompletableFuture<T> submit(java.util.concurrent.Callable<T> action) {
    return CompletableFuture.supplyAsync(
        () -> {
          try {
            Files.createDirectories(folder);
            try (var channel =
                    FileChannel.open(
                        folder.resolve(".lock"),
                        StandardOpenOption.CREATE,
                        StandardOpenOption.WRITE);
                var lock = channel.tryLock()) {
              if (lock == null) throw new IOException();
              return action.call();
            }
          } catch (Exception failure) {
            throw new java.util.concurrent.CompletionException(
                new IOException("Local feedback unavailable."));
          }
        },
        IO);
  }
}

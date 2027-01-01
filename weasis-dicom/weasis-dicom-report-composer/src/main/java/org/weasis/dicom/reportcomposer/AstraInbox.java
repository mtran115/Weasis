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
import java.io.InterruptedIOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.weasis.dicom.reportcomposer.AstraInboxFiles.Image;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

/** One session, single worker. Rescanning catches atomic moves and missed filesystem events. */
final class AstraInbox {
  static final Duration QUIET = Duration.ofSeconds(30);

  enum State {
    WAITING("Waiting for files"),
    READY("Ready to import"),
    CONFLICT("Conflicting data"),
    INCOMPLETE("Missing files"),
    IMPORTED("Imported"),
    UPDATED("Updated study");
    final String label;

    State(String label) {
      this.label = label;
    }
  }

  record Study(
      String hash,
      String version,
      ExamTemplate exam,
      int series,
      long frames,
      State state,
      Instant modified) {
    boolean available() {
      return state == State.READY || state == State.UPDATED;
    }
  }

  record View(List<Study> studies, int waiting, int unreadable) {}

  record Import(Path folder, Path origin, Study study, Map<String, Integer> framesBySop) {}

  private record Stamp(long size, FileTime modified, Object key) {}

  private record Source(Stamp stamp, Instant since, List<Image> images, boolean failed) {}

  private record Member(Path path, Image image) {}

  private final Path root;
  private final boolean includeExisting;
  private Map<Path, Stamp> baseline;
  private Map<Path, Source> known = Map.of();
  private Map<String, Batch> batches = Map.of();
  private final Map<String, Map<String, String>> observed = new HashMap<>();
  private final Map<String, String> imported = new HashMap<>();

  private record Tree(Map<Path, Stamp> files, Set<Path> pending) {}

  AstraInbox(Path root, boolean includeExisting) {
    this.root = root.toAbsolutePath().normalize();
    this.includeExisting = includeExisting;
  }

  private Tree tree() throws IOException {
    if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
    Map<Path, Stamp> files = new TreeMap<>();
    Set<Path> pending = new HashSet<>();
    Files.walkFileTree(
        root,
        new SimpleFileVisitor<>() {
          @Override
          public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs)
              throws IOException {
            AstraInboxFiles.checkRunning();
            if (dir.equals(root)) return FileVisitResult.CONTINUE;
            String name = dir.getFileName().toString().toLowerCase(Locale.ROOT);
            if (AstraInboxFiles.unfinished(name)) {
              pending.add(dir);
              return FileVisitResult.SKIP_SUBTREE;
            }
            return name.startsWith(".")
                    || name.equals("r")
                    || name.equals("key_images")
                    || name.equals("__macosx")
                ? FileVisitResult.SKIP_SUBTREE
                : FileVisitResult.CONTINUE;
          }

          @Override
          public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
              throws IOException {
            AstraInboxFiles.checkRunning();
            if (attrs.isRegularFile()) {
              String name = file.getFileName().toString();
              if (AstraInboxFiles.unfinished(name)) pending.add(file);
              else if (AstraInboxFiles.candidate(name))
                files.put(file, new Stamp(attrs.size(), attrs.lastModifiedTime(), attrs.fileKey()));
            }
            return FileVisitResult.CONTINUE;
          }
        });
    return new Tree(files, pending);
  }

  void retryUnreadable() {
    known = new LinkedHashMap<>(known);
    known.values().removeIf(Source::failed);
  }

  View scan(Instant now) throws IOException {
    var tree = tree();
    var files = tree.files();
    if (baseline == null) baseline = includeExisting ? new HashMap<>() : new HashMap<>(files);
    baseline.entrySet().removeIf(e -> !e.getValue().equals(files.get(e.getKey())));
    files.keySet().removeAll(baseline.keySet());
    Map<Path, Source> next = new LinkedHashMap<>();
    int waiting = 0;
    int unreadable = 0;
    Set<Path> blocked = new HashSet<>();
    tree.pending().forEach(p -> blocked.add(scope(p.getParent())));
    for (var file : files.entrySet()) {
      Path path = file.getKey();
      var stamp = file.getValue();
      var source = known.get(path);
      if (source == null || !stamp.equals(source.stamp()))
        source = new Source(stamp, now, null, false);
      if (source.images() == null && !now.isBefore(source.since().plus(QUIET))) {
        try {
          source = new Source(stamp, source.since(), AstraInboxFiles.inspect(path), false);
        } catch (InterruptedIOException cancel) {
          throw cancel;
        } catch (IOException | RuntimeException badFile) {
          source = new Source(stamp, source.since(), List.of(), true);
        }
      }
      if (source.images() == null) waiting++;
      if (source.failed()) unreadable++;
      if (source.failed() || source.images() == null) blocked.add(scope(path.getParent()));
      next.put(path, source);
    }
    Map<String, Batch> grouped = new HashMap<>();
    for (var entry : next.entrySet()) {
      var source = entry.getValue();
      if (source.images() == null) continue;
      for (var image : source.images()) {
        var batch = grouped.computeIfAbsent(image.study(), Batch::new);
        batch.add(new Member(entry.getKey(), image), source.stamp().modified().toInstant());
      }
    }
    List<Study> rows = new ArrayList<>();
    for (var b : grouped.values()) {
      var history = observed.computeIfAbsent(b.hash, k -> new HashMap<>());
      for (var member : b.members.values()) {
        var image = member.image();
        var old = history.putIfAbsent(image.sop(), image.digest());
        if (old != null && !old.equals(image.digest())) b.conflict = true;
      }
      boolean held = b.folders.stream().anyMatch(folder -> blocked.contains(scope(folder)));
      rows.add(b.row(history.size(), held, imported.get(b.hash)));
    }
    rows.sort(Comparator.comparing(Study::modified).reversed().thenComparing(Study::hash));
    known = next;
    batches = grouped;
    return new View(List.copyOf(rows), waiting + tree.pending().size(), unreadable);
  }

  // Series in different subfolders of a delivery settle together. An unrelated download
  // in a different top-level folder must not interrupt an already verified study.
  private Path scope(Path folder) {
    return root.equals(folder) ? root : root.resolve(root.relativize(folder).getName(0));
  }

  private static final class Batch {
    final String hash;
    final Map<String, Member> members = new TreeMap<>();
    final Set<String> patients = new HashSet<>();
    final Set<ExamTemplate> exams = new HashSet<>();
    final Set<Path> folders = new HashSet<>();
    Instant modified = Instant.MIN;
    boolean conflict;

    Batch(String hash) {
      this.hash = hash;
    }

    void add(Member member, Instant time) {
      var m = member.image();
      var prior = members.putIfAbsent(m.sop(), member);
      if (prior != null && !prior.image().equals(m)) conflict = true;
      if (!m.patient().isEmpty()) patients.add(m.patient());
      if (m.exam() != ExamTemplate.GENERAL) exams.add(m.exam());
      folders.add(member.path().getParent());
      if (time.isAfter(modified)) modified = time;
    }

    Study row(int expected, boolean held, String last) {
      var version =
          AiReports.hash(
              members.values().stream()
                  .map(m -> m.image().digest())
                  .collect(java.util.stream.Collectors.joining()));
      var state =
          conflict || patients.size() > 1
              ? State.CONFLICT
              : held
                  ? State.WAITING
                  : members.size() < expected
                      ? State.INCOMPLETE
                      : version.equals(last)
                          ? State.IMPORTED
                          : last == null ? State.READY : State.UPDATED;
      return new Study(
          hash,
          version,
          exams.size() == 1 ? exams.iterator().next() : ExamTemplate.GENERAL,
          (int) members.values().stream().map(m -> m.image().series()).distinct().count(),
          members.values().stream().mapToLong(m -> m.image().frames()).sum(),
          state,
          modified);
    }
  }

  // Re-inventory before and after copying. Only opaque filenames in a private Weasis temp tree.
  Import stage(Study selected, Path temp, Instant now) throws IOException {
    verify(selected, now);
    var batch = batches.get(selected.hash());
    Path stage = Files.createTempDirectory(temp, "mr-inbox-");
    try {
      var sources = new LinkedHashSet<Path>();
      batch.members.values().forEach(m -> sources.add(m.path()));
      Set<String> copied = new HashSet<>();
      for (Path path : sources) {
        if (!path.toRealPath().startsWith(root.toRealPath())) throw new IOException();
        AstraInboxFiles.read(
            path,
            (image, bytes) -> {
              if (!image.study().equals(selected.hash())) return;
              var expected = batch.members.get(image.sop());
              if (expected == null || !image.equals(expected.image())) throw new IOException();
              if (copied.add(image.sop()))
                Files.write(
                    stage.resolve(copied.size() + ".dcm"), bytes, StandardOpenOption.CREATE_NEW);
            });
      }
      if (!copied.equals(batch.members.keySet())) throw new IOException();
      verify(selected, now);
      AstraInboxFiles.checkRunning();
      var counts = new HashMap<String, Integer>();
      batch.members.forEach((sop, member) -> counts.put(sop, member.image().frames()));
      return new Import(
          stage,
          batch.folders.size() == 1 ? batch.folders.iterator().next() : root,
          selected,
          Map.copyOf(counts));
    } catch (IOException | RuntimeException failure) {
      // Reinspect every source used for this selection, including any shared ZIP.
      // Independent deliveries keep their existing quiet period.
      known = new LinkedHashMap<>(known);
      batch.members.values().forEach(member -> known.remove(member.path()));
      AiPacketExporter.deleteRecursively(stage);
      throw failure;
    }
  }

  private void verify(Study selected, Instant now) throws IOException {
    if (!selected.available() || !scan(now).studies().contains(selected)) throw new IOException();
  }

  void imported(Study study) {
    imported.put(study.hash(), study.version());
  }
}

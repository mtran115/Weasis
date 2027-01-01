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

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.weasis.dicom.reportcomposer.AstraReview.Observation;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

/** Explicit local wording pairs. Never persist case keys, citations, or image references here. */
final class AstraMappings {
  private static final ObjectMapper JSON =
      new ObjectMapper()
          .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
          .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES);
  private final Path file;

  AstraMappings(Path file) {
    this.file = file;
  }

  record Key(
      ExamTemplate exam,
      String location,
      String observation,
      String confidence,
      boolean alsoCheck) {
    static Key of(ExamTemplate exam, Observation source) {
      return new Key(
          exam, source.location(), source.detail(), source.confidence(), source.alsoCheck());
    }

    String description() {
      return exam
          + "  ·  "
          + location
          + "  ·  "
          + confidence
          + " confidence"
          + (alsoCheck ? "  ·  Also check" : "")
          + "\n"
          + observation;
    }
  }

  record Entry(Key key, String wording) {}

  private record Archive(int version, List<Entry> entries) {}

  Map<Key, String> read() throws IOException {
    var result = new LinkedHashMap<Key, String>();
    if (Files.notExists(file)) return result;
    var archive = JSON.readValue(Files.readString(file), Archive.class);
    if (archive == null || archive.version() != 1 || archive.entries() == null)
      throw new IOException("Unknown wording file.");
    for (var entry : archive.entries()) {
      var key = entry == null ? null : entry.key();
      if (key == null
          || key.exam() == null
          || key.location() == null
          || !ComposerText.hasText(key.observation())
          || !ComposerText.hasText(key.confidence())
          || !ComposerText.hasText(entry.wording())
          || result.put(key, entry.wording()) != null)
        throw new IOException("Invalid wording entry.");
    }
    return result;
  }

  // Re-read while locked so a second viewer cannot silently overwrite a newer edit.
  void replace(Key key, String expected, String replacement) throws IOException {
    if (replacement != null && !ComposerText.hasText(replacement))
      throw new IllegalArgumentException();
    Files.createDirectories(file.getParent());
    var lockFile = file.resolveSibling(file.getFileName() + ".lock");
    try (var channel =
            FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        var lock = channel.tryLock()) {
      if (lock == null) throw new IOException("Wording file busy.");
      var entries = read();
      if (!Objects.equals(expected, entries.get(key))) throw new IOException("Mapping changed.");
      if (replacement == null) entries.remove(key);
      else entries.put(key, replacement.strip());
      var archive =
          new Archive(
              1,
              entries.entrySet().stream().map(e -> new Entry(e.getKey(), e.getValue())).toList());
      Path temp = Files.createTempFile(file.getParent(), ".astra-mapping-", ".tmp");
      try {
        JSON.writerWithDefaultPrettyPrinter().writeValue(temp.toFile(), archive);
        Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      } finally {
        Files.deleteIfExists(temp);
      }
    } catch (java.nio.channels.OverlappingFileLockException busy) {
      throw new IOException("Wording file busy.", busy);
    }
  }
}

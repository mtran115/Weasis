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

import java.time.Instant;
import java.util.*;
import java.util.function.Predicate;
import org.weasis.dicom.reportcomposer.AstraQueue.Entry;
import org.weasis.dicom.reportcomposer.AstraQueue.State;

/** One row per full study hash. Keep every attempt in newest approval order, including failures. */
final class AstraWorklist {
  private AstraWorklist() {}

  enum Filter {
    ALL("All studies"),
    IMPORT("To import"),
    ACTIVE("In progress"),
    READY("To review"),
    ATTENTION("Needs attention"),
    REVIEWED("Reviewed");
    final String label;

    Filter(String label) {
      this.label = label;
    }

    @Override
    public String toString() {
      return label;
    }
  }

  record Row(String hash, AstraInbox.Study local, List<Entry> attempts, boolean missing) {
    Entry latest() {
      return attempts.isEmpty() ? null : attempts.getFirst();
    }

    Instant time() {
      var t = latest() == null ? Instant.MIN : Instant.ofEpochMilli(latest().job().approvedAt());
      return local != null && local.modified().isAfter(t) ? local.modified() : t;
    }

    String exam() {
      return local == null ? latest().job().exam() : local.exam().toString();
    }

    boolean needsImport() {
      return local != null && local.available();
    }

    boolean held() {
      return missing
          || local != null && !needsImport() && local.state() != AstraInbox.State.IMPORTED;
    }

    boolean priorVersion(Entry e) {
      return local != null
          && e != null
          && !e.job().sourceVersion().isEmpty()
          && !local.version().equals(e.job().sourceVersion());
    }

    boolean saved(Entry e) {
      return e != null && e.state() == State.READY && !priorVersion(e) && !held();
    }

    boolean ready() {
      var e = latest();
      return saved(e)
          && !needsImport()
          && !e.reviewed()
          && (local == null || !e.job().sourceVersion().isEmpty());
    }

    String files() {
      if (missing) return "Source unavailable";
      return local == null ? "Outside inbox" : local.state().label;
    }

    String status(Entry e) {
      if (e == null) return local.state() == AstraInbox.State.IMPORTED ? "Awaiting approval" : "—";
      if (e.state() != State.READY) return e.state().label;
      if (priorVersion(e)) return "Earlier version";
      if (held()) return "Check source";
      if (needsImport()) return "Saved read";
      if (local != null && e.job().sourceVersion().isEmpty()) return "Verify saved read";
      return e.reviewed() ? "Reviewed" : "Ready to review";
    }

    boolean matches(Filter filter) {
      var e = latest();
      return switch (filter) {
        case ALL -> true;
        case IMPORT -> needsImport();
        case ACTIVE -> e != null && e.state().active();
        case READY -> ready();
        case REVIEWED -> saved(e) && e.reviewed();
        case ATTENTION ->
            missing
                || local != null
                    && (local.state() == AstraInbox.State.CONFLICT
                        || local.state() == AstraInbox.State.INCOMPLETE
                        || local.state() == AstraInbox.State.UPDATED)
                || e != null
                    && (priorVersion(e)
                        || switch (e.state()) {
                          case READY -> local != null && e.job().sourceVersion().isEmpty();
                          case WAITING, CHECKING, SENT, CANCELLED -> false;
                          default -> true;
                        });
      };
    }
  }

  static List<Row> rows(AstraInbox.View inbox, AstraQueue.View queue, Predicate<String> missing) {
    Map<String, AstraInbox.Study> files = new HashMap<>();
    Map<String, List<Entry>> attempts = new LinkedHashMap<>();
    for (var s : inbox.studies()) {
      files.put(s.hash(), s);
      attempts.put(s.hash(), new ArrayList<>());
    }
    for (var e : queue.entries())
      attempts.computeIfAbsent(e.job().studyHash(), key -> new ArrayList<>()).add(e);
    return attempts.entrySet().stream()
        .map(
            pair ->
                new Row(
                    pair.getKey(),
                    files.get(pair.getKey()),
                    List.copyOf(pair.getValue()),
                    !files.containsKey(pair.getKey()) && missing.test(pair.getKey())))
        .sorted(Comparator.comparing(Row::time).reversed().thenComparing(Row::hash))
        .toList();
  }

  static Row next(List<Row> rows, String current, Predicate<String> loaded) {
    int start = 0;
    for (int i = 0; i < rows.size(); i++) if (rows.get(i).hash().equals(current)) start = i + 1;
    for (int i = 0; i < rows.size(); i++) {
      var row = rows.get((start + i) % rows.size());
      if (row.ready() && !row.hash().equals(current) && loaded.test(row.hash())) return row;
    }
    return null;
  }
}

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
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import org.weasis.core.api.gui.util.AppProperties;

/**
 * Session-scoped opt-in. EDT owns controls, one background worker per active session owns files.
 */
final class AstraInboxMonitor {
  private static final AstraInbox.View EMPTY = new AstraInbox.View(List.of(), 0, 0);
  static final AstraInboxMonitor SHARED = new AstraInboxMonitor();
  private final Supplier<Instant> now;
  private final Path temp;
  private boolean includeExisting;
  private final Set<String> tracked = new LinkedHashSet<>();
  private final Set<Runnable> listeners = new LinkedHashSet<>();
  private final Timer timer = new Timer(15000, e -> scan());
  private ExecutorService worker;
  private AstraInbox inbox;
  private Path root;
  private AstraInbox.View view = EMPTY;
  private boolean busy;
  private String error = "";

  AstraInboxMonitor() {
    this(Instant::now, AppProperties.APP_TEMP_DIR);
  }

  AstraInboxMonitor(Supplier<Instant> now, Path temp) {
    this.now = now;
    this.temp = temp;
  }

  boolean existing() {
    return includeExisting;
  }

  // Gate only studies opened through this inbox. Normal manual imports remain independent.
  boolean needsCheck(String studyKey) {
    if (studyKey == null || tracked.isEmpty()) return false;
    String hash = AiReports.hash(studyKey);
    return tracked.contains(hash)
        && view.studies().stream()
            .noneMatch(row -> row.hash().equals(hash) && row.state() == AstraInbox.State.IMPORTED);
  }

  boolean missing(String hash) {
    return tracked.contains(hash) && view.studies().stream().noneMatch(s -> s.hash().equals(hash));
  }

  // A matching delivery must finish verification before it can join a batch.
  // An empty version denotes a manually loaded study outside the monitored inbox.
  String batchVersion(String key) {
    String hash = AiReports.hash(key);
    for (var row : view.studies()) {
      if (row.hash().equals(hash))
        return row.state() == AstraInbox.State.IMPORTED && tracked.contains(hash)
            ? row.version()
            : null;
    }
    return tracked.contains(hash) ? null : "";
  }

  String importedVersion(String studyKey) {
    if (studyKey == null || tracked.isEmpty()) return "";
    String hash = AiReports.hash(studyKey);
    return view.studies().stream()
        .filter(s -> s.hash().equals(hash) && s.state() == AstraInbox.State.IMPORTED)
        .map(AstraInbox.Study::version)
        .findFirst()
        .orElse("");
  }

  @FunctionalInterface
  interface Opener {
    void open(AstraInbox.Import staged, Consumer<Boolean> finished);
  }

  void listen(Runnable update) {
    listeners.add(update);
  }

  void remove(Runnable update) {
    listeners.remove(update);
  }

  private void publish() {
    List.copyOf(listeners).forEach(Runnable::run);
  }

  AstraInbox.View view() {
    return view;
  }

  Path root() {
    return root;
  }

  boolean busy() {
    return busy;
  }

  String error() {
    return error;
  }

  long ready() {
    return view.studies().stream().filter(AstraInbox.Study::available).count();
  }

  void start(Path folder, boolean existing) {
    stop();
    includeExisting = existing;
    root = folder;
    inbox = new AstraInbox(folder, existing);
    worker =
        Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("composer-mri-inbox").factory());
    timer.start();
    scan();
  }

  void stop() {
    timer.stop();
    if (worker != null) worker.shutdownNow();
    worker = null;
    tracked.clear();
    root = null;
    inbox = null;
    busy = false;
    error = "";
    view = EMPTY;
    publish();
  }

  void retry() {
    scan(true, null);
  }

  void scan() {
    scan(false, null);
  }

  private void scan(boolean retry, Runnable completed) {
    if (inbox == null || busy) return;
    var session = inbox;
    busy = true;
    publish();
    worker.execute(
        () -> {
          try {
            if (retry) session.retryUnreadable();
            var result = session.scan(now.get());
            SwingUtilities.invokeLater(
                () -> {
                  if (inbox != session) return;
                  view = result;
                  busy = false;
                  error = "";
                  publish();
                  if (completed != null && session == inbox) completed.run();
                });
          } catch (IOException | RuntimeException unavailable) {
            SwingUtilities.invokeLater(
                () -> {
                  failure(
                      session,
                      "Folder unavailable or changing. Check access. Retrying automatically.");
                  if (completed != null && session == inbox) completed.run();
                });
          }
        });
  }

  private void failure(AstraInbox session, String message) {
    if (inbox != session) return;
    busy = false;
    error = message;
    view = EMPTY;
    publish();
  }

  enum Result {
    IMPORTED,
    CHANGED,
    FAILED
  }

  boolean verified(AstraInbox.Study selected) {
    return tracked.contains(selected.hash())
        && view.studies().stream()
            .anyMatch(
                row ->
                    row.state() == AstraInbox.State.IMPORTED
                        && row.hash().equals(selected.hash())
                        && row.version().equals(selected.version()));
  }

  void open(AstraInbox.Study row, Opener opener) {
    open(row, opener, null);
  }

  // A batch advances only after the native model check and a fresh inventory of the folder.
  void open(AstraInbox.Study row, Opener opener, Consumer<Result> completed) {
    if (inbox == null || busy || !row.available() || !view.studies().contains(row)) {
      if (completed != null) completed.accept(Result.CHANGED);
      return;
    }
    var session = inbox;
    busy = true;
    publish();
    worker.execute(
        () -> {
          try {
            var staged = session.stage(row, temp, now.get());
            SwingUtilities.invokeLater(
                () -> {
                  if (inbox != session) {
                    Thread.startVirtualThread(
                        () -> AiPacketExporter.deleteRecursively(staged.folder()));
                    return;
                  }
                  tracked.add(row.hash());
                  publish();
                  var once = new java.util.concurrent.atomic.AtomicBoolean();
                  Consumer<Boolean> finish =
                      success -> {
                        if (inbox != session || !once.compareAndSet(false, true)) return;
                        if (success) worker.execute(() -> session.imported(row));
                        afterImport(
                            session, row, success ? Result.IMPORTED : Result.FAILED, completed);
                      };
                  try {
                    opener.open(staged, finish);
                  } catch (RuntimeException unavailable) {
                    finish.accept(false);
                  }
                });
          } catch (IOException | RuntimeException unavailable) {
            SwingUtilities.invokeLater(() -> afterImport(session, row, Result.CHANGED, completed));
          }
        });
  }

  private void afterImport(
      AstraInbox session, AstraInbox.Study row, Result result, Consumer<Result> completed) {
    if (inbox != session) return;
    if (completed == null && result != Result.IMPORTED) {
      failure(
          session,
          result == Result.FAILED
              ? "Import did not finish. Check DICOM Explorer and retry."
              : "Files changed or could not be staged. Check the source and rescan.");
      return;
    }
    busy = false;
    scan(
        false,
        completed == null
            ? null
            : () ->
                completed.accept(
                    result == Result.IMPORTED && !verified(row) ? Result.CHANGED : result));
  }
}

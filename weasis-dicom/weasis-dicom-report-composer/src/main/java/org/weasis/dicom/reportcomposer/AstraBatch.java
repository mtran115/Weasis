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
import java.time.Clock;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.Supplier;
import javax.swing.SwingUtilities;
import org.weasis.dicom.reportcomposer.AiPacketSources.Collected;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

/** Batch preparation is local. Only one preview at a time can reach the existing paid queue. */
final class AstraBatch {
  private final Path root;
  private final AstraImageHistory history;
  private final AstraQueue queue;

  AstraBatch(Path root, AstraImageHistory history, AstraQueue queue) {
    this.root = root;
    this.history = history;
    this.queue = queue;
  }

  // Only hand off verified versions from this import, even if other studies are already loaded.
  static List<Target> importedTargets(List<Target> loaded, List<AstraInbox.Study> selected) {
    var versions = new java.util.HashMap<String, AstraInbox.Study>();
    for (var study : selected) versions.put(study.hash(), study);
    return loaded.stream()
        .filter(
            target -> {
              var row = versions.get(AiReports.hash(target.key()));
              return row != null
                  && !target.version().isEmpty()
                  && row.version().equals(target.version())
                  && row.frames() == target.frames();
            })
        .toList();
  }

  // The source resolves the captured study on the EDT, never the current viewport.
  record Target(
      String key, ExamTemplate exam, String version, int frames, Supplier<Collected> source) {
    String label() {
      return AiReports.hash(key).substring(0, 10);
    }

    Collected current() {
      var value = source.get();
      if (value == null || value.study().template() != exam) return null;
      int count =
          value.series().stream()
              .filter(s -> AstraStudy.mrStorage(s.sopClassUid()))
              .mapToInt(s -> s.slices().size())
              .sum();
      return count == frames ? value : null;
    }

    Collected fromWorker() {
      return onEdt(this::current);
    }
  }

  static Collected onEdt(Supplier<Collected> collect) {
    if (SwingUtilities.isEventDispatchThread()) return collect.get();
    var read = new FutureTask<>(collect::get);
    SwingUtilities.invokeLater(read);
    try {
      return read.get();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    } catch (ExecutionException e) {
      return null;
    }
  }

  // Keep no rendered pixels between studies. Rebuild one preview and check it against disk.
  record Packet(Target target, AstraStudy.Approval snapshot, int images, int excluded) {
    long reserve() {
      return AstraQueue.reservation(snapshot.estimatedTokens());
    }
  }

  @FunctionalInterface
  interface Preview {
    boolean confirm(Target target, AstraStudy study, AstraQueue.Entry prior, AstraQueue.View queue);
  }

  private Collected load(Target target) throws IOException {
    if (queue.active(target.key()) != null)
      throw new AstraStudy.PreparationIssue("Request already active. Check the worklist.");
    try {
      var current = target.fromWorker();
      if (current != null) return current;
    } catch (RuntimeException unavailable) {
      // Keep paths and DICOM attributes out of the batch dialog.
    }
    throw new AstraStudy.PreparationIssue(
        "Check the loaded study, frame count and template. Reopen the batch after a change.");
  }

  Packet prepare(Target target, AstraRead.Mode mode) throws IOException {
    var study =
        AstraStudy.prepare(
            load(target),
            root,
            Clock.systemDefaultZone(),
            target.key(),
            mode,
            history.preferences(target.exam(), target.key()));
    return new Packet(
        target, study.approval(target.key()), study.frames().size(), study.exclusions().size());
  }

  AstraStudy open(Packet packet) throws IOException {
    return packet.snapshot().recheck(load(packet.target()));
  }

  // Called only from the individual preview on the EDT. Revalidate after the modal dialog too.
  boolean review(Packet packet, AstraStudy study, Preview preview) throws IOException {
    var a = packet.snapshot();
    var target = packet.target();
    if (!a.equals(study.approval(target.key())) || !a.studyKey().equals(target.key()))
      throw new IOException("The preview does not match the selected packet.");
    checkCurrent(packet);
    var prior = queue.prior(a);
    if (!preview.confirm(target, study, prior, queue.view())) return false;
    checkCurrent(packet);
    queue.enqueue(a, prior, target::fromWorker, target.version());
    return true;
  }

  private void checkCurrent(Packet packet) throws IOException {
    if (!packet.snapshot().inventory().equals(AstraStudy.inventory(load(packet.target()))))
      throw new IOException("The study changed. Prepare a new packet.");
  }
}

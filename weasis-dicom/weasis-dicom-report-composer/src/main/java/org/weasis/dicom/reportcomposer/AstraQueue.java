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
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.SwingUtilities;

/** One owner per Weasis data directory. Only explicitly approved snapshots enter this queue. */
final class AstraQueue implements AutoCloseable {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static AstraQueue shared;
  private final Path root;
  private final Clock clock;
  private final Executor workers;
  private final Supplier<Optional<String>> key;
  private final Sender sender;
  private final List<Consumer<Entry>> listeners = new ArrayList<>();
  private final Map<String, Entry> entries = new LinkedHashMap<>();
  private final Map<String, Pending> waiting = new LinkedHashMap<>();
  private FileChannel owner;
  private boolean paused;
  private long limit;
  private String error;
  private int running;

  enum State {
    WAITING("Queued"),
    CHECKING("Checking images"),
    SENT("Reading"),
    READY("Ready"),
    CANCELLED("Cancelled"),
    RECHECK("Review again"),
    UNKNOWN("Outcome unknown"),
    QUOTA("Rate or quota limit"),
    NO_KEY("No API key"),
    DENIED("Access denied"),
    REJECTED("Request rejected"),
    MISSING("Evidence unavailable");
    final String label;

    State(String label) {
      this.label = label;
    }

    boolean active() {
      return this == WAITING || this == CHECKING || this == SENT;
    }
  }

  // Only these records are serialized. The study UID, source, API key and pixels stay out.
  record Job(
      String packet,
      String studyHash,
      String exam,
      AstraRead.Mode mode,
      String fingerprint,
      String inventory,
      long reserve,
      long approvedAt,
      String sourceVersion) {
    Job {
      // Older jobs and manual imports have no folder snapshot.
      sourceVersion = sourceVersion == null ? "" : sourceVersion;
      if (!sourceVersion.isEmpty() && !sourceVersion.matches("[a-f0-9]{64}"))
        throw new IllegalArgumentException("Invalid inbox version.");
    }
  }

  record Entry(Job job, State state, long updatedAt, long cents, boolean reviewed) {
    Entry(Job job, State state, long updatedAt, long cents) {
      this(job, state, updatedAt, cents, false);
    }

    boolean matches(String studyKey) {
      return studyKey != null && job.studyHash.equals(AiReports.hash(studyKey));
    }
  }

  record Journal(int version, boolean paused, long limit, List<Entry> entries) {}

  record View(boolean paused, long limit, long used, List<Entry> entries, String error) {}

  private record Pending(
      AstraStudy.Approval approval, Supplier<AiPacketSources.Collected> source) {}

  @FunctionalInterface
  interface Sender {
    double send(AstraStudy study, String key) throws IOException, InterruptedException;
  }

  static synchronized void stop() {
    if (shared != null) {
      try {
        shared.close();
      } catch (IOException ignored) {
        /* The process will release the file lock on exit. */
      }
      shared = null;
    }
  }

  static synchronized AstraQueue shared(Path root) {
    if (shared == null) {
      var clock = Clock.systemDefaultZone();
      shared =
          new AstraQueue(
              root,
              clock,
              Executors.newFixedThreadPool(
                  2, Thread.ofPlatform().daemon().name("Astra research ", 1).factory()),
              AiProvider.OPENAI::apiKey,
              (study, apiKey) ->
                  AstraRead.send(study, apiKey, AiProvider.OPENAI.endpoint(), clock));
    }
    return shared;
  }

  AstraQueue(
      Path root, Clock clock, Executor workers, Supplier<Optional<String>> key, Sender sender) {
    this.root = root;
    this.clock = clock;
    this.workers = workers;
    this.key = key;
    this.sender = sender;
    try {
      Files.createDirectories(root);
      owner =
          FileChannel.open(
              root.resolve(".astra.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
      if (owner.tryLock() == null) throw new OverlappingFileLockException();
      if (Files.exists(file())) {
        Journal saved = JSON.readValue(file().toFile(), Journal.class);
        if (saved == null || saved.version != 1 || saved.limit < 0 || saved.entries == null)
          throw new IOException();
        paused = saved.paused;
        limit = saved.limit;
        for (var e : saved.entries) {
          if (!e.job.packet.matches("ai-packet-[0-9]{8}-[0-9]{6}-[a-f0-9]{6}")
              || e.cents < 0
              || e.job.reserve < 0
              || !e.job.fingerprint.matches("[a-f0-9]{64}")
              || !e.job.inventory.matches("[a-f0-9]{64}")
              || !e.job.studyHash.matches("[a-f0-9]{64}")
              || e.job.mode == null
              || e.job.exam == null
              || entries.containsKey(e.job.packet)) throw new IOException();
          Entry restored =
              switch (e.state) {
                case WAITING, CHECKING -> new Entry(e.job, State.RECHECK, clock.millis(), 0);
                case SENT -> recover(e);
                default -> e;
              };
          entries.put(e.job.packet, restored);
        }
        save();
      }
    } catch (OverlappingFileLockException busy) {
      error = "Another Weasis session owns the research queue.";
    } catch (IOException | RuntimeException unavailable) {
      error = "Queue history unavailable. Sending is disabled to avoid repeat charges.";
    }
  }

  private Path file() {
    return root.resolve("astra-queue.json");
  }

  private Entry recover(Entry sent) {
    Path dir = root.resolve(sent.job.packet);
    try {
      // The final text is written last. A raw HTTP response alone is not a finished read.
      String manifest = Files.readString(dir.resolve("manifest.json"));
      String answer = Files.readString(dir.resolve("answer-astra.json"));
      var result = JSON.readTree(answer);
      var sidecar = AstraEvidence.readMap(dir);
      if (!AstraEvidence.load(sidecar, manifest, answer).isEmpty()
          && sent.job.inventory.equals(JSON.readTree(sidecar).path("inventory").asText())
          && Files.readString(dir.resolve("answer-astra.txt")).contains("\n\nFINDINGS\n")) {
        double cost = result.path("estimated_uncached_usd").asDouble(-1);
        return new Entry(
            sent.job, State.READY, sent.updatedAt, cost < 0 ? sent.cents : cents(cost));
      }
    } catch (IOException | RuntimeException unavailable) {
      // An ambiguous submission may already have incurred cost.
    }
    return new Entry(sent.job, State.UNKNOWN, sent.updatedAt, sent.cents);
  }

  private void save() throws IOException {
    if (error != null) throw new IOException(error);
    try {
      Path temp = root.resolve(".astra-queue.tmp");
      JSON.writeValue(temp.toFile(), new Journal(1, paused, limit, List.copyOf(entries.values())));
      try (var channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
        channel.force(true);
      }
      Files.move(temp, file(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException failure) {
      error = "Cannot save the research queue. Further submissions are disabled.";
      throw new IOException(error, failure);
    }
  }

  private static long cents(double amount) {
    // Cost inputs use whole microdollars. Round away floating point noise before reserving cents.
    return (Math.round(amount * 1_000_000) + 9_999) / 10_000;
  }

  static long reservation(long tokens) {
    return cents(AstraRead.cost(tokens, AstraRead.MAX_OUTPUT));
  }

  private long used() {
    LocalDate today = LocalDate.now(clock);
    return entries.values().stream()
        .filter(
            e ->
                e.state.active()
                    || today.equals(
                        Instant.ofEpochMilli(e.updatedAt).atZone(clock.getZone()).toLocalDate()))
        .mapToLong(Entry::cents)
        .sum();
  }

  private Entry available(Entry e) {
    if (e.state == State.READY) {
      var dir = root.resolve(e.job.packet);
      if (!Files.isRegularFile(dir.resolve("answer-astra.txt"))
          || !Files.isRegularFile(dir.resolve("answer-astra.json"))
          || !Files.isRegularFile(dir.resolve("manifest.json"))
          || !Files.isDirectory(dir.resolve("images"))) {
        return new Entry(e.job, State.MISSING, e.updatedAt, e.cents);
      }
    }
    return e;
  }

  synchronized View view() {
    return new View(
        paused,
        limit,
        used(),
        entries.values().stream().map(this::available).toList().reversed(),
        error);
  }

  synchronized void listen(Consumer<Entry> listener) {
    listeners.add(listener);
  }

  synchronized void remove(Consumer<Entry> listener) {
    listeners.remove(listener);
  }

  private void notifyChange(Entry entry) {
    for (var listener : listeners) SwingUtilities.invokeLater(() -> listener.accept(entry));
  }

  synchronized boolean matchesInventory(AstraReview read, String inventory) {
    return matchesInventory(read, inventory, "");
  }

  synchronized boolean matchesInventory(AstraReview read, String inventory, String sourceVersion) {
    var entry = entries.get(read.report().packet().getFileName().toString());
    if (entry != null)
      return entry.matches(read.studyKey())
          && entry.job.inventory.equals(inventory)
          && (sourceVersion.isEmpty()
              || entry.job.sourceVersion.isEmpty()
              || sourceVersion.equals(entry.job.sourceVersion));
    return read.inventory().isEmpty() || read.inventory().equals(inventory);
  }

  synchronized Entry active(String studyKey) {
    return entries.values().stream()
        .filter(e -> e.state.active() && e.matches(studyKey))
        .findFirst()
        .orElse(null);
  }

  synchronized Entry prior(AstraStudy.Approval approval) {
    Entry previous = null;
    for (var e : entries.values()) {
      if (e.matches(approval.studyKey())
          && e.job.fingerprint.equals(approval.fingerprint())
          && (e.state == State.READY || e.state == State.UNKNOWN || e.state == State.QUOTA))
        previous = e;
    }
    return previous == null ? null : available(previous);
  }

  synchronized void configure(boolean pause, long dailyCents) throws IOException {
    if (dailyCents < 0) throw new IOException("Invalid budget.");
    paused = pause;
    limit = dailyCents;
    save();
    notifyChange(null);
    pump();
  }

  synchronized void enqueue(
      AstraStudy.Approval a, Entry acknowledged, Supplier<AiPacketSources.Collected> source)
      throws IOException {
    enqueue(a, acknowledged, source, "");
  }

  synchronized void enqueue(
      AstraStudy.Approval a,
      Entry acknowledged,
      Supplier<AiPacketSources.Collected> source,
      String sourceVersion)
      throws IOException {
    if (error != null) throw new IOException(error);
    String id = a.directory().getFileName().toString();
    if (!a.directory().equals(root.resolve(id))
        || entries.containsKey(id)
        || active(a.studyKey()) != null)
      throw new IOException("This study or packet is already in the queue.");
    if (!Objects.equals(prior(a), acknowledged))
      throw new IOException(
          "A previous submission exists. Review its status before submitting again.");
    long reserve = reservation(a.estimatedTokens());
    if (limit > 0 && used() + reserve > limit)
      throw new IOException("Daily research budget exceeded. Check the queue. Nothing sent.");
    var job =
        new Job(
            id,
            AiReports.hash(a.studyKey()),
            a.exam(),
            a.mode(),
            a.fingerprint(),
            a.inventory(),
            reserve,
            clock.millis(),
            sourceVersion);
    change(job, State.WAITING, reserve);
    waiting.put(id, new Pending(a, source));
    pump();
  }

  // Organizational marker only. Preserve the billing timestamp and repeat protection.
  synchronized void markReviewed(Entry selected, boolean reviewed) throws IOException {
    if (error != null) throw new IOException(error);
    var id = selected.job.packet;
    if (!selected.equals(entries.get(id)) || available(selected).state != State.READY)
      throw new IOException("The saved read changed. Refresh the worklist.");
    var marked =
        new Entry(selected.job, selected.state, selected.updatedAt, selected.cents, reviewed);
    entries.put(id, marked);
    try {
      save();
    } catch (IOException unavailable) {
      entries.put(id, selected);
      throw unavailable;
    } finally {
      notifyChange(null);
    }
  }

  synchronized void cancel(String id) throws IOException {
    var e = entries.get(id);
    if (e != null && (e.state == State.WAITING || e.state == State.CHECKING)) {
      waiting.remove(id);
      change(e.job, State.CANCELLED, 0);
    }
  }

  private void change(Job job, State state, long charge) throws IOException {
    var e = new Entry(job, state, clock.millis(), charge);
    entries.put(job.packet, e);
    save();
    notifyChange(e);
  }

  private void pump() throws IOException {
    while (error == null && !paused && running < 2 && !waiting.isEmpty()) {
      var id = waiting.keySet().iterator().next();
      var task = waiting.remove(id);
      var job = entries.get(id).job;
      change(job, State.CHECKING, job.reserve);
      running++;
      workers.execute(() -> run(job, task));
    }
  }

  private void run(Job job, Pending task) {
    boolean intent = false;
    boolean requeued = false;
    State result = State.RECHECK;
    long charge = 0;
    try {
      var a = task.approval;
      synchronized (this) {
        if (error != null || entries.get(job.packet).state != State.CHECKING) return;
      }
      var study = a.recheck(task.source.get());
      var credential = key.get();
      if (credential.isEmpty()) {
        result = State.NO_KEY;
        return;
      }
      var latest = task.source.get();
      if (latest == null || !job.inventory.equals(AstraStudy.inventory(latest))) return;
      AiReports.link(root, a.studyKey(), a.directory());
      synchronized (this) {
        if (entries.get(job.packet).state != State.CHECKING || error != null) return;
        if (paused) {
          requeued = true;
          return;
        }
        if (limit > 0 && used() > limit) return;
        // This write must succeed before a request can escape the process.
        change(job, State.SENT, job.reserve);
        intent = true;
        charge = job.reserve;
      }
      double cost = sender.send(study, credential.get());
      if (cost >= 0) charge = cents(cost);
      result = State.READY;
    } catch (AstraRead.RejectedException rejected) {
      result = rejected.denied ? State.DENIED : State.REJECTED;
      charge = 0;
    } catch (AstraRead.QuotaException exhausted) {
      result = State.QUOTA;
      charge = 0;
    } catch (IOException | RuntimeException failure) {
      result = intent ? State.UNKNOWN : State.RECHECK;
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      result = intent ? State.UNKNOWN : State.RECHECK;
    } finally {
      synchronized (this) {
        running--;
        try {
          var state = entries.get(job.packet).state;
          if (error == null && requeued && state == State.CHECKING) {
            change(job, State.WAITING, job.reserve);
            waiting.put(job.packet, task);
          } else if (error == null && (state == State.SENT || state == State.CHECKING)) {
            if (result == State.QUOTA || result == State.DENIED || result == State.REJECTED)
              paused = true;
            change(job, result, charge);
          }
          pump();
        } catch (IOException unavailable) {
          // save() latches a fault and stops the queue.
        }
        if (error != null) notifyChange(null);
      }
    }
  }

  @Override
  public synchronized void close() throws IOException {
    error = "Queue closed.";
    waiting.clear();
    listeners.clear();
    if (workers instanceof java.util.concurrent.ExecutorService service) service.shutdownNow();
    if (owner != null) owner.close();
  }
}

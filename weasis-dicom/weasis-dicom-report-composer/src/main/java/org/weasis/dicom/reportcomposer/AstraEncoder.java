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
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** One offline batch per read. Only text passes over stdin, never on a command line. */
final class AstraEncoder {
  private static final int WIDTH = 384;
  private static final ObjectMapper JSON = new ObjectMapper();
  private final Path root;
  // Cache only saved examples, keyed by digest, for the lifetime of this review panel.
  private final Map<String, float[]> cache = new LinkedHashMap<>();

  AstraEncoder(Path root) {
    this.root = root.toAbsolutePath();
  }

  static AstraEncoder local() {
    String override = System.getenv("WEASIS_ASTRA_SEMANTIC_ROOT");
    return new AstraEncoder(
        override == null || override.isBlank()
            ? Path.of(System.getProperty("user.home"), ".weasis", "ai", "astra-semantic")
            : Path.of(override));
  }

  boolean installed() {
    return Files.isExecutable(root.resolve("venv/bin/python"))
        && Files.isRegularFile(root.resolve("worker.py"))
        && Files.isRegularFile(root.resolve("model.onnx"))
        && Files.isRegularFile(root.resolve("tokenizer.json"));
  }

  synchronized Map<String, float[]> encode(List<String> queries, List<String> examples)
      throws IOException, InterruptedException {
    Map<String, float[]> vectors = new LinkedHashMap<>();
    for (String text : examples) vectors.put(text, cache.get(AiReports.hash(text)));
    for (String text : queries) vectors.putIfAbsent(text, null);
    var missing = vectors.keySet().stream().filter(s -> vectors.get(s) == null).toList();
    if (!missing.isEmpty()) {
      float[][] batch = run(missing);
      for (int i = 0; i < batch.length; i++) vectors.put(missing.get(i), batch[i]);
    }
    for (String text : examples) {
      cache.put(AiReports.hash(text), vectors.get(text));
      if (cache.size() > 4096) cache.remove(cache.keySet().iterator().next());
    }
    return vectors;
  }

  private float[][] run(List<String> texts) throws IOException, InterruptedException {
    if (!installed() || texts.size() > 2048)
      throw new IOException("Encoder unavailable or batch too large.");
    var builder =
        new ProcessBuilder(
                root.resolve("venv/bin/python").toString(),
                "-I",
                "-B",
                root.resolve("worker.py").toString())
            .directory(root.toFile())
            .redirectError(ProcessBuilder.Redirect.DISCARD);
    var environment = builder.environment();
    environment.clear();
    environment.put("PATH", "/usr/bin:/bin");
    environment.put("TOKENIZERS_PARALLELISM", "false");
    environment.put("HF_HUB_OFFLINE", "1");
    environment.put("OPENBLAS_NUM_THREADS", "1");
    var process = builder.start();
    int expected = texts.size() * WIDTH * Float.BYTES;
    var exchange =
        new FutureTask<byte[]>(
            () -> {
              try (var input = process.getOutputStream()) {
                input.write(JSON.writeValueAsBytes(texts));
              }
              try (var output = process.getInputStream()) {
                byte[] bytes = output.readNBytes(expected + 1);
                if (bytes.length != expected || process.waitFor() != 0)
                  throw new IOException("Invalid encoder response.");
                return bytes;
              }
            });
    try {
      Thread.ofVirtual().start(exchange);
      var buffer =
          ByteBuffer.wrap(exchange.get(6, TimeUnit.SECONDS))
              .order(ByteOrder.LITTLE_ENDIAN)
              .asFloatBuffer();
      float[][] rows = new float[texts.size()][WIDTH];
      for (var row : rows) {
        buffer.get(row);
        double norm = 0;
        for (float f : row) norm += f * f;
        if (!Double.isFinite(norm) || Math.abs(norm - 1) > 0.001)
          throw new IOException("Invalid embedding.");
      }
      return rows;
    } catch (ExecutionException | TimeoutException failure) {
      throw new IOException("Local encoder failed.");
    } finally {
      process.destroyForcibly();
      exchange.cancel(true);
    }
  }
}

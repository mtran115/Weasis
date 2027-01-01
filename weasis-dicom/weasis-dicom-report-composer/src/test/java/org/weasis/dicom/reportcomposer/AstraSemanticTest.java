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

import static org.junit.jupiter.api.Assertions.*;
import static org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.weasis.dicom.reportcomposer.AstraMappings.Key;

class AstraSemanticTest {
  static final Key QUERY = shoulder("Mild osteoarthritic changes involving the AC joint.");
  static final Key SAVED =
      new Key(
          SHOULDER,
          "Acromioclavicular joint",
          "Mild hypertrophic degenerative changes of the acromioclavicular joint.",
          "high",
          false);
  static final String MINE = "Mild AC arthrosis.";

  static Key shoulder(String text) {
    return new Key(SHOULDER, "AC joint", text, "high", false);
  }

  private void blocked(Key query, Key saved, String wording) throws Exception {
    assertTrue(
        AstraSemantic.find(
                List.of(query),
                Map.of(saved, wording),
                (q, e) -> fail("Should not run inference for " + query.description()))
            .isEmpty());
  }

  @Test
  void scopeAndSafetyChecksRunBeforeEmbedding() throws Exception {
    blocked(QUERY, QUERY, MINE);
    for (String text :
        List.of(
            "No mild degenerative changes.",
            "Possible mild degeneration.",
            "Moderate AC arthrosis.",
            "Mild AC joint effusion.",
            "Mild left AC arthrosis.",
            "Mild AC degeneration with edema.",
            "Mild AC arthrosis. New tear.",
            "Mild AC degeneration and a cyst.")) {
      blocked(shoulder(text), SAVED, MINE);
      blocked(QUERY, SAVED, text);
    }
    blocked(QUERY, new Key(KNEE, "AC joint", SAVED.observation(), "high", false), MINE);
    blocked(QUERY, new Key(SHOULDER, "AC joint", SAVED.observation(), "medium", false), MINE);
    blocked(QUERY, new Key(SHOULDER, "AC joint", SAVED.observation(), "high", true), MINE);
    blocked(
        QUERY, new Key(SHOULDER, "Glenohumeral joint", SAVED.observation(), "high", false), MINE);
    blocked(shoulder("Left 4 mm cyst."), shoulder("Left 5 mm cyst."), "Left 5 mm cyst.");
    blocked(shoulder("Left 4 mm cyst."), shoulder("4 mm left cyst."), "Right 4 mm cyst.");
    blocked(shoulder("Left 4 mm cyst."), shoulder("4 mm left cyst."), "Left cyst.");
    blocked(
        new Key(CERVICAL_SPINE, "Spine", "C3-4 mild canal stenosis.", "high", false),
        new Key(CERVICAL_SPINE, "Spine", "Mild canal stenosis C4-5.", "high", false),
        "C4-5 mild canal stenosis.");
  }

  @Test
  void weakOrCompetingWordingIsWithheld() throws Exception {
    var alternative = shoulder("Mild AC joint degeneration.");
    for (float weight : new float[] {.6f, .95f}) {
      var found =
          AstraSemantic.find(
              List.of(QUERY),
              Map.of(SAVED, MINE, alternative, "Mild AC OA."),
              (q, e) ->
                  Map.of(
                      q.getFirst(), new float[] {1, 0},
                      AstraSemantic.normalize(SAVED.observation()), new float[] {weight, 0},
                      AstraSemantic.normalize(alternative.observation()),
                          new float[] {weight - .01f, 0}));
      assertTrue(found.isEmpty());
    }
  }

  @Test
  void corruptedEncoderOutputIsRejected(@TempDir Path root) throws Exception {
    var bin = java.nio.file.Files.createDirectories(root.resolve("venv/bin"));
    var fake =
        java.nio.file.Files.writeString(
            bin.resolve("python"), "#!/bin/sh\ncat >/dev/null\ndd if=/dev/zero bs=1536 count=1\n");
    org.junit.jupiter.api.Assumptions.assumeTrue(fake.toFile().setExecutable(true));
    for (String name : List.of("worker.py", "tokenizer.json", "model.onnx"))
      java.nio.file.Files.createFile(root.resolve(name));
    assertThrows(
        IOException.class, () -> new AstraEncoder(root).encode(List.of("Synthetic"), List.of()));
  }

  @Test
  void unavailableModelCannotSupplyVectors(@TempDir Path path) {
    var encoder = new AstraEncoder(path);
    assertFalse(encoder.installed());
    assertThrows(IOException.class, () -> encoder.encode(List.of("synthetic"), List.of()));
  }
}

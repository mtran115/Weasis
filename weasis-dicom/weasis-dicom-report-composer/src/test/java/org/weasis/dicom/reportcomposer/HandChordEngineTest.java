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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.weasis.dicom.reportcomposer.ChordGrammar.Outcome;

class HandChordEngineTest {
  private final HandFormPanel form = new HandFormPanel();
  private final FormChordEngine engine = new FormChordEngine(form);

  private Outcome type(String keys) {
    Outcome outcome = null;
    for (char key : keys.toCharArray()) outcome = engine.type(key);
    return outcome;
  }

  private List<String> findings() {
    return HandFindingBuilder.generate(form.selection()).stream()
        .map(MriFindingCatalog.GeneratedFinding::findingText)
        .toList();
  }

  @Test
  void metacarpalsAndContextAwareBaseVsCarpalWorkWithoutTimeouts() {
    assertEquals(Outcome.APPLIED, type("m3d2fhm4d1b"));
    assertEquals(
        List.of(
            "Moderate bony contusion and/or nondisplaced fracture of the 3rd metacarpal head.",
            "Mild bony contusion of the base of the 4th metacarpal."),
        findings());

    // Typing b followed by a digit on a metacarpal with Head selected restores Head and picks carpal.
    form.clearSelections();
    engine.reset();
    assertEquals(Outcome.APPLIED, type("m4d1hb6d2f"));
    assertEquals(
        List.of(
            "Mild bony contusion of the 4th metacarpal head.",
            "Moderate bony contusion and/or nondisplaced fracture of the trapezium."),
        findings());

    // Typing b followed by 6 after f on 1st metacarpal keeps f and switches cleanly to trapezium.
    form.clearSelections();
    engine.reset();
    assertEquals(Outcome.APPLIED, type("m1d2fb6d2f"));
    assertEquals(
        List.of(
            "Moderate bony contusion and/or nondisplaced fracture of the 1st metacarpal.",
            "Moderate bony contusion and/or nondisplaced fracture of the trapezium."),
        findings());
  }

  @Test
  void phalangesTendonsAndJointEffusionsGenerateExpectedHandPhrases() {
    type("p2ibd1");
    type("p5tbd1");
    type("f5d1");
    type("f3d4e");
    type("j3md1");
    type("j1pd1");
    assertEquals(
        List.of(
            "Mild bony contusion of the base of the 2nd middle phalanx.",
            "Mild bony contusion of the base of the 5th distal phalanx.",
            "Minimal tenosynovitis of the extensor tendon of the 3rd digit.",
            "Mild tenosynovitis of the flexor tendon of the 5th digit.",
            "Small 1st interphalangeal joint effusion, nonspecific and potentially inflammatory.",
            "Small 3rd MCP joint effusion, nonspecific and potentially inflammatory."),
        findings());
  }

  @Test
  void firstCmcOaCystSwellingLimitedExamAndTogglesWorkCleanly() {
    type("1d3ecs");
    type("2d");
    type("3v");
    type("4m");
    assertEquals(
        List.of(
            "Limited exam due to motion.",
            "Severe osteoarthrosis of the 1st CMC joint with surrounding bone marrow edema and"
                + " cystic change and radial subluxation.",
            "A ganglion or synovial cyst along the dorsal hand.",
            "Soft tissue swelling along the volar hand."),
        findings());

    // Re-typing a boolean toggle drops it cleanly.
    type("1e");
    assertTrue(
        findings()
            .contains(
                "Severe osteoarthrosis of the 1st CMC joint with cystic change and radial"
                    + " subluxation."));

    // Switching straight from Limited exam (m) into m3 preserves Motion on Limited exam.
    type("4m3d1");
    assertTrue(findings().contains("Limited exam due to motion."));
    assertTrue(findings().contains("Mild bony contusion of the 3rd metacarpal."));
    assertFalse(engine.cheatSheet().isEmpty());
  }
}

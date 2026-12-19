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

import java.util.List;
import org.junit.jupiter.api.Test;
import org.weasis.dicom.reportcomposer.PhraseBlanks.Blank;
import org.weasis.dicom.reportcomposer.PhraseBlanks.EditResult;
import org.weasis.dicom.reportcomposer.PhraseBlanks.Kind;

class PhraseBlanksTest {
  @Test
  void parsesSingleChoiceMultiChoiceOptionalAndFreeFillBlanks() {
    String text =
        "[Mild/Moderate] change at [L3-4+L4-5+L5-S1] measuring [size] cm [and posterior elements].";
    List<Blank> blanks = PhraseBlanks.findAll(text);
    assertEquals(4, blanks.size());

    assertEquals(Kind.SINGLE_CHOICE, blanks.get(0).kind());
    assertEquals(List.of("Mild", "Moderate"), blanks.get(0).options());

    assertEquals(Kind.MULTI_CHOICE, blanks.get(1).kind());
    assertEquals(List.of("L3-4", "L4-5", "L5-S1"), blanks.get(1).options());

    assertEquals(Kind.FREE_FILL, blanks.get(2).kind());
    assertEquals(List.of(), blanks.get(2).options());

    assertEquals(Kind.OPTIONAL_DEFAULT, blanks.get(3).kind());
    assertEquals("and posterior elements", blanks.get(3).inner());
  }

  @Test
  void expandsSideAndDegreePlaceholdersIntoChoices() {
    List<Blank> blanks = PhraseBlanks.findAll("[side] narrowing causes [degree] stenosis.");
    assertEquals(List.of("right", "left", "bilateral"), blanks.get(0).options());
    assertEquals(List.of("mild", "moderate", "severe"), blanks.get(1).options());
  }

  @Test
  void formatsMultiSelectionNaturally() {
    assertEquals("", PhraseBlanks.formatMultiSelection(List.of()));
    assertEquals("L4-5", PhraseBlanks.formatMultiSelection(List.of("L4-5")));
    assertEquals("L4-5 and L5-S1", PhraseBlanks.formatMultiSelection(List.of("L4-5", "L5-S1")));
    assertEquals(
        "L3-4, L4-5, and L5-S1",
        PhraseBlanks.formatMultiSelection(List.of("L3-4", "L4-5", "L5-S1")));
  }

  @Test
  void removingOptionalBlankCleansSpacingAndCapitalizesSentenceStart() {
    String leading = "[Mild] posterior tibial tenosynovitis.";
    Blank first = PhraseBlanks.findAll(leading).get(0);
    EditResult strippedLeading = PhraseBlanks.remove(leading, first);
    assertEquals("Posterior tibial tenosynovitis.", strippedLeading.text());
    assertEquals(0, strippedLeading.caret());

    String trailing = "Congenital fusion of the C5-6 vertebral bodies [and posterior elements].";
    Blank last = PhraseBlanks.findAll(trailing).get(0);
    EditResult strippedTrailing = PhraseBlanks.remove(trailing, last);
    assertEquals("Congenital fusion of the C5-6 vertebral bodies.", strippedTrailing.text());

    String middle = "A [small] cyst in the lunate.";
    Blank mid = PhraseBlanks.findAll(middle).get(0);
    EditResult strippedMid = PhraseBlanks.remove(middle, mid);
    assertEquals("A cyst in the lunate.", strippedMid.text());
  }

  @Test
  void autoModularizeConvertsHardcodedDetailsWithoutTouchingExistingBrackets() {
    String raw = "Mild 1.4cm cyst in the right kidney and reactive changes at L4-5.";
    assertEquals(
        "[Mild/Moderate/Severe] [size] cm cyst in the [right/left/bilateral] kidney and reactive changes at [L1-2+L2-3+L3-4+L4-5+L5-S1].",
        PhraseBlanks.autoModularize(raw));

    String alreadyBracketed = "Existing [right/left] text with 8 mm cyst at C5-6.";
    assertEquals(
        "Existing [right/left] text with [size] mm cyst at [C2-3+C3-4+C4-5+C5-6+C6-7+C7-T1].",
        PhraseBlanks.autoModularize(alreadyBracketed));
  }
}

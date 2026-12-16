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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.List;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.AlignmentFinding;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.Laterality;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.ListhesisDirection;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.ProtrusionLocation;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.Severity;
import org.weasis.dicom.reportcomposer.SpineFindingBuilder.SpineRegion;

class SpineAnatomyHudTest {
  @Test
  void lumbarAlignmentAndGeneralVsLocalizedSpondylosisWorkFromSagittalColumn() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          SpineFormPanel form = new SpineFormPanel(SpineRegion.LUMBAR);
          SpineAnatomyHud hud = new SpineAnatomyHud();
          hud.setForm(form);

          click(hud, "align:str", false);
          assertTrue(form.straightening());

          click(hud, "align:dex", false);
          assertEquals(AlignmentFinding.LUMBAR_DEXTROSCOLIOSIS, form.lumbarScoliosis());
          assertEquals(Severity.MILD, form.lumbarScoliosisSeverity());
          wheel(hud, "align:dex", -1);
          assertEquals(Severity.MODERATE, form.lumbarScoliosisSeverity());
          click(hud, "align:dex", true);
          assertEquals(AlignmentFinding.NONE, form.lumbarScoliosis());

          click(hud, "spond:all", false);
          assertTrue(form.spondylosis());
          assertEquals(List.of(), form.spondylosisLevels());

          click(hud, "spond:L4-5", false);
          click(hud, "spond:L5-S1", false);
          assertEquals(List.of("L4-5", "L5-S1"), form.spondylosisLevels());

          click(hud, "spond:all", false);
          assertTrue(form.spondylosis());
          assertEquals(List.of(), form.spondylosisLevels());
          click(hud, "spond:all", false);
          assertFalse(form.spondylosis());
        });
  }

  @Test
  void lumbarAxialZonesDriveDiscStenosisPosteriorAndListhesisFindings() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          SpineFormPanel form = new SpineFormPanel(SpineRegion.LUMBAR);
          SpineAnatomyHud hud = new SpineAnatomyHud();
          hud.setForm(form);
          assertEquals("L4-5", hud.activeLevelName());

          click(hud, "disc:bulge", false);
          click(hud, "disc:loc:RIGHT_SUBARTICULAR", false);
          var level = form.level("L4-5").selection();
          assertTrue(level.bulge());
          assertTrue(level.protrusion());
          assertEquals(List.of(ProtrusionLocation.RIGHT_SUBARTICULAR), level.protrusionLocations());

          click(hud, "disc:loc:RIGHT_FORAMINAL", false);
          assertEquals(
              List.of(ProtrusionLocation.RIGHT_SUBARTICULAR, ProtrusionLocation.RIGHT_FORAMINAL),
              form.level("L4-5").selection().protrusionLocations());

          click(hud, "disc:loc:CENTRAL", true);
          assertTrue(form.level("L4-5").selection().extrusion());
          assertTrue(
              form.level("L4-5")
                  .selection()
                  .extrusionLocations()
                  .contains(ProtrusionLocation.CENTRAL));

          click(hud, "sten:canal", false);
          click(hud, "sten:canal", false);
          assertEquals(Severity.MODERATE, form.level("L4-5").selection().spinalCanalSeverity());
          wheel(hud, "sten:canal", -1);
          assertEquals(Severity.SEVERE, form.level("L4-5").selection().spinalCanalSeverity());
          click(hud, "sten:canal", true);
          assertEquals(Severity.MODERATE, form.level("L4-5").selection().spinalCanalSeverity());

          click(hud, "sten:bfor", false);
          assertEquals(Severity.MILD, form.level("L4-5").selection().leftForaminalSeverity());
          assertEquals(Severity.MILD, form.level("L4-5").selection().rightForaminalSeverity());

          click(hud, "facet:R", false);
          assertEquals(Laterality.RIGHT, form.level("L4-5").selection().facetArthrosis());
          click(hud, "facet:L", false);
          assertEquals(Laterality.BILATERAL, form.level("L4-5").selection().facetArthrosis());
          click(hud, "post:R", false);
          assertEquals(
              Laterality.RIGHT, form.level("L4-5").selection().posteriorElementHypertrophy());

          click(hud, "list:antero", false);
          assertEquals(
              ListhesisDirection.ANTEROLISTHESIS,
              form.level("L4-5").listhesisSelection().direction());
          click(hud, "list:antero", false);
          assertNull(form.level("L4-5").listhesisSelection());

          assertTrue(hud.stepLevel(1));
          assertEquals("L5-S1", hud.activeLevelName());
          assertFalse(hud.stepLevel(1));

          var generated = SpineFindingBuilder.generate(form.selection());
          assertFalse(generated.isEmpty());
          assertTrue(
              generated.stream().anyMatch(item -> item.findingText().contains("L4-5")),
              "Expected L4-5 finding in generated report");
        });
  }

  @Test
  void cervicalHudSupportsStraighteningReversalSpondylosisAndUncovertebralFindings()
      throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          SpineFormPanel form = new SpineFormPanel(SpineRegion.CERVICAL);
          SpineAnatomyHud hud = new SpineAnatomyHud();
          hud.setForm(form);
          assertEquals("C5-6", hud.activeLevelName());
          assertNull(hud.zoneBounds("align:dex"));
          assertNotNull(hud.zoneBounds("align:rev"));

          // Straightening <-> Reversal are mutually exclusive
          click(hud, "align:str", false);
          assertTrue(form.straightening());
          assertFalse(form.reversal());
          click(hud, "align:rev", false);
          assertFalse(form.straightening());
          assertTrue(form.reversal());

          // Level-specific cervical spondylosis (C4-5 and C5-6)
          click(hud, "spond:C4-5", false);
          click(hud, "spond:C5-6", false);
          assertTrue(form.spondylosis());
          assertEquals(List.of("C4-5", "C5-6"), form.spondylosisLevels());

          // C5-6 axial findings: bulge, bilateral uncovertebral hypertrophy, moderate R foramen, mild canal
          click(hud, "disc:bulge", false);
          click(hud, "post:B", false);
          click(hud, "sten:rfor", false);
          click(hud, "sten:rfor", false);
          click(hud, "sten:canal", false);

          var c56 = form.level("C5-6").selection();
          assertTrue(c56.bulge());
          assertEquals(Laterality.BILATERAL, c56.posteriorElementHypertrophy());
          assertEquals(Severity.MODERATE, c56.rightForaminalSeverity());
          assertEquals(Severity.MILD, c56.spinalCanalSeverity());

          // Step up to C4-5 and verify generated report contains cervical wording
          assertTrue(hud.stepLevel(-1));
          assertEquals("C4-5", hud.activeLevelName());

          var generated = SpineFindingBuilder.generate(form.selection());
          String allText =
              String.join(
                  "\n", generated.stream().map(item -> item.findingText()).toList());
          assertTrue(allText.contains("Reversal of the cervical lordosis"), allText);
          assertTrue(allText.contains("Cervical spondylosis at C4-5 and C5-6"), allText);
          assertTrue(allText.contains("uncovertebral hypertrophy"), allText);
          assertTrue(allText.contains("C5-6"), allText);
        });
  }

  private static void click(SpineAnatomyHud hud, String zoneId, boolean rightClick) {
    Rectangle bounds = hud.zoneBounds(zoneId);
    assertNotNull(bounds, "Missing HUD zone: " + zoneId);
    assertTrue(
        hud.clickAt(new Point(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2), rightClick),
        "Click was not handled for zone: " + zoneId);
  }

  private static void wheel(SpineAnatomyHud hud, String zoneId, int rotation) {
    Rectangle bounds = hud.zoneBounds(zoneId);
    assertNotNull(bounds, "Missing HUD zone: " + zoneId);
    assertTrue(
        hud.wheelAt(new Point(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2), rotation),
        "Wheel was not handled for zone: " + zoneId);
  }
}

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
import static org.weasis.dicom.reportcomposer.AstraReviewTest.*;
import static org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate.*;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.weasis.dicom.reportcomposer.AstraReview.Decision;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

class AstraMappingsTest {
  @TempDir Path root;
  private static final String RAW = "Unusual 4 mm focus in the left recess.";
  private static final String MINE = "4 mm L recess focus.";

  private ReportInstructionHistory history() {
    return new ReportInstructionHistory(root.resolve("local").resolve("history"));
  }

  private AstraReview read(ExamTemplate exam, ObjectNode... findings) throws Exception {
    return AstraReview.load("study", packet(root, exam, List.of(findings)), history());
  }

  @Test
  void exactMatchOnlyAndNoAutomaticApprovalOrPacketChanges() throws Exception {
    var first = read(CERVICAL_SPINE, finding("C4-5", RAW));
    var row = first.items().getFirst();
    assertTrue(row.originalWording());
    var file = first.report().packet().resolve("answer-astra.json");
    var before = Files.readString(file);
    var library = history().mappings();
    row.edit(MINE);
    row.decide(Decision.ACCEPTED);
    assertTrue(library.read().isEmpty());
    library.replace(row.mappingKey(), null, MINE);
    assertEquals(before, Files.readString(file));
    assertEquals(MINE, history().mappings().read().get(row.mappingKey()));
    var saved = Files.readString(root.resolve("local/astra-mappings.json"));
    assertTrue(saved.contains(RAW));
    for (var excluded : List.of("S1-02", "study", "series 2", "image 12"))
      assertFalse(saved.contains(excluded));

    var next =
        read(
            CERVICAL_SPINE,
            finding("C4-5", RAW),
            finding("C5-6", RAW),
            finding("C4-5", RAW.replace("4 mm", "5 mm")),
            finding("C4-5", RAW.replace("left", "right")),
            finding("C4-5", RAW).put("confidence", "low"),
            finding("C4-5", RAW).put("review_group", "also_check"),
            finding("C4-5", "No " + RAW));
    var match = next.items().getFirst();
    assertEquals(MINE, match.wording());
    assertTrue(next.fullRead().contains(RAW));
    assertEquals(RAW, match.source.detail());
    assertFalse(match.source.citations().isEmpty());
    assertEquals(Decision.PENDING, match.decision());
    for (var other : next.items().subList(1, next.items().size())) assertNull(other.savedMapping());
    assertNull(read(LUMBAR_SPINE, finding("C4-5", RAW)).items().getFirst().savedMapping());
    var draft = new ReportDraft(new CaseContext("study", "", "", "", "", "", "Cervical spine MRI"));
    assertTrue(next.preview(draft.snapshot()).addition().isEmpty());
    match.decide(Decision.ACCEPTED);
    assertEquals(MINE, next.preview(draft.snapshot()).addition());
  }

  @Test
  void mappingChangesNeverUpdateSavedDecisionsOrEdits() throws Exception {
    var read = read(BRAIN, finding("Site", RAW));
    var row = read.items().getFirst();
    var key = row.mappingKey();
    var library = history().mappings();
    library.replace(key, null, MINE);
    row.setMapping(MINE);
    row.decide(Decision.ACCEPTED);
    var state = JsonNodeFactory.instance.objectNode();
    read.save(state);
    library.replace(key, MINE, "Revised.");
    assertThrows(IOException.class, () -> library.replace(key, MINE, "Stale edit."));
    var fresh = read(BRAIN, finding("Site", RAW));
    assertEquals("Revised.", fresh.items().getFirst().wording());
    fresh.restore(state);
    var restored = fresh.items().getFirst();
    assertEquals(MINE, restored.wording());
    assertEquals(Decision.ACCEPTED, restored.decision());
    restored.setMapping("Revised.");
    assertEquals(Decision.PENDING, restored.decision());
    library.replace(key, "Revised.", null);
    assertTrue(read(BRAIN, finding("Site", RAW)).items().getFirst().originalWording());
  }

  @Test
  void unreadableArchiveIsPreservedWithoutBlockingOriginalReview() throws Exception {
    var first = read(BRAIN, finding("Site", RAW));
    var path = Files.createDirectories(root.resolve("local")).resolve("astra-mappings.json");
    Files.writeString(path, "{truncated");
    var fallback = read(BRAIN, finding("Site", RAW));
    assertTrue(fallback.mappingsUnavailable());
    assertTrue(fallback.items().getFirst().originalWording());
    assertThrows(
        IOException.class,
        () -> history().mappings().replace(first.items().getFirst().mappingKey(), null, MINE));
    assertEquals("{truncated", Files.readString(path));
  }

  @Test
  void unrecognizedModelPhrasesFallBackAndSplitRowsNeverShareAMapping() throws Exception {
    var unknown = finding("C4-5", RAW);
    unknown.putArray("phrases").addObject().put("level", "C4-5").put("text", "4 mm left focus");
    var read = read(CERVICAL_SPINE, unknown);
    assertTrue(read.items().getFirst().originalWording());
    var unfamiliar = finding("C4-5", "Unusual focus.");
    unfamiliar.putArray("phrases").addObject().put("level", "C4-5").put("text", "Disc bulge");
    assertTrue(read(CERVICAL_SPINE, unfamiliar).items().getFirst().originalWording());
    assertTrue(
        read(SHOULDER, finding("Site", "There is an unusual focus."))
            .items()
            .getFirst()
            .originalWording());
    var multiple = finding("C4-5", "Disc bulge and facet arthropathy.");
    var key = read(CERVICAL_SPINE, multiple).items().getFirst().mappingKey();
    history().mappings().replace(key, null, "Whole observation");
    var phrases = multiple.putArray("phrases");
    phrases.addObject().put("level", "C4-5").put("text", "Disc bulge");
    phrases.addObject().put("level", "C4-5").put("text", "Facet arthropathy");
    var split = read(CERVICAL_SPINE, multiple);
    assertEquals(2, split.items().size());
    for (var item : split.items()) {
      assertNull(item.mappingKey());
      assertNotEquals("Whole observation", item.wording());
    }
  }
}

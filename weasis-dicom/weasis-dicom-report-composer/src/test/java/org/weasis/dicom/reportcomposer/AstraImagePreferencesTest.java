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
import static org.weasis.dicom.reportcomposer.AiPacketPlanTest.*;
import static org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.weasis.dicom.reportcomposer.AiPacketGeometry.Plane;
import org.weasis.dicom.reportcomposer.AiPacketPlan.SourceSlice;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

class AstraImagePreferencesTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  @TempDir Path root;

  static SourceSlice slice(int pos, int instance, int n) {
    var base = sagittal(pos * 3.0);
    var ref =
        new ImageReference(
            "private-series",
            "private-sop-" + pos,
            "6",
            "T2 SAG Private",
            String.valueOf(instance),
            instance,
            n,
            0,
            "",
            base.reference().geometry());
    return new SourceSlice(ref, base.renderer());
  }

  static List<SourceSlice> stack(int n) {
    var slices = new ArrayList<SourceSlice>();
    for (int pos = n; pos >= 1; pos--) slices.add(slice(pos, n + 1 - pos, n));
    return slices;
  }

  private static AstraImagePreferences profile(String description, List<SourceSlice> slices) {
    return AstraImagePreferences.from(
        AiPacketPlan.build(STUDY, List.of(series("6", description, slices)), Optional.empty()));
  }

  @Test
  void geometricCandidatesRespectReverseAcquisitionAndEvenPair() {
    assertEquals(List.of("S1-05", "S1-04", "S1-06"), profile("T2", stack(9)).centers());
    assertEquals(List.of("S1-06", "S1-07"), profile("T2", stack(12)).centers());
    var forward = stack(12);
    for (int i = 1; i <= 12; i++) forward.set(i - 1, slice(i, i, 12));
    assertEquals(List.of("S1-07", "S1-06"), profile("T2", forward).centers());
    assertEquals(List.of("S1-09", "S1-10"), profile("T2W", stack(18)).centers());
  }

  @Test
  void unreliableStacksHaveNoAutomaticOverview() {
    for (String sequence :
        List.of("STIR", "T2 STIR", "T2 T1", "T2STAR", "T2 GRE", "FLAIR", "T1", ""))
      assertTrue(profile(sequence, stack(9)).centers().isEmpty(), sequence);
    var gap = stack(9);
    gap.remove(4);
    assertTrue(profile("T2", gap).centers().isEmpty());
    var missing = stack(9);
    missing.set(0, slice(10, 1, 9));
    assertTrue(profile("T2", missing).centers().isEmpty());
    var repeated = stack(9);
    repeated.set(0, repeated.get(1));
    assertTrue(profile("T2", repeated).centers().isEmpty());
    assertTrue(profile("T2", stack(3)).centers().isEmpty());
  }

  @Test
  void historyCountsFinalChoicesOncePerStudyAndOnlyAdjustsLocalOrdering() throws Exception {
    var file = root.resolve("votes");
    var history = new AstraImageHistory(file);
    for (int i = 0; i < 6; i++)
      history.record(LUMBAR_SPINE, "Private-" + i, slice(6, 4, 9).reference());
    var preferred = history.preferences(LUMBAR_SPINE, "Private-5");
    assertEquals("4", preferred.get(new AstraImageHistory.Protocol("6", 9)));
    assertTrue(history.preferences(CERVICAL_SPINE, "different").isEmpty());
    history.record(LUMBAR_SPINE, "Private-0", null);
    for (int i = 0; i < 8; i++)
      history.record(LUMBAR_SPINE, "Private-1", slice(6, 4, 9).reference());
    assertTrue(history.preferences(LUMBAR_SPINE, "Private-5").isEmpty());
    assertFalse(Files.readString(file).contains("Private"));
    var loaded =
        new AiPacketSources.Collected(STUDY, List.of(series("6", "SAG T2 PRIVATE", stack(9))));
    var original = AstraStudy.prepare(loaded, root, Clock.systemUTC(), "study");
    var adapted =
        AstraStudy.prepare(
            loaded, root, Clock.systemUTC(), "study", AstraRead.Mode.STANDARD, preferred);
    assertEquals(original.fingerprint(), adapted.fingerprint());
    assertEquals(9, adapted.approval("study").recheck(loaded).frames().size());
    assertTrue(adapted.overview().contains("S1-05, S1-04, S1-06"));
    assertFalse(adapted.overview().contains("PRIVATE"));
    var manifest = JSON.readTree(adapted.directory().resolve("manifest.json").toFile());
    assertEquals("S1-06", AstraImagePreferences.read(manifest).centers().getFirst());
  }

  @Test
  void citedOverviewHasNoInventedArrowAndSurvivesReview() throws Exception {
    var loaded = new AiPacketSources.Collected(STUDY, List.of(series("6", "SAG T2", stack(9))));
    var study = AstraStudy.prepare(loaded, root, Clock.systemUTC(), "study");
    var answer = JSON.createObjectNode();
    var draft = answer.putObject("draft").put("impression", "Example");
    var f = AstraReviewTest.finding("L1-L2", "Disc bulge.");
    f.withArray("image_ids").add("S1-05");
    draft.putArray("findings").add(f);
    draft.putArray("limitations");
    draft.putArray("key_images").add(AstraEvidenceTest.target(1, "S1-02"));
    String saved = answer.toString();
    Files.writeString(study.directory().resolve("answer-astra.json"), saved);
    Files.writeString(study.directory().resolve("answer-astra.txt"), "OpenAI · Astra");
    AstraEvidence.save(study, saved);
    AiReports.link(root, "study", study.directory());
    var read =
        AstraReview.load(
            "study",
            AiReports.forStudy(root, "study").getFirst(),
            new ReportInstructionHistory(root.resolve("history")));
    assertEquals(2, read.proposals().size());
    var p = read.proposals().getFirst();
    assertEquals("S1-05", p.target.id());
    assertFalse(p.target.localized());
    assertTrue(AstraNavigation.sourceArrows(p, sagittal(1).reference().geometry()).isEmpty());
    assertTrue(AstraNavigation.initial(p, 200, 200).isEmpty());
    assertTrue(read.proposals().getLast().target.localized());
    assertTrue(read.kept().isEmpty());
    var item = read.items().getFirst();
    item.decide(AstraReview.Decision.ACCEPTED);
    p.keep(item, List.of());
    assertEquals(1, read.kept().size());
    item.decide(AstraReview.Decision.REJECTED);
    assertTrue(read.kept().isEmpty());
    var prefs = profile("T2", stack(9));
    f.put("review_group", "also_check");
    assertEquals(1, prefs.rank(LUMBAR_SPINE, draft, study.bindings()).size());
    f.remove("review_group");
    f.withArray("image_ids").remove(1);
    assertEquals(1, prefs.rank(LUMBAR_SPINE, draft, study.bindings()).size());
    assertTrue(prefs.rank(LUMBAR_SPINE, draft, Map.of()).isEmpty());
  }

  private List<String> order(ExamTemplate exam, String... ids) {
    var preferences =
        new AstraImagePreferences(
            Map.of("S1", Plane.SAGITTAL, "S2", Plane.AXIAL, "S3", Plane.CORONAL),
            exam == LUMBAR_SPINE || exam == CERVICAL_SPINE ? List.of("S1-05") : List.of());
    var draft = JSON.createObjectNode();
    var keys = draft.putArray("key_images");
    var observations = draft.putArray("findings");
    var bindings = new HashMap<String, AstraEvidence.Binding>();
    for (String id : ids) {
      observations.addObject().putArray("image_ids").add(id);
      keys.add(AstraEvidenceTest.target(observations.size(), id));
      bindings.put(id, new AstraEvidence.Binding("a", "b", "c"));
    }
    return preferences.rank(exam, draft, bindings).stream().map(AstraEvidence.Target::id).toList();
  }

  @Test
  void preferredPlanesAndFlanksRankValidatedTargetsOnly() {
    assertEquals(
        List.of("S1-05", "S1-02", "S1-08", "S1-01"),
        order(LUMBAR_SPINE, "S1-02", "S1-01", "S1-08", "S2-01", "S1-05"));
    assertEquals(
        List.of("S1-05", "S2-07", "S1-02"), order(CERVICAL_SPINE, "S1-02", "S2-07", "S1-05"));
    assertEquals(List.of("S3-07", "S3-04", "S1-02"), order(SHOULDER, "S1-02", "S3-07", "S3-04"));
    assertEquals(List.of("S1-02", "S3-05"), order(KNEE, "S3-05", "S1-02"));
    assertEquals(List.of("S3-05", "S1-02"), order(BRAIN, "S3-05", "S1-02"));
  }

  @Test
  void commonSeriesHelpsOnlyAmongGeometricCenters() {
    var plan =
        AiPacketPlan.build(
            STUDY,
            List.of(series("2", "T2", stack(9)), series("6", "T2", stack(11))),
            Optional.empty());
    assertEquals(
        List.of("S2-06", "S1-05"), AstraImagePreferences.from(plan).centers().subList(0, 2));
    var outside = Map.of(new AstraImageHistory.Protocol("2", 9), "1");
    assertFalse(AstraImagePreferences.from(plan, outside).centers().contains("S1-09"));
  }
}

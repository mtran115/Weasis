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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.weasis.dicom.reportcomposer.MriFindingCatalog.ExamTemplate;

/** Local review of one immutable Astra answer. A decision never writes to the report by itself. */
record AstraReview(
    String studyKey,
    AiReports.Report report,
    String version,
    String inventory,
    ExamTemplate exam,
    String fullRead,
    String numberingNote,
    boolean verifyNumbering,
    boolean changedLegacyRows,
    boolean mappingsUnavailable,
    List<Item> items,
    List<Proposal> proposals) {
  private static final ObjectMapper JSON = new ObjectMapper();

  enum Decision {
    PENDING,
    ACCEPTED,
    REJECTED,
    DEFERRED,
    APPLIED
  }

  record Citation(
      String id,
      String source,
      AstraEvidence.Binding binding,
      Proposal proposal,
      AiPacketGeometry.Plane plane) {
    Citation(String id, String source, AstraEvidence.Binding binding, Proposal proposal) {
      this(id, source, binding, proposal, null);
    }

    @Override
    public String toString() {
      return (proposal == null || proposal.replacement != null ? "" : "★ ") + id + "  ·  " + source;
    }
  }

  static final class Proposal {
    final AstraEvidence.Target target;
    boolean skipped;
    boolean applied;
    Item owner;
    Citation replacement;
    List<ArrowPlacement> arrows = List.of();

    Proposal(AstraEvidence.Target target) {
      this.target = target;
    }

    boolean kept() {
      return owner != null && owner.decision == Decision.ACCEPTED;
    }

    void clear() {
      owner = null;
      replacement = null;
      arrows = List.of();
    }

    Citation citation(Item item) {
      if (replacement != null) return replacement;
      return item.source.citations().stream()
          .filter(c -> c.proposal() == this)
          .findFirst()
          .orElseThrow();
    }

    String imageId() {
      return replacement == null ? target.id() : replacement.id();
    }

    void toggleSkipped() {
      if (applied) return;
      clear();
      skipped = !skipped;
    }

    void keep(Item item, List<ArrowPlacement> placements) {
      if (applied
          || item.decision != Decision.ACCEPTED
          || item.source.citations.stream().noneMatch(c -> c.proposal == this)) return;
      skipped = false;
      owner = item;
      arrows = List.copyOf(placements);
    }

    @Override
    public String toString() {
      return (applied ? "Added" : kept() ? "Kept" : skipped ? "Skipped" : "★")
          + "  "
          + imageId()
          + "  ·  "
          + (replacement == null ? target.reason() : "Replacement");
    }
  }

  record Observation(
      String location,
      String detail,
      String confidence,
      boolean alsoCheck,
      List<Citation> citations) {
    String original() {
      return AstraShorthand.original(location, detail);
    }
  }

  static final class Item {
    final Observation source;
    private final String builtIn;
    private AstraMappings.Key mappingKey;
    private String savedMapping;
    AstraSemantic.Match semantic;
    final String withLevels;
    private Decision decision = Decision.PENDING;
    private String wording;
    private boolean severityConfirmed;

    Item(Observation source, String suggestion) {
      this(source, new SpineTranscription.Suggestion(suggestion, null));
    }

    Item(Observation source, SpineTranscription.Suggestion proposed) {
      this.source = source;
      builtIn = proposed.text();
      withLevels = proposed.withLevels();
      wording = builtIn;
    }

    AstraMappings.Key mappingKey() {
      return mappingKey;
    }

    String savedMapping() {
      return savedMapping;
    }

    String suggestion() {
      return savedMapping == null ? builtIn : savedMapping;
    }

    boolean originalWording() {
      return wording.equals(source.original());
    }

    boolean semanticCandidate() {
      return mappingKey != null && savedMapping == null && builtIn.equals(source.original());
    }

    boolean canCompare() {
      return semantic != null
          && semanticCandidate()
          && decision == Decision.PENDING
          && (originalWording() || wording.equals(semantic.wording()));
    }

    void setMapping(String value) {
      if (mappingKey == null || decision == Decision.APPLIED) return;
      savedMapping = value;
      reset();
    }

    void forgetMapping() {
      if (decision == Decision.PENDING && wording.equals(savedMapping)) wording = builtIn;
      savedMapping = null;
    }

    boolean canToggleLevels() {
      return decision != Decision.APPLIED
          && savedMapping == null
          && withLevels != null
          && (wording.equals(builtIn) || wording.equals(withLevels));
    }

    void toggleLevels() {
      if (canToggleLevels()) edit(wording.equals(builtIn) ? withLevels : builtIn);
    }

    String wording() {
      return wording;
    }

    Decision decision() {
      return decision;
    }

    private void releaseImage() {
      for (var citation : source.citations) {
        var proposal = citation.proposal;
        if (proposal != null && proposal.owner == this) proposal.clear();
      }
    }

    void edit(String text) {
      if (decision == Decision.APPLIED || wording.equals(text)) return;
      severityConfirmed = false;
      releaseImage();
      wording = text;
      decision = Decision.PENDING;
    }

    void reset() {
      releaseImage();
      severityConfirmed = false;
      if (decision != Decision.APPLIED) wording = suggestion();
      decision = Decision.PENDING;
    }

    void decide(Decision next) {
      if (decision == Decision.APPLIED
          || next == Decision.ACCEPTED && !ComposerText.hasText(wording)) return;
      if (next != Decision.ACCEPTED) releaseImage();
      decision = next;
    }

    // Never infer severity from confidence. Only offer an explicit choice for this isolated phrase.
    boolean canConfirmMild() {
      return savedMapping == null
          && wording.equals(builtIn)
          && source
              .detail()
              .matches(
                  "(?i)possible (?:tendinosis of the supraspinatus|supraspinatus tendinosis)[.]?")
          && source.location().matches("(?i)(?:supraspinatus(?: tendon)?|rotator cuff)");
    }

    void confirmMild() {
      if (canConfirmMild()) {
        edit("Mild tendinosis of the supraspinatus.");
        severityConfirmed = true;
        decide(Decision.ACCEPTED);
      }
    }

    boolean severityConfirmed() {
      return severityConfirmed;
    }
  }

  static boolean supported(AiReports.Report report) {
    return report.file().getFileName().toString().equals("answer-astra.txt");
  }

  private record Snapshot(String manifest, String answer, String savedMap) {
    static Snapshot read(AiReports.Report report) throws IOException {
      Path folder = report.packet();
      return new Snapshot(
          Files.readString(folder.resolve("manifest.json")),
          Files.readString(folder.resolve("answer-astra.json")),
          AstraEvidence.readMap(folder));
    }

    String version(String studyKey, AiReports.Report report) {
      return AiReports.hash(
          "review-v1\n"
              + studyKey
              + "\n"
              + report.packet().getFileName()
              + "\n"
              + manifest
              + "\n"
              + answer
              + (savedMap.isEmpty() ? "" : "\n" + savedMap));
    }
  }

  static AstraReview load(
      String studyKey, AiReports.Report report, ReportInstructionHistory history)
      throws IOException {
    if (!supported(report) || !ComposerText.hasText(studyKey))
      throw new IOException("No Astra study.");
    Snapshot packet = Snapshot.read(report);
    JsonNode manifest = JSON.readTree(packet.manifest());
    JsonNode answer = JSON.readTree(packet.answer()).path("draft");
    String overview = manifest.path("overview").asText();
    ExamTemplate exam =
        MriFindingCatalog.exams().stream()
            .filter(e -> overview.startsWith(e + " • "))
            .findFirst()
            .orElseThrow(() -> new IOException("Missing exam template."));
    Map<String, String> sources = new LinkedHashMap<>();
    for (JsonNode image : manifest.path("images")) {
      String id = image.path("id").asText("");
      String source = image.path("source").asText("");
      if (!id.matches("S[0-9]+-[0-9]+") || source.isBlank() || sources.put(id, source) != null)
        throw new IOException("Invalid image map.");
    }
    if (sources.isEmpty()) throw new IOException("Missing image map.");
    List<String> exclusions = new ArrayList<>();
    manifest.path("excluded_series").forEach(line -> exclusions.add(line.asText()));
    String full = AstraRead.format(sources, exclusions, answer);
    var spine = LumbarShorthand.region(overview);
    LumbarShorthand.Style style =
        spine != null ? history.spineStyle(exam) : new LumbarShorthand.Style(Map.of());
    var bindings = AstraEvidence.load(packet.savedMap(), packet.manifest(), packet.answer());
    var preferences = AstraImagePreferences.read(manifest);
    var proposals = preferences.rank(exam, answer, bindings).stream().map(Proposal::new).toList();
    List<Item> items = new ArrayList<>();
    Map<AstraMappings.Key, String> mappings;
    boolean mappingsUnavailable = false;
    try {
      mappings = history.mappings().read();
    } catch (IOException damaged) {
      mappingsUnavailable = true;
      mappings = Map.of();
    }
    int findingIndex = 0;
    boolean changedLegacyRows = false;
    for (JsonNode finding : answer.path("findings")) {
      int start = items.size();
      int index = findingIndex++;
      List<Citation> citations = new ArrayList<>();
      for (JsonNode node : finding.path("image_ids")) {
        String id = node.asText().strip();
        var proposal =
            proposals.stream()
                .filter(p -> p.target.finding() == index && p.target.id().equals(id))
                .findFirst()
                .orElse(null);
        citations.add(
            new Citation(
                id,
                sources.get(id),
                bindings.get(id),
                proposal,
                preferences.planes().get(id.split("-", 2)[0])));
      }
      var source =
          new Observation(
              finding.path("location").asText().strip(),
              finding.path("finding").asText().strip(),
              finding.path("confidence").asText(),
              "also_check".equals(finding.path("review_group").asText()),
              List.copyOf(citations));
      // Legacy C/T packets had one decision per finding. Preserve their row indices.
      var phrases =
          spine != null
                  && !source.alsoCheck()
                  && (exam == ExamTemplate.LUMBAR_SPINE || finding.has("phrases"))
              ? LumbarShorthand.reviewPhrases(finding, style, spine)
              : List.<String>of();
      var overviewWording =
          spine == null
              ? null
              : SpineTranscription.overview(
                  spine,
                  source.location(),
                  source.detail(),
                  source.confidence(),
                  source.alsoCheck());
      if (overviewWording != null) {
        if (phrases.size() > 1) changedLegacyRows = true;
        items.add(new Item(source, overviewWording));
      } else if (phrases.isEmpty() || !AstraShorthand.preservesQualifiers(source, phrases, style)) {
        // Prior builds stored decisions by ordinal. A collapsed group shifts every later
        // ordinal. Never attach old approvals to a different item after this upgrade.
        if (phrases.size() > 1) changedLegacyRows = true;
        String text =
            spine == null
                ? AstraShorthand.wording(exam, source)
                : AstraShorthand.spineWording(source, style, spine);
        items.add(new Item(source, text));
      } else {
        for (String phrase : phrases) {
          var rule =
              phrases.size() > 1 ? SpineTranscription.separatedPhrase(spine, source, phrase) : null;
          items.add(rule == null ? new Item(source, phrase) : new Item(source, rule));
        }
      }
      // A mapping covers a whole observation. Never spread it over individually reviewed rows.
      if (items.size() == start + 1 && !mappingsUnavailable && !source.detail().isBlank()) {
        Item item = items.get(start);
        item.mappingKey = AstraMappings.Key.of(exam, source);
        item.setMapping(mappings.get(item.mappingKey));
      }
    }
    // Preserve order within each group. Targets were resolved using original finding numbers.
    items.sort(java.util.Comparator.comparing(item -> item.source.alsoCheck()));
    return new AstraReview(
        studyKey,
        report,
        packet.version(studyKey, report),
        bindings.isEmpty() ? "" : JSON.readTree(packet.savedMap()).path("inventory").asText(""),
        exam,
        full,
        LumbarShorthand.numberingNote(answer),
        spine != null && LumbarShorthand.checkNumbering(answer),
        changedLegacyRows,
        mappingsUnavailable,
        List.copyOf(items),
        proposals);
  }

  boolean acceptedEvidencePresent() {
    Set<String> seen = new HashSet<>();
    for (var item : items) {
      if (item.decision() != Decision.ACCEPTED) continue;
      for (var citation : item.source.citations()) {
        if (citation.binding() == null || !seen.add(citation.id())) continue;
        try {
          Path png = report.packet().resolve("images").resolve(citation.id() + ".png");
          if (!citation.binding().verifies(Files.readAllBytes(png))) return false;
        } catch (IOException unavailable) {
          return false;
        }
      }
    }
    return true;
  }

  boolean stillCurrent(Path root, String activeKey, ExamTemplate template) {
    if (!studyKey.equals(activeKey)
        || exam != template
        || !AiReports.forStudy(root, studyKey).contains(report)) return false;
    try {
      return version.equals(Snapshot.read(report).version(studyKey, report));
    } catch (IOException e) {
      return false;
    }
  }

  // Saved under local editor state. Never mix this with the research packet or exported findings.
  void save(ObjectNode reviews) {
    ObjectNode values = reviews.putObject(version);

    for (Proposal p : proposals) {
      if (!p.applied && !p.skipped && !p.kept()) continue;
      var state = values.putObject(p.target.id());
      if (p.replacement != null) state.put("replacement", p.replacement.id());
      if (p.applied) state.put("added", true);
      else if (p.skipped) state.put("skipped", true);
      else {
        state.put("row", items.indexOf(p.owner));
        state.set("arrows", JSON.valueToTree(p.arrows));
      }
    }
    for (int i = 0; i < items.size(); i++) {
      Item item = items.get(i);
      if (item.decision != Decision.PENDING || !item.wording.equals(item.suggestion())) {
        var saved =
            values
                .putObject(String.valueOf(i))
                .put("decision", item.decision.name())
                .put("wording", item.wording);
        if (item.severityConfirmed) saved.put("severityConfirmed", true);
      }
    }
    if (!values.isEmpty()) values.put("layout", layout());
  }

  private String layout() {
    var order = new ArrayList<Integer>();
    var indices = new java.util.IdentityHashMap<Observation, Integer>();
    for (Item item : items)
      order.add(indices.computeIfAbsent(item.source, ignored -> indices.size()));
    return AiReports.hash(order.toString());
  }

  void restore(JsonNode reviews) {
    JsonNode values = reviews.path(version);
    if (values.has("layout") ? !layout().equals(values.path("layout").asText()) : changedLegacyRows)
      return;
    for (int i = 0; i < items.size(); i++) {
      JsonNode value = values.path(String.valueOf(i));
      if (!value.path("wording").isTextual()) continue;
      try {
        Decision decision = Decision.valueOf(value.path("decision").asText());
        Item item = items.get(i);
        item.edit(value.path("wording").asText());
        item.severityConfirmed = value.path("severityConfirmed").asBoolean();
        item.decide(decision);
      } catch (IllegalArgumentException ignored) {
        // Leave an unrecognized decision pending.
      }
    }
    for (Proposal p : proposals) {
      var state = values.path(p.target.id());
      p.applied = state.path("added").asBoolean();
      p.skipped = state.path("skipped").asBoolean();
      if (p.applied && state.has("replacement")) {
        p.replacement =
            linkedItem(p, null).source.citations.stream()
                .filter(
                    c ->
                        c.binding != null
                            && c.proposal == null
                            && c.id.equals(state.path("replacement").asText()))
                .findFirst()
                .orElse(null);
      }
      int row = state.path("row").asInt(-1);
      if (p.applied
          || p.skipped
          || row < 0
          || row >= items.size()
          || !state.path("arrows").isArray()) continue;
      try {
        List<ArrowPlacement> placements = new ArrayList<>();
        for (var a : state.path("arrows")) {
          placements.add(
              new ArrowPlacement(
                  a.path("tailX").asDouble(Double.NaN),
                  a.path("tailY").asDouble(Double.NaN),
                  a.path("tipX").asDouble(Double.NaN),
                  a.path("tipY").asDouble(Double.NaN)));
        }
        Item item = items.get(row);
        if (state.has("replacement")) {
          var alternate =
              item.source.citations.stream()
                  .filter(c -> c.id.equals(state.path("replacement").asText()))
                  .findFirst()
                  .orElse(null);
          if (!replace(p, item, alternate, placements)) continue;
        } else p.keep(item, placements);
      } catch (IllegalArgumentException invalid) {
        p.clear();
      }
    }
  }

  List<Proposal> kept() {
    return proposals.stream().filter(Proposal::kept).toList();
  }

  Proposal displayed(Citation c) {
    if (c.proposal != null) return c.proposal.replacement == null ? c.proposal : null;
    return proposals.stream().filter(p -> p.replacement == c).findFirst().orElse(null);
  }

  List<Proposal> replaceable(Item item, Citation alternate) {
    if (item == null
        || item.decision != Decision.ACCEPTED
        || alternate == null
        || alternate.binding == null
        || item.source.citations.stream().noneMatch(c -> c == alternate)
        || proposals.stream()
            .anyMatch(p -> p.target.id().equals(alternate.id) || p.imageId().equals(alternate.id)))
      return List.of();
    return proposals.stream()
        .filter(
            p ->
                !p.applied
                    && (p.owner == null || p.owner == item)
                    && item.source.citations.stream().anyMatch(c -> c.proposal == p))
        .toList();
  }

  boolean replace(Proposal p, Item item, Citation alternate, List<ArrowPlacement> arrows) {
    if (!replaceable(item, alternate).contains(p)) return false;
    p.keep(item, arrows);
    p.replacement = alternate;
    return true;
  }

  // Split shorthand phrases can share a citation. Always display the wording that will
  // actually become the caption, preferring the reader's selected accepted phrase.
  Item linkedItem(Proposal proposal, Item selected) {
    if (proposal.kept()) return proposal.owner;
    var linked =
        items.stream()
            .filter(i -> i.source.citations().stream().anyMatch(c -> c.proposal() == proposal))
            .toList();
    if (linked.contains(selected) && selected.decision() == Decision.ACCEPTED) return selected;
    return linked.stream()
        .filter(i -> i.decision() == Decision.ACCEPTED)
        .findFirst()
        .orElseGet(() -> linked.contains(selected) ? selected : linked.getFirst());
  }

  record ImageApproval(String id, String caption, List<ArrowPlacement> arrows) {}

  record Merge(String existing, String addition, int skipped, List<ImageApproval> images) {
    void appendTo(javax.swing.JTextArea instructions) {
      if (addition.isBlank()) return;
      ComposerTextEditing.separateUndoStep(instructions);
      String old = instructions.getText();
      instructions.append((old.isEmpty() || old.endsWith("\n") ? "" : "\n") + addition);
      ComposerTextEditing.separateUndoStep(instructions);
    }
  }

  Merge preview(ReportPacket draft) {
    if (!studyKey.equals(draft.context().draftKey()))
      throw new IllegalArgumentException("Wrong study.");
    Set<String> seen = new HashSet<>();
    String existing = draft.reportText();
    var region = SpineFindingBuilder.SpineRegion.fromExam(exam);
    var levels = region.map(SpineFindingBuilder.SpineRegion::levels).orElse(List.of());
    String regionalOverview =
        region
            .map(SpineFindingBuilder.OverviewFinding.SPONDYLOSIS::generalizedText)
            .map(AstraReview::normalized)
            .orElse(null);
    for (String line : existing.lines().toList()) {
      String key = normalized(line);
      seen.add(key);
      if (key.equals(regionalOverview)) seen.add("spondylosis");
      int colon = line.indexOf(": ");
      if (colon > 0 && levels.contains(line.substring(0, colon))) {
        for (String phrase : line.substring(colon + 2).split("(?<=[.])\\s+"))
          seen.add(normalized(line.substring(0, colon + 2) + phrase));
      }
    }
    Map<String, List<String>> grouped = new LinkedHashMap<>();
    List<String> lines = new ArrayList<>();
    int skipped = 0;
    for (Item item : items) {
      if (item.decision != Decision.ACCEPTED) continue;
      for (String line : ComposerText.clean(item.wording).lines().toList()) {
        if (line.isBlank()) continue;
        if (!seen.add(normalized(line))) {
          skipped++;
          continue;
        }
        int colon = line.indexOf(": ");
        if (item.savedMapping == null
            && item.wording.equals(item.suggestion())
            && colon > 0
            && levels.contains(line.substring(0, colon))) {
          grouped
              .computeIfAbsent(line.substring(0, colon), l -> new ArrayList<>())
              .add(line.substring(colon + 2));
        } else lines.add(line.strip());
      }
    }
    for (var level : levels) {
      var phrases = grouped.get(level);
      if (phrases == null) continue;
      phrases.sort(java.util.Comparator.comparingInt(LumbarShorthand::order));
      lines.add(level + ": " + String.join(" ", phrases));
    }
    return new Merge(
        existing,
        String.join("\n", lines),
        skipped,
        kept().stream()
            .map(p -> new ImageApproval(p.imageId(), p.owner.wording(), p.arrows))
            .toList());
  }

  private static String normalized(String line) {
    return line.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").replaceFirst("[.]$", "");
  }
}

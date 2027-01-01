# Weasis Report Composer V1

Report Composer creates a local instruction packet for a transcriptionist. Optional AI research
requests send reviewed images to an external provider. AI drafts stay separate from transcription.

## Astra MRI research

[AI Review](#native-ai-review) is part of Report Composer. The [pipeline design](design/PREREAD_PIPELINE.md)
describes future work. Its [offline mockup](design/preread-review.html) uses synthetic examples only.

1. For local testing, import a folder of **synthetic or approved de-identified** MRIs in Weasis.
   With Composer open, **AI Review → Open DICOM folder…** adds a folder using the native importer.
   Hide findings first if a read is visible. Subfolders and supported DICOM ZIPs are included.
   The [MRI inbox](#local-mri-inbox) optionally watches a folder. There is no website access or automatic submission. Wait for all imports to
   finish, select one study in Weasis and confirm the exam template in Compose. Choose
   **General MRI** if there is no matching template.
2. In **AI Review**, leave **Standard** selected or choose **High sensitivity**. Choose
   **Astra MRI…** to preview the active study. The same action in **Preview** uses the selected
   mode. Compare the series list and exclusions with the viewer. Scroll the images and use
   **1:1** for detail. **Open local packet** shows the PNGs, manifest and request with file
   placeholders. **Keep local** closes without queuing, network access or an API key.
3. After checking coverage, identifiers and authorization, check the review box and choose
   **Queue for OpenAI**. Each approval authorizes one paid request. Repeat submissions of the
   same snapshot and mode recorded by this queue require an additional acknowledgment.
   Composer uses `OPENAI_API_KEY` or the existing macOS login Keychain service
   `weasis-ai-openai`. Credentials are fetched at dispatch and excluded from the queue.
4. Keep Weasis open and the study loaded. You can switch to another study and approve its images.
   **AI Review → Worklist…** lists local downloads and research jobs across Composer windows.
   Select **Open for review**, then **Show findings** when ready. Check each citation against the
   original images.

### MRI preread worklist

- Each study has one row. The dot marks the active study. The two status columns distinguish
  local images from the latest approved request. Use **Read history** to pick a particular
  attempt, including a previous Standard or High sensitivity read. The buttons below the table
  act on that selection. Switching studies leaves findings hidden.
- **Open next ready** moves through the full list, even with a filter active. It wraps around,
  skips the current study and requires a unique loaded exam with an unreviewed, completed
  latest request. Reopen the original folder if the exam is no longer loaded.
- **Mark reviewed** tracks progress for the selected read and can be undone. It does not
  accept a finding, change report text, export instructions or request another read. Filters
  and counts summarize the latest request for each study. A study can match multiple filters.
- **Needs attention** includes failed requests, unavailable evidence and changed downloads.
  **Earlier version** means a monitored study has changed since approval. Import the updated
  study and check its coverage. **Verify saved read** identifies older or manually opened
  packets without a matching folder snapshot. These require manual selection. Composer checks
  the study, template and available inventory before revealing findings in AI Review.

### Import several MRIs from a watched folder

1. In **AI Review → Worklist…**, choose **Watch folder…** and wait for the
   [local MRI inbox](#local-mri-inbox) to list ready downloads. For files already on disk,
   check **Include existing files** before choosing the folder.
2. Choose **Import batch…**. Check individual downloads or use **Select all ready**, then
   **Import selected**. The list includes ready and updated studies from the watched folder
   across worklist filters. Reopen the picker to include later arrivals.
3. Weasis imports one study at a time into DICOM Explorer without opening new patient tabs.
   **Stop after current** leaves the remaining choices checked. Closing the picker also stops
   after the current study. Check failed or changed rows against the original download.
4. Choose **Prepare imported…** to open [local preparation](#prepare-several-mris-locally)
   with the verified studies from this session checked. You can uncheck any of them before
   choosing **Prepare locally**. Verify the images, coverage and template before each approval.
   **Verified** refers to the imported instance IDs, frame counts and matching inbox version.
   It cannot establish that a study is complete.

### Prepare several MRIs locally

1. Load synthetic or approved de-identified MRIs, wait for imports to finish and verify the
   templates in Compose. Open **AI Review → Worklist… → Prepare batch…**. The picker includes
   uniquely loaded MRI studies, including manual imports, across all worklist filters. Active
   requests and matching inbox deliveries awaiting verification are excluded.
2. Check the studies you want, choose **Standard** or **High sensitivity** and click
   **Prepare locally**. The direct **Prepare batch…** picker starts unchecked.
   Each study is prepared separately.
   **Stop after current** leaves remaining choices checked. Select a failed row for details.
3. Compare loaded frame counts with included images and excluded series. The local total
   estimates 25,000 output tokens per study. The larger reserve uses the output cap. Only
   individual approvals consume the queue budget. Actual charges can vary.
4. Choose **Preview selected…** and verify the study code, template, coverage, exclusions
   and images. **Keep local** skips this request. **Queue for OpenAI** authorizes just that
   study. The next prepared row is selected automatically and stays closed until you preview it.
5. Closing the batch ends the selection. A local preparation already running can finish.
   Saved files follow the normal packet retention period. To preview an unapproved study after
   closing, prepare it again. Approved requests continue in the worklist.

### Local MRI inbox

**AI Review → Worklist… → Watch folder…** starts a session in Weasis. The chooser starts at
`~/Radiology/Daily_MRI_xray`. Choose a dated download folder for the first test. By default
the first scan records a baseline, then watches for new or changed files. To test studies
already on disk, select **Include existing files** before choosing the folder. Include a
whole delivery when some of its series arrived before monitoring started.

- One monitor serves the Composer windows. It polls every 15 seconds in the background.
  Closing the dialog leaves it running. **Stop** or exiting Weasis clears its in-memory
  inventory and import history. The paid Astra queue has its own persistent repeat checks.
- Loose DICOM files, including extensionless images, and ZIP members in nested folders are
  eligible. The monitor ignores symlinks, hidden folders, report folders named `r` and key-image
  exports. It waits for 30 seconds of unchanged file metadata before inspecting a candidate.
  Pending downloads and unreadable files hold other images in the same top-level delivery.
  **Scan now** also retries previously unreadable files. Encrypted ZIPs, nested archives,
  archives over 20,000 entries or 4 GiB of candidate data, and individual files over 128 MiB
  require manual handling. No archive contents are written during scans.
- A row shows a short study hash, proposed template, series count and frame count. Identical
  SOP copies count once. Changed content under a known instance ID, conflicting patient IDs
  or missing prior instances hold the study for review. A new series after import shows up
  as **Updated study**. Higher-level study completeness cannot be inferred from file stability.
- For one study, choose **Import study**. For multiple studies, use [**Import batch…**](#import-several-mris-from-a-watched-folder). Composer checks the selection again and copies
  only its matching MR objects to a private Weasis temporary directory. These copies contain
  original DICOM data and must be treated as sensitive. The source files stay unchanged.
  The native importer adds the study to the current session. Composer checks the imported
  SOP IDs and frame counts against the selection. Check the original series, coverage and exam
  in Weasis before opening **Astra MRI…**. The monitor cannot prepare or send a research request.

### Local research pilot

- **Independent read…** optionally records your own observations in the local draft. The first
  reveal of an Astra result in AI Review or Preview locks this entry for that study across modes.
  Earlier reads outside this workflow cannot be tracked. With findings visible, **Pilot…** records
  a comparison against a separately reviewed reference, including missed and extra findings,
  side and severity errors, localization, correction time and disagreements. Blank counts are
  unassessed. These notes stay out of model requests, instructions and transcription exports.
- **High sensitivity** asks for subtle, image-supported candidates. **Also check** rows follow
  the main findings with the original wording and confidence. Review them individually. Running
  the other mode requires another preview and paid approval. There is no automatic paired read.
- Two jobs can check or send at once across windows. Additional approvals wait. **Pause** holds
  new sends. **Cancel request** removes a waiting or checking job. Submitted jobs can still
  finish. Rate limits, denied access and rejected requests pause dispatch. Check the provider before resuming.
- The daily estimate limit starts off. Enter a dollar amount and select **Set limit** to enable
  it, or clear the field to disable it. The queue reserves the estimated input and maximum output
  at approval. Reported usage replaces that estimate on completion. Unknown outcomes keep their
  reservation for the local day. This local estimate cannot enforce a provider billing cap.
- **Review again** means the request did not proceed. Check the original study, template and
  loaded series and prepare a new preview. **Outcome unknown** means a submission may have
  been billed. Check the saved result and provider usage before deciding whether to repeat it.
  Restarting Weasis never resends work. **Evidence unavailable** can follow packet cleanup.
  Completed reads can be reopened without a new request while their files remain available.
- The local `astra-queue.json` journal beside the packets contains study hashes, exam labels,
  snapshot and folder fingerprints, times, statuses, review markers and cost estimates. It persists beyond packet cleanup
  to retain repeat warnings. Treat this as sensitive data. Only one Weasis process can own it.

The packet includes all eligible loaded MR slices at their original matrix size after per-slice
windowing, encoded as PNG. Scouts, captures, mixed planes, stacks under three images and series
with invalid geometry are excluded. A failed render or oversized packet stops preparation.
The request includes standardized exam and sequence labels, geometry and acquisition parameters.
It omits demographics, raw descriptions, DICOM files, UIDs, report text and user marks.
The exporter checks DICOM identity flags but cannot detect or redact identifying pixels.
Treat local files as sensitive. Composer prunes packet directories older than five days during
subsequent exports. Deleting a local packet does not affect provider retention.

The [Astra model](https://developers.openai.com/api/docs/models/gpt-6.3-astra) request uses
`max` reasoning, original image detail, a 64,000-token output cap and `store: false`.
Review the [data controls](https://developers.openai.com/api/docs/guides/your-data) before use.
Preview cost uses a rough patch estimate and a 25,000-token output scenario. The saved
`answer-astra.json` includes reported usage, elapsed seconds and an uncached standard-price
estimate. Actual billing can vary with caching, service tier and pricing changes.
[OpenAI's vision limitations](https://developers.openai.com/api/docs/guides/images-vision#limitations)
warn against specialized medical interpretation. Use this for research only.

### Native AI Review

1. Open the original study and confirm the exam in **Compose**. Choose **AI Review**. In Side by Side
   mode the right column switches between Preview and AI Review. Select a saved Astra read, then
   **Show findings**. No API key or new request is needed. Switching studies hides the results.
2. Compare the original observation, confidence and citations with the DICOM images. **Full read**
   includes the impression, limitations and exclusions. **View PNG** opens the saved research image.
   With a new read, selecting a row or a citation opens its verified source frame in a standard
   2D pane. Composer prefers a pane already showing that series. Otherwise it switches the active
   study pane to the cited series. Scroll as usual and use **Return** to jump back. A suggested
   arrow appears only on the matching frame. If the source cannot be verified, use manual capture.
   Older reads still have PNG evidence. MPR and tiled views do not support these jumps.
3. Select a row. The first field shows the proposed report wording. **My shorthand** marks
   a shortened suggestion. **Astra wording** preserves the source text. Edit either
   before accepting. The complete observation stays visible below for comparison.
   With the list focused, use Up/Down to navigate,
   **N** to cycle through citations,
   **A** to accept, **R** to reject, **D** to defer or **E** to edit. Editing returns the candidate
   to pending. **Reset** restores its initial wording. New cervical, thoracic and lumbar reads
   can have a separate row per shorthand phrase. Shoulder and knee reads have local wording
   rules for recognized phrases. **Confirm mild** appears only for
   an isolated possible supraspinatus tendinosis phrase without side qualifiers. It records your
   explicit severity choice. Confidence alone never sets the severity.
4. The study-wide **Key images** menu lists up to four ranked suggestions, marked ★.
   Open **Gallery** to compare them side by side in a movable window. Click a thumbnail
   to select the linked wording and view its source frame in Weasis. Check the proposed
   location and accept the wording in AI Review. **Keep** stages the image as shown.
   **Edit…** opens the arrow editor. **Reject** dismisses only that image and **Restore**
   brings it back. **Done** closes the gallery. Apply the staged images from AI Review.
   If a source cannot be verified, the gallery disables Keep and Edit for that frame.
   To replace a suggestion, accept its linked wording and select a different cited frame
   in the same finding's image menu. Choose **Use instead…**, select the suggestion to
   replace, and draw any arrows on the new frame. The editor starts empty. The replacement
   must be a verified citation and cannot duplicate another suggestion. The gallery and
   application preview show the chosen frame. Composer verifies it again during application.
   A **Local sagittal T2 overview** uses a cited slice and starts without an arrow. Check
   the anatomy and neighboring slices. Astra can return fewer targets or none. **Skip** dismisses the proposal
   and **Restore** brings it back. After accepting the linked wording, choose **Edit / keep…** to
   inspect the original windowed PNG. Use **Undo Last** or **Clear All** and draw a replacement,
   or choose **Use Without Arrows**. Saving here stages the image. Editing, deferring, resetting
   or rejecting the associated wording clears that approval. Skipping an image leaves the text intact.
5. **Apply reviewed…** shows existing text and the proposed additions. Check for overlapping
   findings, laterality and level numbering. Exact duplicate lines are skipped, ignoring case,
   whitespace and a trailing period. Confirm to append only accepted lines to **Report text /
   instructions**. The exam template, study, draft and saved packet must still match. Structured
   selections and impressions are untouched. Only explicitly kept images are added to **Key Images**,
   with their reviewed wording as captions. Undo wording with Cmd+Z or Ctrl+Z in the instructions
   field. Remove images separately in **Key Images**. **Revisit** returns applied wording to
   pending and leaves existing text and images in place. Export remains a separate action.

Astra is asked for points in the same request. The private frame map beside the packet stores
digests of the study, series, SOP instance, source frame, geometry and pixels. It stays local
and follows packet cleanup. Composer checks both the saved PNG and the freshly rendered DICOM.
These checks identify the source. They cannot verify the anatomy or the proposed location.

Decisions and edits use local draft autosave, scoped to the study and the saved packet version.
Treat them as sensitive local data. They stay separate from transcription until applied. Reopening
a review requires the original packet, which is subject to the existing five-day cleanup. Previously
applied instructions remain part of the draft. For older text-only answers use **Preview → AI reports**.

### Personal preferences in AI Review

**AI Review → Learning…** collects new review decisions locally. It starts with the next
decision you make. Opening an old read leaves the history unchanged. Each saved read
contributes its latest decision per row and image. Resetting a row or undoing a staged
image removes that decision. Applying the review preserves the recorded choices.

- **Wording** groups identical accepted rewrites across reads. Select an example to compare
  the source and your wording. Edit the wording if needed. Verify that meaning, laterality,
  uncertainty, severity and measurements are preserved. Check both fields for identifiers.
  **Save exact mapping…** asks for confirmation. Saving adds a pair to the existing mappings
  library for future reads. It leaves the current report unchanged. **Dismiss** removes the
  queued copies of that pair. An existing mapping takes precedence. Split observations,
  **Also check**, **Confirm mild**, unchanged text and **Use Astra once** stay out of this queue.
- **Review decisions** groups counts by exam, a keyword from the observation, confidence
  and review group. Counts include accepted rows, rewrites, explicit severity choices,
  rejections and deferrals. A keyword can occur in a negative finding. These are reader
  decisions, not diagnostic accuracy estimates.
- **Key images** shows how often you keep, skip or replace a suggested view and change its
  arrow tips. Select a column heading to sort. Series and image numbers describe presentation
  preferences. They never establish frame identity. Feedback does not change Astra requests,
  suppress findings, reposition arrows on another study or train model weights.

Local feedback lives in `data/report-composer/astra-feedback/` as one file per hashed
read version. Pending pairs contain sensitive source text, location and accepted wording.
They expire after five days and are removed at the next cleanup (opening Learning or
periodic cleanup during feedback writes). Approval and dismissal also remove pending text.
Decision counts, view numbers, available planes and normalized arrow coordinates persist
until cleared. The history stores no pixels or separate patient names, DICOM UIDs or paths.
**Clear history…** deletes feedback and pending pairs for all reads. Drafts, approved mappings
and the separate history of exported spine overviews remain intact. Use **Mappings…** to
delete approved pairs.

For an uncommon observation choose **Use Astra once** to accept the original wording and
location for this study. **Apply reviewed…** still requires confirmation. Editing or accepting
a finding alone never creates a reusable mapping.

Choose **Map wording…** to compare the original with your wording and explicitly save a
pair. You can type in the review field first. The matching key includes the exam template,
location, full observation, confidence and review group. Matching is exact after trimming
outer whitespace. Different measurements, sides and levels in the text prevent a match.
Whole-observation actions are hidden when the observation has separate decisions for
multiple phrases. Saved mappings appear as pending suggestions. Prior case edits and
decisions take precedence. **Edit mapping…** updates or removes a saved pair and returns
the current row to pending.

**Mappings…** searches saved pairs and displays the original and your wording together.
Delete a pair here even after the original research packet has expired. The local file
under the Weasis data directory, `data/report-composer/astra-mappings.json`, retains both
texts until deletion. It contains no separate patient, study, image or citation identifiers.
Check both texts for identifiers before saving and treat the file as sensitive. Composer
does not include the library in Astra requests or report exports.

#### Local semantic suggestions

**AI Review** can look up a similar saved observation when the current finding is
still in Astra's wording after the built-in rules and exact mappings. Start by saving
examples with **Map wording…**. Prior case edits, accepted text and historical reports
do not automatically become examples.

When **Semantic suggestion…** appears, compare the current observation with the saved
observation and your shorthand. **Copy to draft** puts that wording in the editable
field and leaves it pending. Verify it against the images, then edit, accept or reject
it as usual. **Reset** returns to the original proposal. Use **Map wording…** explicitly
if you also want the new phrasing to become an exact match.

The local pilot covers selected single findings. It checks exam, normalized site,
confidence, finding type and recognized qualifiers in both source texts and the saved
shorthand. These checks can miss distinctions. Low confidence, **Also check**, detected
negation, uncertainty, unsupported findings and competing suggestions are skipped.
Similarity is a retrieval score and has no diagnostic interpretation. The model and
cutoffs have only been tested on synthetic examples.

See [local setup, privacy and tests](../../scripts/astra-semantic/README.md).

#### Key image and shorthand preferences

New research previews include the applicable key-image preferences at the end of the series
summary. The request still includes every eligible frame. The [archive analysis](design/PREREAD_PREFERENCES.md)
explains the starting preferences. Check the **Key images** menu after revealing a read.

- Spine overview candidates come from the middle three positions of an odd sagittal T2 stack or
  the middle pair of an even stack. Geometry determines position. Irregular spacing, ambiguous
  sequence labels and stacks with fewer than five slices disable the center preference.
  A regular stack can still be incomplete or off center. Verify the anatomy in Weasis.
- The tray favors distinct findings, then exam-specific views, including axial follow-up for
  cervical studies, flanking sagittal views for lumbar, coronal shoulder views and a sagittal
  first knee view. Only verified citations qualify. If a spine overview is available from a
  main finding and space remains, Composer can propose it locally without a target. The
  reader can draw an arrow or keep the image without arrows.
- After successful spine exports, the local file `data/report-composer/overview-history.jsonl`
  under the Weasis data directory records a hashed study key, exam and eligible first-image
  series number, stack size and instance number. A replacement export supersedes the previous
  choice. A blank or ineligible selection withdraws that vote. Treat the file as sensitive.
  With five or more distinct other studies favoring the same instance and at least twice the
  votes of all alternatives combined for the same exam, series number and size, that instance
  gets priority **within** the center window. The ordering is saved at preview. History stays
  local. Deleting the file resets learned ordering for future packets.
- Spine shorthand uses your explicit rules and checks exported instructions separately for
  each spine region for recurring abbreviations (endp, hyperint, nonspec). When a positive
  spine sentence is followed only by recognized routine negatives or normal statements,
  Composer can shorten the first sentence locally as one proposal. Low-confidence and
  **Also check** observations retain their original wording. Reopen a saved read to use
  these rules without a new request. Existing saved edits and decisions take precedence.
- For cervical, thoracic and lumbar review, the local transcription rule proposes
  **Spondylosis.** for recognized isolated disc desiccation or loss of disc T2 signal.
  This broader wording is a reader preference. Compare it with the observation, degree,
  levels and images before accepting. Use **Include levels** or **Omit levels** on an
  unedited suggestion when the source names levels. Switching resets approval. **Reset**
  restores the default after manual edits. Other findings such as bulges stay localized.
  Identical accepted overview lines are added only once. The lumbar scratch view also
  flags overview conversions for review.
- Review each wording suggestion against the original. Applying accepted, unedited spine
  phrases groups them by level. Reader edits remain separate. Uncertain candidates stay
  explicit. Detected conflicts in levels, sides, severity or measurements fall back to the
  source. These text checks cannot establish equivalence. If older saved decisions no longer
  line up with a new set of review rows, review them again before applying anything.

### Lumbar shorthand

Open a saved **Lumbar spine MRI** Astra read under **Preview → AI reports**. The review window
has three tabs. **My shorthand** is a temporary editable draft, **Full read** retains the original
interpretation, and **Evidence** lets you select a citation to inspect its saved PNG and finding.
Earlier packets use partial local conversion. Reopening them does not send another request.
New lumbar reads include per-finding phrases in the same structured response. Always compare
the shorthand with the full read, especially for uncertainty, coverage, and transitional anatomy.

Composer groups positive phrases by level. The confirmed rules use “Disc bulge”, “bl”,
“NF stenosis” and ungraded anterolisthesis. Local instruction history can enable only three
additional spellings, “endp”, “hyperint” and “nonspec”. Each needs at least five distinct
lumbar instruction texts and twice as many uses as its full spelling. No saved instructions,
patient examples or personalized dictionary are added to the image request.

After reviewing and editing, check the confirmation and choose **Append to instructions**.
The original study and lumbar template must still be selected. This adds only the reviewed
text to the existing instructions. Closing the review discards temporary edits. Export remains
a separate action. Existing structured findings can overlap, so check for duplication.

## Workflow

1. Open a DICOM study and show the **Report Composer** tool on the right side of the 2D viewer.
2. In **Compose**, confirm the automatically selected MRI exam. Cervical, thoracic, and lumbar
   spine MRI each open a region-specific structured form for alignment, per-level listhesis with
   optional displacement, level-selectable degenerative changes, and per-level disc, facet,
   posterior-element, foraminal, and free-text findings. Brain, knee, shoulder, and wrist MRI open
   direct-click forms for their commonly repeated findings; other exams use the phrase catalog.
   The shared **Report text / instructions** box accepts any additional text for every exam and
   saves it automatically in the current study draft.
   Quick-add buttons above this box show up to six shortcuts for the selected MRI body part,
   including shared **All exams** phrases; **More…** holds the rest. Initial shortcuts use the
   existing curated phrase list. Hover a button to see its full label, usage count, and exact text.
   Clicking inserts editable text at the cursor (or replaces selected text), separated from
   surrounding instructions by line breaks. The first bracketed detail, such as `[level]` or
   `[size]`, is selected for typing; **Tab** moves to the next detail and **Shift+Tab** moves back.
   Fill these details before export. Quick-added text uses the same autosave, study restoration,
   export, and instruction history as typed text.

   Highlight wording in the instructions and click **Add shortcut**, or right-click selected text
   in an editable composer field and choose **Add shortcut…**. The dialog preserves your shorthand
   verbatim and lets you choose a short button label, MRI body part (defaulting to the current exam),
   and whether to pin it. Saving a shortcut leaves the original study text unchanged. New shortcuts
   are pinned by default; uncheck **Pin near the top** to let usage alone determine their position.
   Cervical, thoracic, and lumbar spine each have separate libraries. **All exams** makes a phrase
   available for every body part. Duplicate text within a category (ignoring case/spacing) offers
   to open the existing shortcut for editing, retaining its counts.

   **Manage…** opens a searchable library with body-part filters, full-text preview, usage counts,
   and **New**, **Edit**, and **Delete** controls. Edit also changes the category or pin. All preset
   phrases can be edited or removed, including motion/artifact phrases; deleted presets do not
   return after restarting. Deleting a shortcut does not remove text already inserted into studies.
   Pinned shortcuts rank first, then the most-used for the current MRI body part. Each successful
   insertion counts once; saving a phrase, typing text, or reopening a report does not count.
   Shared phrases also keep independent counts per body part. Usage-based ordering refreshes on
   study/exam changes, never immediately after a click. Explicit library edits refresh immediately.

   **Export…** and **Import…** in Manage back up/merge the entire library, pins, and counts as JSON.
   Import preserves locally edited wording/pins, restores imported customizations of untouched
   presets, adds new text, and merges matching counts using the larger value so repeated imports
   do not double counts. Conflicting custom shortcuts with different text keep both versions.
   Import merges rather than removes other existing shortcuts. Invalid imports make no changes. The personal library is stored separately
   from study drafts in `.weasis/data/report-composer/shortcuts.json`. Saves run in the background
   using a temporary file and replacement; a failed save keeps changes in memory and displays
   **Retry save**. An unreadable existing library is preserved rather than replaced with defaults.
   No AI service is involved and no DICOM metadata is copied into the library.
   Press **Add Selected Findings** to finalize and clear the form, or move directly to **Key
   Images** or **Preview** to update the draft while preserving the current checkboxes. Reopening
   Preview does not duplicate unchanged selections. Every generated finding remains editable in
   the study draft. Selections and unfinished text also save locally in the background; a manual
   exam selection is restored with that study after restarting Weasis.
3. In **Key Images**, choose the viewport by its layout number, series, and current image, then
   capture it. Press on the finding to place the arrowhead, then drag outward to place its tail, or
   click the finding for a short automatic arrow. Press **Enter** to save the key image with its
   current arrows, or without arrows if none were drawn. **Escape** cancels the capture.
   The series and image reference are recorded automatically. Assign the **Capture key image from
   viewport 1** and **Capture key image from viewport 2** actions in Keyboard Shortcuts to capture
   either viewport directly.
   After saving a capture, **Key Images** shows the new image for two seconds, then returns to
   **Compose** at its previous scroll position. Clicking, typing, or scrolling in Key Images keeps
   it open for editing. Explicit tab navigation, a new capture, or a study change cancels the
   pending return; each successful capture starts a fresh two-second preview.
4. Edit the key-image caption when the arrow instruction needs clarification; edits save locally
   automatically. The **Finding** selector shows its association and lets you change or clear it.
5. In **Preview**, export the packet. For locally imported studies the default destination is
   `notes` inside the folder selected for import. It is created on the first export if needed.
   **Choose Transcription Folder** lets you select another destination, including a synced folder.

The default follows the active study's import folder, including recursive imports of nested
study/series folders. Individual file imports use the file's parent; DICOMDIR uses its containing
folder, and local ZIP imports retain the original import folder rather than an extraction cache.
Existing notes and earlier packets are preserved. Word instruction documents are ignored when
reimporting the folder, so their ZIP format is not mistaken for a DICOM archive.

A manual destination applies to studies from that same imported folder for the current session.
Studies from other folders get their own `notes` default. For unknown, temporary/downloaded, or
ambiguous sources (the same study loaded from multiple roots), export asks for a destination.
If `notes` cannot be created or written, the draft is retained and another folder can be selected.
The last manually chosen folder is remembered as a chooser starting location, not reused as an
automatic destination for an unrelated study. Folder creation occurs in the export worker;
viewing a study never creates folders or checks drive permissions.

Each study has a separate durable local draft.
Compose starts at the top when a study is first viewed and remembers that
study's scroll position when switching tabs or returning to the study during the same session.
Compose sections, including individual spine levels and shoulder tendons, use subtle alternating
background tints to make them easier to distinguish. Colors adapt to the current light or dark
theme; selected findings and keyboard hover targets retain their blue highlights.

After a successful export, nonblank text from the shared **Report text / instructions** field is
also appended to `.weasis/data/report-composer/instruction-history.jsonl`. This local learning
history contains only a timestamp, normalized exam category, and the raw instruction text. It does
not copy patient or study metadata and is not included in the exported packet. Because the text is
stored verbatim, anything manually typed into that field is retained.

### Composer navigation and export shortcuts

| Action | macOS | Windows / Linux |
| --- | --- | --- |
| Compose tab | Cmd+Shift+C | Ctrl+Shift+C |
| Key Images tab | Cmd+Shift+K | Ctrl+Shift+K |
| Preview tab | Cmd+Shift+P | Ctrl+Shift+P |
| Activate composer and open Preview | Up Arrow | Up Arrow |
| Export instruction packet | Cmd+Shift+E | Ctrl+Alt+E |

These shortcuts work while the visible composer or its associated active image viewport has
keyboard focus, including from composer text fields. They do not require hovering over a section.
Tab changes use the same draft and scroll-position handling as clicking a tab. Export opens
Preview and invokes the existing export action, including saving current structured selections,
checking unfinished findings, and choosing a destination when needed. It also supports Finish
Normal Case. Holding a key does not repeatedly switch tabs or create duplicate exports.

**Up Arrow** brings the composer to the foreground, opens **Preview**, and focuses the export
button so the export shortcut can follow immediately. It works from the associated image viewport
or composer controls, including with the native pop-out window on another monitor. A minimized
composer window is restored. This binding takes priority over the viewer's previous-image action
while the composer is active; text editors retain ordinary Up Arrow cursor movement. The existing
Preview tab shortcut remains available. Change **Activate window and open Preview** under Keyboard
Shortcuts → Report Composer to choose another key.

After switching away from Weasis, clicking an image restores its viewer selection and keyboard
focus, including numpad shortcuts. Docking reactivation directs focus to the selected image canvas;
it does not leave keyboard focus on the surrounding viewer panel.

Find these actions under **Keyboard Shortcuts → Report Composer** to customize them. Tab and
export-button tooltips show the current bindings. Custom bindings without Cmd/Ctrl leave text
typing alone. Shortcuts are inactive in other windows, dialogs, and menus. Windows/Linux use
Ctrl+Alt+E because Ctrl+Shift+E already opens the docking panel list.

### Spine form keyboard shortcuts

Hover over a cervical, thoracic, or lumbar level, or the Alignment / Degenerative changes section,
to target it without clicking. A blue outline marks the target, and the footer shows the available
keys or the pending choice. These shortcuts
operate the existing form controls and use the same draft saving and training capture.

| Keys, pressed in sequence | Action at the hovered level |
| --- | --- |
| B / P / E / A | Toggle bulge / protrusion / extrusion / annular fissure |
| V | Toggle ventral epidural lipomatosis |
| C, then numpad 1 / 2 / 3 | Mild / moderate / severe canal stenosis, where available |
| L or R, then numpad 1 / 2 / 3 | Left or right foraminal stenosis severity |
| F or H, then L / R / B | Facet arthrosis or posterior-element hypertrophy: left / right / bilateral |
| C / L / R / F / H, then numpad 0 | Clear that choice |
| D, then numpad location numbers, then Enter | Choose protrusion/extrusion locations |
| T | Focus the level's free-text field |
| Escape | Cancel a pending choice, or leave a composer text field |
| Cmd+Z (Ctrl+Z on other platforms) | Undo a keyboard field edit, unless intervening edits changed that section |
| Cmd+Enter (Ctrl+Enter on other platforms) | Add Selected Findings |

Hover over **Alignment** and press **S** to toggle **Straightening** in cervical or lumbar forms.
Hover over **Degenerative changes** and press **S** to toggle **Spondylosis** in any spine form.
Press S again to uncheck it. Existing level selections are preserved when toggling spondylosis;
straightening uses the existing alignment rules. The thoracic form has no straightening control.
Both section shortcuts support Cmd+Z / Ctrl+Z undo and Cmd+Enter / Ctrl+Enter to add findings.

**Only numpad digits select numeric choices.** Top-row numbers retain the viewer's shortcuts,
including when focus is on a spine-form button or panel. Moving from Report text / instructions
(or another composer text field) onto a section’s controls activates its shortcuts without clicking.
Moving within a text box or its scrollbars keeps normal typing and text-editing shortcuts; click a
text box or press T to resume text entry. Left/right key-image shortcuts are not reassigned. Holding a finding key
does not repeatedly toggle it.

P and E retain the current disc location selection, initially Central, and remain mutually
exclusive. In the D picker: numpad 1 Central, 2 Broad-based, 3 Left central, 4 Right central,
5 Left subarticular, 6 Right subarticular, 7 Left foraminal, 8 Right foraminal. The first number
replaces the prior locations; subsequent numbers toggle additional locations. Enter applies the
selection; Escape cancels. An empty selection leaves the prior locations unchanged.

Moving to another level, leaving the form, or switching studies cancels pending choices. Starting
another letter command also cancels the pending choice. Adding findings or clearing the form
starts a new field-undo history. In a detached composer, hover commands also work while its image
viewer is the active window; T explicitly activates the composer to enter text.

### Shoulder form keyboard shortcuts

Hover over a tendon, a specific bursitis/AC joint row, the biceps section, or the labrum.
The blue outline identifies the target; the footer shows its shortcuts. Numeric selections use
**only the numpad**, including when Num Lock is off. Top-row digits and key-image arrows retain
their viewer shortcuts. Moving from a composer text field onto section controls activates shortcuts
without clicking, as in the spine forms. Text boxes and their scrollbars keep normal text editing.

| Keys | At a hovered rotator cuff tendon |
| --- | --- |
| Numpad 1 / 2 / 3 | Mild / moderate / severe tendinosis |
| Numpad decimal / 0 | Minimal tendinosis / clear tendinosis (preserves tears) |
| A / B / I / F | Toggle articular-surface / bursal-surface / interstitial / full-thickness tear |
| H / P / G | Toggle high-grade / at footprint / background tendinosis |
| T | Focus that tendon's Details field |

Multiple tear types can be selected. Modifiers and details require a selected tear; high-grade
requires a partial-thickness or interstitial tear. T shows a hint if tear details are unavailable.
For example, hover over supraspinatus and press A, H, P for a high-grade articular-surface tear at
the footprint; T then lets you enter measurements or other details.

Over a **bursitis row, AC joint, or long head of biceps**, numpad 1/2/3 sets mild/moderate/severe,
numpad decimal sets minimal, and numpad 0 clears that finding. Over the **labrum**, A/S/P/I toggles
anterior/superior/posterior/inferior involvement and C toggles an adjacent paralabral cyst. T in
these sections focuses the shared shoulder free text.

Escape leaves a composer text field. Cmd+Z (or Ctrl+Z) outside text undoes the last keyboard field
edit unless subsequent mouse/text edits changed that section. Cmd+Enter (or Ctrl+Enter) outside
text invokes Add Selected Findings. These commands require a hovered section. Holding a key does
not repeatedly toggle it. Adding findings, clearing the form, or switching studies resets undo.
Shortcuts also work in a detached composer while its viewer is active; T activates the composer
for text entry. Keyboard edits use the existing draft saving and finding capture.

Use the minus button in the Report Composer title bar to collapse the panel to its right-edge tab.
Reopening the tab preserves the current study draft.

Use **Pop Out** in the case header to move the same live composer to another connected monitor when
one is available. The detached window keeps every study draft, finding, and key image in place.
Use **Dock Back** to return it to the Weasis window.

## Exported Packet

Each export creates a new patient/exam/date folder without overwriting an existing packet:

```text
PATIENT - EXAM - DATE/
  TRANSCRIPTION_INSTRUCTIONS.docx
  REPORT_TEXT.txt
  KEY_IMAGES/
    KI-01 - SERIES 8 IMAGE 23.png
```

`TRANSCRIPTION_INSTRUCTIONS.docx` contains patient and exam identifiers, one continuous text block
combining the findings, selected impression text, and additional free text, plus key-image
references and embedded annotated images. `REPORT_TEXT.txt` is a plain text fallback. The
transcriptionist copies the instructions into the separately maintained, specially formatted
report template.

## Version 1 Boundaries

- The starter phrase catalog covers brain, cervical spine, thoracic spine, lumbar spine, shoulder,
  elbow, wrist, hand, hip, knee, ankle, and foot MRI, with a General MRI fallback.
- The cervical, thoracic, and lumbar spine forms can add several findings at once. Use **Other
  Finding** for anything not represented by the brain, spine, knee, shoulder, or wrist structured
  controls; both paths feed the same findings and key-image lists.
- Catalog phrases are editable workflow aids rather than diagnostic decision support. The reading
  radiologist remains responsible for reviewing the generated findings and impression.
- Drafts, unfinished form input, and key images restore when the same study is reopened.
- A capture supports multiple optional arrows.
- Export is local filesystem output. A Google Drive-synced folder handles delivery; the module makes
  no API calls during transcription export.
- The packet includes patient information, so its destination must remain within the approved
  clinical workflow.

## Phase 1: local lumbar training capture

Read and mark positive findings as usual. No per-level negative checklist is required. Capture is
local and does not call an AI service, rent GPUs, or upload scans. The status line shows background
save progress and failures. Generic free-text findings still require **Add** or **Update** to enter
the report; unfinished text is saved as editor input and must be resolved before completion.

A successful instruction-packet export also saves an immutable **completed annotation pass**.
For a lumbar case with no findings, images, or report text, the same button becomes **Finish Normal
Case** and records completion locally without creating an empty transcription packet. This marker
is a dataset workflow state, not a signed clinical report or validation of AI output. Later report
edits return the latest case to draft status; earlier completed revisions remain available.

Records live in `~/.weasis/data/report-composer/training-v1/`, independently of the chosen clinical
export folder. Each hashed study directory contains:

- `latest.json`: context, exam, findings, original shorthand, structured selection evidence, pending
  editor state, key-image associations, parser version, and annotation status.
- `revisions/<revision-id>.json`: immutable completed annotation revisions.
- `images/<sha256>.png`: captured display pixels without Report Composer arrows. Screenshot-space
  arrows and original-image coordinates are separate manifest fields.
- `dicom/<sha256>.dcm`: checksum-deduplicated local source files available from the loaded lumbar
  study when completion was requested. DICOM archiving has its own worker so it does not hold up
  draft saves or study restoration.

These are identifiable local clinical records. Patient metadata and original source files are
retained. They are not de-identified or automatically removed by this feature. The archive records
missing files and whether inventory covered the loaded study or only the active series; it never
claims that the complete original exam was available. DICOM frame indices are distinct from the
viewer's sorted slice index. Unavailable image geometry remains explicitly unavailable.

Structured selections retain their original values before report prose is generated. A small,
versioned local parser also preserves shorthand such as `T2 hyperint lesion L4 likely intraoss
hemang`: it records the T2 lesion observation separately from the uncertain hemangioma
interpretation. Unsupported text stays available for later review instead of being discarded.

For completed lumbar passes, the initial reporting convention covers canal stenosis and left/right
foraminal and subarticular stenosis at L1-L2 through L5-S1. Unmentioned scoped items may become
`no_reportable_finding` with `inferred_negative` provenance. These are reporting-convention labels,
not claims of verified anatomical normality. Drafts never infer negatives. Uncertain, limited,
conflicting, unsupported, or manually changed structured evidence blocks negative inference for
that case until reviewed. Other exams receive local draft persistence but no lumbar labels or
whole-study archive.

Key images record their finding ID and how that link was made. A fallback to the last finding is
marked as a suggestion; use the **Finding** selector to confirm or correct it. Deleting a finding
clears its key-image links. Report edits and structured-form restoration never silently retarget a
key image to a different finding.

Report capture itself collects data only. A separate optional **Lumbar level mapping · pilot**
now uses a local pretrained model to propose disc landmarks and collect explicit reader review.
It provides correction/uncertainty controls, temporary sagittal overlays, and confirmed-level
navigation to open axial series. It does not predict findings or modify reports, and its overlays
are excluded from exported key images. See the [pilot setup and data documentation](../../scripts/lumbar-ai/README.md)
for installation, the patient-level holdout, supported input, and validation limits.

## Development

This module lives on the `report-composer-v1` branch in the isolated
`~/Coding/Weasis_Report_Composer` worktree. It is separate from the `daily-reading` worktree.

Run the focused tests:

```bash
mvn -pl weasis-dicom/weasis-dicom-report-composer -am test
```

### Native preread integration test

After building the Apple Silicon OpenCV module and the Weasis dependencies, run the following
from the repository root. The test uses temporary synthetic shoulder and knee DICOMs, the native
Weasis loader and renderer, and a loopback HTTP server. It needs no API key or patient data.
The viewer canvas and patient grouping preferences are simulated. The test does not launch
the desktop app.

```bash
cd weasis-dicom/weasis-dicom-report-composer
mkdir -p target/lib/macosx-aarch64 target/test-weasis
cp ../../weasis-opencv/weasis-opencv-core-macosx-aarch64/target/classes/libopencv_java.dylib target/lib/macosx-aarch64/
mvn -Dos-name=macosx -Dcpu-name=aarch64 "-Dweasis.path=$PWD/target/test-weasis" \
  '-Dtest=*Test,AstraPipelineIT' verify
cd ../..
```

Use `-Dtest=AstraPipelineIT` alone to run just the integration test. It verifies out-of-order
responses, study-specific citations, accepted text and arrows, and invalidation after a late slice.
The test is opt-in because the native OpenCV library must match the host architecture.

### Development build

Install and launch the isolated development build:

```bash
mvn -Dweasis.arch=macosx-aarch64 -DskipTests install
./scripts/run-report-composer-dev.sh
```

The dedicated launcher uses Homebrew OpenJDK 26 to avoid the native macOS Swing accessibility
crash tracked as OpenJDK JDK-8372757. Override its runtime only when necessary with
`WEASIS_REPORT_COMPOSER_JAVA_HOME`.

The dedicated launcher uses `~/.weasis-report-composer-dev` for its singleton lock and boot log. A
distinct `report-composer-v1` profile and source ID give it separate preferences and an OSGi cache
from the daily-reading build, even though Weasis keeps those profile directories under
`~/.weasis`.

Development launch configurations load Weasis application bundles directly from this worktree's
module `target` directories. Third-party dependencies still come from the local Maven repository.
This prevents an install from another worktree from replacing Report Composer's core library and
disabling its capture shortcuts. Build the modules after source changes, then restart the app to
load the updated bundles. When upgrading from a build that predates local capture, export current
drafts before restarting; those older builds hold drafts only in memory.

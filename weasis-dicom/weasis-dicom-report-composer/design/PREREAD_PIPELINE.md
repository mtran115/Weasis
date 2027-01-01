# MRI preread worklist

Research design for Weasis Report Composer · December 31, 2026

[Try the offline review mockup](preread-review.html) in a browser. It uses two synthetic cases and a test pattern. Click **Confirm mild**, keep an image, scroll off the cited slice, return, move the arrow and see which decisions survive. No patient data, network access, persistence or export. The [native AI Review tab](../README.md#native-ai-review) supports saved Astra reads, verified 2D navigation and editable key image proposals. The cross-site worklist remains proposed.

## Current testing workflow

Use manually downloaded local DICOM folders. Open the first folder in Weasis or use **AI Review → Open DICOM folder…** in Composer to add studies. Wait for nested folders and ZIP imports to finish, verify the intended study and series in the viewer, then use **Astra MRI…** for that study. Review and sending remain separate. Each study needs its own preview and approval. The queue can run already approved studies while the reader works on another case. Portal login and downloads remain deferred.

### Phase 6A · local folder monitoring

The [MRI inbox](../README.md#local-mri-inbox) runs in the native AI Review tab. The monitor is off by default. The reader chooses one folder, with an option to include existing downloads. The reader selects one study or a batch before staging and native additive import. The scanner never calls Astra. Its temporary inventory is independent of approved jobs and portal work. Multiple studies in a ZIP appear separately.

The importer checks the selected study hash, instance hashes and frame counts in the Weasis model. Check for changes again when opening the Astra preview and before queued dispatch. Stable files alone cannot prove the acquisition is complete. Workstation testing remains pending.

### Phase 6B · unified native worklist

![Native Weasis worklist rendered with synthetic studies](preread-worklist.png)

**AI Review → Worklist…** combines the session inbox and the persistent Astra journal. The [worklist guide](../README.md#mri-preread-worklist) covers filters and controls. Group by the full study UID hash and show a short prefix. Order attempts by approval so a late completion or a review marker cannot displace the latest request. Preserve the selected study and packet when the table updates. A per-packet review flag survives restart independently of finding decisions and billing.

For inbox imports the queue stores a digest of the source instances at approval. Recheck it before dispatch and compare the monitored version with the saved read before showing or applying findings. Changed sources, incomplete downloads and older reads without a matching folder fingerprint stay out of automatic navigation while monitored. Outside the inbox, Composer checks loaded inventory and packet identity. **Open next ready** requires a unique loaded study and leaves findings hidden. Imports and navigation cannot approve a paid request.

For the workstation check, import two synthetic studies, approve each separately, switch between saved modes, confirm that the requested packet remains hidden until reveal, then mark and reopen one read. Add a series to the other folder and verify the prior version is excluded from navigation. Check review markers after restart.

### Phase 6C · local batch preparation

![Native batch picker rendered with synthetic MRI studies](preread-batch.png)

[Prepare several MRIs locally](../README.md#prepare-several-mris-locally) from the worklist. Each selection binds the loaded study, original series, exam template, MR frame count and monitored version. The picker never changes the viewport. One worker prepares a packet at a time, retains only a summary and snapshot identifiers in the list, and continues past a failed study. The batch ends when the dialog closes.

A preview rebuilds one packet against its original source and compares the inventory, request, manifest and PNGs. Each preview starts with fresh approval controls. Recheck the source after approval and use the same repeat protection, cost limits and pre-dispatch validation as a single read. There is no batch-wide approval.

For a local workstation check, load two synthetic MRIs with different templates. Prepare both while viewing a third study. Verify the preview study codes and exclusions, choose **Keep local** twice and confirm the queue and budget are unchanged. Stop a second preparation after the first study, then resume the remaining selection. Live workstation verification is pending.

### Phase 6D · watched-folder batch import

![Native import picker with synthetic downloads and simulated import completions](preread-import.png)

[Import several MRIs](../README.md#import-several-mris-from-a-watched-folder) in one session. The picker captures the ready and updated versions at opening. Each selection uses the existing staging checks. Weasis adds the selected files to DICOM Explorer without clearing the model or opening viewer tabs. Native import callbacks are consumed once. A new inventory follows each attempt before the next study can start. A staging failure invalidates the source files used by that selection, including shared ZIPs. Independent deliveries retain their settling history.

**Prepare imported…** passes only verified studies to local preparation. Match the full study hash, monitored version and frame count again against unique loaded exams and exclude active requests. Keep individual approval and repeat protections. Closing or stopping the import lets the current study finish. Stopping the monitor invalidates pending callbacks.

For a workstation check, use a synthetic mixed-study ZIP and an independent folder while another study is open. Verify the viewer stays on the current exam, only checked studies appear in DICOM Explorer, and the preparation picker includes only the matching imports. Confirm the queue remains unchanged. Native viewer behavior still needs workstation verification.

### Native integration coverage

The [native preread test](../README.md#native-preread-integration-test) loads two synthetic studies into one DICOM model with the real Weasis importer. It uses both reading modes and a local HTTP fixture that completes requests in reverse order. It checks study identity, evidence resolution, approved arrows, rejected text and the merge preview. A late slice must prevent the earlier result from being opened as current. This test covers the software handoffs. It does not assess model accuracy, live viewer behavior or portal access.

### Phase 4 · local research pilot

The [native pilot controls](../README.md#local-research-pilot) use one Java queue per Weasis data directory. This keeps the local-folder experiment inside Composer. The Python and SQLite handoff described below is a future design for portal workers. A process lock and an atomically replaced journal protect the local queue. Waiting jobs retain an approval digest and a reference to the original loaded study. Immediately before a send, Composer rebuilds that study, compares the complete inventory, ordered PNGs, request, template and reviewed manifest, then records submission intent. The queue never obtains a replacement study from the current viewport.

A restart releases unsent reservations and requires fresh review. A recorded submission without a verified completed result becomes **Outcome unknown**. The journal keeps repeat warnings when evidence expires. Two slots are shared across windows. Daily estimated reservations use the configured model costs and output cap. The optional limit starts off. Quota errors pause new sends. The queue never automatically retries a paid call.

The optional independent read locks at the first reveal in Composer. Standard and high-sensitivity results have separate decisions and reference comparison notes. These are local draft data. Only synthetic results have been exercised. Workstation testing and any approved, independently adjudicated retrospective comparison remain outstanding.

## What the reader sees

Open **Prereads** beside Compose. Each row shows site, local case identifier, exam, assignment check time, source completeness and research status. Sort by the existing worklist order. The research job never delays normal reading or changes worklist priority. **Open next** loads the original DICOM with the usual hanging protocol. Preparing other studies never steals focus or changes the active patient.

1. Scroll through the exam independently. Reveal the research suggestions when ready. Keep the full Astra read, limitations, included and excluded series and the exact snapshot available. Show an explicit warning if level numbering, laterality or coverage is uncertain.
2. Select a finding. The relevant viewport goes to the exact source frame. The wheel still scrolls through the real stack. The suggested arrow disappears on adjacent slices. **Return to citation** and **Next evidence** make it easy to compare planes. Keep the other viewports and normal windowing usable.
3. **Accept**, **Edit**, **Reject** or **Defer** each observation individually. Show the original text and confidence beside editable shorthand. The optional high-sensitivity view includes subtle candidates under **Also check**. No bulk acceptance. A user can add a missed finding using the current forms.
4. Review a tray of up to four key images. Keep, adjust, replace or skip each independently. Accepting the text never automatically approves an arrow. Rejecting a finding drops its linked image from the preview. Changing a caption, target or associated finding requires checking the image again.
5. **Apply reviewed items** shows the exact proposed additions and any conflicts with existing Composer findings. The reader confirms the same case, template, side and level before a single undoable merge. Only accepted wording and explicitly kept captures enter the draft. No auto-insertion of the raw impression, negative findings, unresolved items or research limitations. Unresolved caveats stay visible for the reader to address. Export remains the existing deliberate action. No portal status changes, signing, delivery or unattended export.

## Assignment to review

| Stage | Owner | Result or stop condition |
| --- | --- | --- |
| Discover | Local macOS agent, one connector per portal | Read open cases assigned to this reader. Check filters, pagination and login. Hold on ambiguity, reassignment or expired authentication. |
| Download | Portal connector | Fetch into a temporary file in the source inbox. Validate the archive and publish atomically. Keep originals unchanged. |
| Inventory | Local worker | Match the requested exam to the downloaded study, inspect DICOM headers and frame counts, verify completeness and build a versioned inventory. Hold conflicts for review. |
| Prepare | Weasis background importer and packet builder | Load the exact study without changing the visible viewer. Prepare the local research snapshot, exclusions, citation map and cost estimate. |
| Authorize | Reader and site policy | Only an eligible, reviewed snapshot may be sent. Everything else stays local and remains readable. |
| Read | Astra worker | Submit one approved request for structured observations, references and key-image suggestions. Record usage, duration and errors. |
| Assemble | Local Composer adapter | Validate identifiers and geometry, render shorthand and proposed overlays, bind them to this study version and display the ready state. |
| Review | Reader | Open original images, decide each item, reconcile accepted items and optionally export via Composer. |

### Portal adapters and folders

**Headless check · December 31, 2026.** Fresh, isolated Chrome sessions reached a password prompt at each site. No credentials, existing profiles, worklist data or downloads were used. Authenticated behavior and permission for scheduled access still need verification. The synthetic cases in the mockup show both proposed sources in one queue.

| Source | Scan entry and scope | Local destination | Readiness |
| --- | --- | --- | --- |
| TaylorMED / Purview | [Site root](https://taylormedmri.purview.net/), selected reader tag, Open cases, newest upload first | `~/DICOM_Inbox/Purview` | Existing downloader with a headless option. Verify assignment and pagination before scheduling. |
| RadLogin | [Study worklist](https://radlogin.com/pacs/study), reader and open status to be verified after login | `~/DICOM_Inbox/RadLogin` (proposed) | New connector required. Keep automatic downloads off until verified. |

**TaylorMED.** Reuse the Python utility in `~/Coding/Purview_Downloader`. It already supports visible Chrome, manual login and MFA, persistent profile, reader tag, Open cases, pagination, sequential ZIP downloads, retries and hashed checkpoints. Its `--headless` option uses that same dedicated profile. The default is a dry run. Keep the tag ID and reader name in private local settings. The supplied bookmark opens page 3. Start each scan at page 1, verify the expected tag ID and visible reader label, open status (`studyStatus=2`) and sort (`uploadDate:desc,patientName:asc`) after login and any changes to page size. Never use the page 3 bookmark as a cursor. Traverse all pages, deduplicate by stable case identity and recheck page 1 for arrivals during scanning. Treat shifting or incomplete pages as a partial scan. The current helper verifies that a tag parameter exists but does not assert its exact value.

**RadLogin.** Use a separate profile and checkpoints. Inspect the signed-in worklist with the reader first. Identify the reader field, which statuses mean pending interpretation, page controls, case ID, revision, DICOM download format and whether opening a row changes status. Prefer a supported read-only integration if available. Verify the visible reader scope against known assignments before enumerating, then verify each row. Stop if a filter resets, a row might change status or no authoritative assignment is available. A broad PACS list is never a download queue. Use a manual DICOM inbox if direct downloads are unavailable.

**Operating model.** Confirm site permission and rate limits first. Use a visible browser for each initial login and any MFA. Close that session before using its profile headlessly. Never run two browsers against the same profile. If the site permits session reuse, scan every 10 minutes while enabled. Provide **Scan now**, **Pause** and **Needs login** separately per site. An expired session pauses only that connector. Reopen its visible profile for sign-in. If the site requires interactive access, retain visible mode. Do not bypass authentication, automate MFA, use undocumented endpoints or write to the portal.

**First-run checks.** Compare a dry run to the same manually filtered worklist, including cases on the first and last pages, no results, login expiry and wrong-reader filters. Report only counts and reason codes. Take a baseline of existing assignments and let the reader choose whether to import the backlog. Default to new assignments after the baseline. Verify a second scan finds no duplicates and a newly assigned older exam is picked up even if its upload timestamp has not changed. Test a single authorized download in each inbox before enabling scheduling. Portal access and approval for external research remain independent.

The current Purview downloader hashes visible row text. Verify whether a tag alone is authoritative for assignment. Prefer an approved worklist feed or stable portal case ID and revision. Recheck assignment immediately before download, before sending and when opening a case. A missing row on an incomplete scan is inconclusive. Hold stale cases when the assignment cannot be reconfirmed. A row fingerprint is a discovery hint only. Require a reliable match before associating an archive. Flag cases with the same labels and date, changed series under an existing case and ambiguous side or exam.

Each additional connector implements listAssigned, confirmAssigned and download. Its configuration specifies portal, approved account or reader selector, open status, allowed exam types, destination root, schedule and research permission. Leave unconfigured sites disabled. A watched folder can take manual downloads, with manual assignment verification if the portal has no approved interface.

Use separate local storage areas. Preserve existing portal folder names and rules. Never use patient filenames as identifiers in the queue.

- **Originals** stay in each configured portal inbox. Validate archive integrity, paths, decompressed size, file counts and DICOM readability before promotion. Hold mixed patients or multiple studies for reconciliation. Compare expected counts with the portal manifest when available. A valid ZIP alone cannot establish exam completeness. Unknown completeness requires review.
- **Work area** under a private, unsynced application-support directory holds the local database, opaque case folders, image maps, restricted reports and decisions. Protect the database, backups and sidecars as sensitive. Keep credentials in the existing browser profile or Keychain. Use minimal logs with opaque IDs. No patient information in desktop notifications.
- **Transcription** uses the existing destination only after manual export. Never place prereads, proposed images, raw DICOM or intermediate files in the synced export folder.

### Durable handoff and recovery

Use a single local queue owner with SQLite transactions. The Python agent owns scheduling and state. The Java plugin claims work and reports results via private, versioned request and receipt files written by atomic rename. Use opaque job IDs, explicit schema versions, allowlisted paths and a unique claim token. Ignore stale receipts. A private queue avoids a remote service. Keep the current Swing controls for approving an immutable snapshot. The first implementation requires Weasis to be running for DICOM preparation and submission. Downloads may continue while it is closed. A later dedicated worker could reuse the proven renderer after comparing output to Weasis.

Track portal case, assignment verification time, study and series inventory, snapshot hash, exam template, approval hash, model, prompt and schema versions, request ID, usage, status, reason, retry time and review history. Separate intake, research and review states so local reading is always possible.

- **Deduplication** uses site, authoritative case ID, StudyInstanceUID and versioned content digest over sorted SOP instances, frames and file hashes. Detect matching studies across folders before charging. Flag conflicting identities for reconciliation. Do not merge cases on name or date.
- **Updates** create a new version when late series or changed pixels arrive. Expire old approval, mark results stale and retain historical decisions separately. Never silently move accepted items to a new study version.
- **Recovery** reconciles files and receipts on restart. Retry safely interrupted downloads with backoff. Record a submission intent before a paid call. A timeout or process crash after dispatch becomes **Outcome unknown**. Reconcile locally before an explicit retry. Never promise exactly-once billing. Cache validated results so regenerating shorthand or moving arrows costs no additional request.
- **Controls** start with two simultaneous Astra jobs across all windows, a configurable daily budget, a per-exam estimate and a pause switch. Reserve estimated spend for in-flight studies. Report actual usage when returned. The sample lumbar case took 765 seconds and cost about $1.21. Two slots at that same latency could finish roughly nine studies per hour before overhead. Measure by site and exam before scaling.
- **Retention** currently includes five-day packet pruning. Protect active and pending review snapshots from that cleanup within the site-approved retention period. Store durable review references separately. On expiry, show unavailable evidence and require revalidation against originals. Never resend just because an old packet expired.

## Astra research and shorthand

Reuse `AiPacketSources.research`, `AstraStudy.prepare`, `AstraPreview`, `AstraRead` and `AiReports`. Today's collector depends on a loaded Weasis DICOM model. A file watcher cannot directly substitute for that model. The inbox checks the imported inventory on completion. A future unattended workflow must also establish source completeness. Wait for the exact requested study and template. Preparation must never rely on whichever viewer happens to be selected.

Keep the original structured response immutable. Expand the schema from narrative findings to atomic candidate records. Each record has a local ID, original statement, concept, anatomic site, side or level, **confidence**, **severity if described**, uncertainty, measurements, citations and optional target points. Distinguish unspecified, inapplicable and unknown. Validate each citation against this exact request. Store any malformed result separately for troubleshooting. An empty list, failed read or incomplete study never means a normal examination.

**High-sensitivity research instruction**

> Include plausible subtle abnormalities supported by visible evidence, even when uncertain. Separate these from stronger observations. Give the observation, location, confidence, explicit severity when available, supporting frame IDs and any important competing explanation or limitation. Leave severity unspecified when the evidence does not establish it. Do not manufacture findings or fill a quota. For up to four particularly informative images, select a cited view and identify one target point if you can localize it.

| Raw research observation | Review action | Accepted wording |
| --- | --- | --- |
| Possible supraspinatus tendinosis, medium confidence, severity unspecified | Reader inspects source and selects **Confirm mild** | Mild tendinosis of the supraspinatus |
| Same observation | Accept the uncertainty as written | Possible supraspinatus tendinosis |
| Same observation | Reject or defer | Nothing added |
| Mild bilateral neural foraminal narrowing | Accept | Mild bl NF stenosis |
| Shallow posterior disc bulge | Accept | Disc bulge |
| Grade 1 anterolisthesis | Accept | Anterolisthesis |

**Confidence and severity are separate.** The mild shortcut is an explicit reader judgment. Keep a separate indication of the original uncertainty, including for later auditing. Never infer severity from model confidence or upgrade a possible tear to a definite tear. Preserve negation, side, level, measurement and conditional numbering. Require a reader choice for conflicts.

Use local rendering by exam. Start with `LumbarShorthand` and `ShoulderFindingBuilder`. Prefer existing structured form selections when mapping is unambiguous. Otherwise offer editable text. Group and deduplicate by anatomy, concept and laterality. Preserve existing handwritten text. Record corrections as proposed local phrase preferences for approval. Keep prior instructions and patient examples out of external requests. No automatic change in diagnostic thresholds from accept/reject history.

### Personalization from prior reports

The [local preference study](PREREAD_PREFERENCES.md) records the first aggregate analysis of original transcription instructions, completed Word reports and matched Weasis key-image references. The best spine overview candidate was generally a sagittal T2 near the stack center. Use full-stack position and actual anatomy before series or image number. Favor distinct, well-supported evidence for the remaining views.

The [first implementation](../README.md#personal-preferences-in-ai-review) runs in the research workflow. Source reports and voting history stay local. Check ranking, phrasing, uncertainty, negation, laterality and severity against independently reviewed studies before drawing conclusions.

## Key images and native navigation

Target **two to four** distinct useful images per study. Allow fewer, including zero, when the evidence is weak or redundant. Request citations and optional points with the original read. Choose distinct findings first and a second plane where it adds information. Render arrows locally so there is no second image transfer or generated substitute for the source.

Phase 2 keeps the human series and image description in the manifest. During preparation Composer binds each frame ID to the original source and PNG using SHA-256 digests. A completed read has a private map beside the packet, bound to the manifest and structured answer. No source UIDs, file paths or map entries are added to the request. The table describes the intended pipeline records. The local version uses digests in place of raw identifiers and stores image decisions in the draft editor state.

Selecting a row or changing the citation resolves the original frame. The ordinary 2D viewer handles scrolling and the **Return** button jumps back. The temporary overlay uses the viewer transform. **Edit / keep…** opens the verified native matrix at its research windowing, independent of viewport crop or zoom. Clear or replace the arrow and save to stage it. An image needs an accepted caption and a separate image approval. Applying rechecks every kept image before adding any wording or captures. The instructions field supports text undo. Images are removed separately from Key Images.

| Private record | Contents |
| --- | --- |
| Snapshot | Job, study version, template, inventory hash and packet hash |
| Frame | Packet ID, StudyInstanceUID, SeriesInstanceUID, SOPInstanceUID, zero-based source frame index, rows, columns, orientation, spacing and PNG digest |
| Proposed image | Finding ID, cited frame ID, optional target x and y in normalized PNG coordinates, reason for selection |
| Decision | Observation ID, disposition, edited wording, reader action, image decision, corrected source coordinates, timestamp and applied draft ID |

Resolve the exact source reference in the selected study, even for reversed sorting, duplicated instance numbers and multiframe MR. Use the frame index rather than a display index. If identity or geometry fails validation, disable the jump and arrow. Offer a manual capture. Legacy packets lacking a reliable map retain the existing PNG evidence view.

For original-matrix PNGs with verified orientation, map normalized endpoints to zero-based column and row using x × (columns − 1) and y × (rows − 1). Reject nonfinite or out-of-range values. Keep the arrow in source pixels, transform it through the viewer's rotation, flip, zoom, pan and aspect correction, and place its tail locally. Reuse `ImageReference`, `SourceArrowPlacement`, `ArrowAnnotationDialog`, `CaptureGeometry` and `KeyImageCapture`. Bounds validation cannot confirm the anatomy. Let the reader reposition or replace the target. Never bake an unreviewed overlay into the original DICOM or exported packet.

## Research boundary and verification

Only synthetic or institutionally approved de-identified studies enter the initial research workflow. Keep the existing per-packet approval, external sending disabled by default and the exact reviewed bytes bound to approval. Automated discovery and local staging can proceed independently. A future unattended research lane needs a separately authorized source and validated de-identification process, eligibility checks for each version, spend limits and auditability. Any doubt returns the job to local review.

- OpenAI's [vision limitations](https://developers.openai.com/api/docs/guides/images-vision/#limitations) caution against specialized medical interpretation and precise spatial localization. Its [service terms](https://openai.com/policies/service-terms/#9-medical-use) describe the medical-use boundary. Keep this unvalidated experiment separate from clinical interpretation. Clinical use would require a separate institutional, clinical and regulatory assessment.
- Header removal alone does not establish de-identification. Assess burned-in content and recognizable anatomy under the approved process. See [HHS guidance](https://www.hhs.gov/hipaa/for-professionals/special-topics/de-identification/index.html). A failed pixel check or unclear authorization blocks sending.
- If PHI is involved, OpenAI requires an applicable [API business associate agreement](https://help.openai.com/en/articles/8660679-getting-a-business-associate-agreement-for-the-openai-api) before processing. Verify actual organization, model, endpoint and [retention controls](https://developers.openai.com/api/docs/guides/your-data/) separately. Setting `store: false` alone does not establish zero retention. A BAA alone does not validate the model for MRI interpretation.

## Delivery order and tests

1. **Native review · implemented locally.** Use synthetic shoulder and lumbar results in a native Composer panel with the network off. Test study switching, undo, rejected and deferred items, edited uncertainty, template changes, closing, reloading and duplicate application. Confirm an untouched study exports no AI content.
2. **Exact evidence · implemented locally.** Synthetic tests cover the frame map, native jumps and editable proposals. For workstation validation, exercise duplicated numbers, reverse ordering, multiframe, rotation, flipping, anisotropic pixels, reslicing, off-image coordinates and mismatched study versions. Require zero wrong-study or wrong-frame jumps in the test suite. Existing saved packets still open.
3. **Portal intake · deferred during folder testing.** When resumed, run a dry scan of the authorized Purview workflow. Exercise expired sessions, incorrect filters, reassigned cases, pagination gaps, partial ZIPs, multiple studies, duplicate downloads, late series and restart. Compare the background inventory to interactive Weasis. No external AI calls.
4. **Approved research pilot · software implemented locally.** Synthetic tests cover queue handoff, changed snapshots, timeout, restart after submission, quota exhaustion, unavailable evidence and duplicate approval. Start with an approved retrospective set of lumbar and shoulder exams, including normal and difficult cases. Record an independent read before revealing AI results. Compare standard and high-sensitivity prompts against independently adjudicated findings. Track missed findings, extra candidates per study, severity and side errors, target accuracy, correction time, elapsed time and cost. Review disagreements independently. Acceptance rate alone cannot establish accuracy.
5. **Expand deliberately.** Verify the actual portal list, folder routes and assignment rules, then repeat the intake checks per site. Keep the current manual Composer workflow available whenever the queue is unavailable.

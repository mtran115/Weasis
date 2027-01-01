# Key images and transcription preferences

Local exploratory analysis, 2026-12-31. The [first implementation](../README.md#personal-preferences-in-ai-review) uses these patterns to rank key images and prepare editable shorthand in native Weasis. Synthetic tests cover the implementation. Prospective reader evaluation is pending.

## Spine overview

The most consistent first spine key image was **a sagittal T2 near the center of the stack**. In 1,962 matched spine packets with images, 1,888 included such a view somewhere and 1,815 put it first. A slice near the stack center is a candidate for a midline view. The stored positions cannot establish anatomical midline.

| Exam | Instruction packets | With key images | Sagittal T2 first, among packets with images | First pick near center, among matched sagittal T2 first picks |
| --- | ---: | ---: | ---: | ---: |
| Cervical | 1,444 | 1,428 | 1,335 (93.5%) | 921 / 928 (99.2%) |
| Lumbar | 1,364 | 1,344 | 1,259 (93.7%) | 805 / 830 (97.0%) |
| Thoracic | 190 | 134 | 126 (94.0%) | 89 / 92 (96.7%) |

“First” means KI-01 in the exported order. With one-based display position i and recorded stack size N, use `abs(i − (N + 1) / 2) ≤ 1`. This gives three candidates for an odd stack and two for an even stack. Of the 1,850 matched sagittal T2 first picks, 1,551 landed on the central slice or central pair, and 1,815 landed within the window.

| Observed stack | Most frequent first pick or pair | Count in that group |
| --- | --- | ---: |
| Cervical, 9 images | 5 | 410 / 467 |
| Cervical, 13 images | 7 | 132 / 191 |
| Cervical, 15 images | 8 | 125 / 167 |
| Lumbar, 11 images | 6 | 170 / 218 |
| Lumbar, 12 images | 7 | 104 / 133 |
| Lumbar, 15 images | 8 | 98 / 114 |
| Lumbar, 18 images | 9 or 10 | 101 / 103 |
| Thoracic, 13 images | 7 | 21 / 27 |

Series numbers can break ties within a known protocol. For instance, the matched cervical sagittal T2 group with series 3 favored image 5 in 218 of 269 packets. Lumbar series 2 varied across protocols, with image 7 in 74 of 269, image 5 in 62 and image 10 in 41. Never assume that the same series number on a different scanner has the same role.

### Retrospective check

For each region, split by study date at the 80th percentile, keeping ties together. Use the earlier 1,472 matched first picks to find the most frequent image number by region (cervical 5, lumbar 6, thoracic 7). In the later 378, among those already known to start with sagittal T2, the fixed number plus or minus one covered 233 (61.6%). The center window covered 372 (98.4%), comprising 186 of 189 cervical, 167 of 170 lumbar and 19 of 19 thoracic picks.

This measures agreement with a historical choice conditional on the sequence. It does not test the ability to select a series, identify anatomy, localize a finding or read an MRI. The analysis used the same archive to explore the pattern and check it by date. Recheck prospectively, including off-center acquisitions and unfamiliar protocols.

## Additional views

- **Lumbar.** Of 951 packets with a second view, 876 used a sagittal view second. Of 413 matched packets with at least three images, 240 began with three sagittal T2 references sharing the series number and description. In 230 of those 240, the second and third positions bracketed the first. Consider flanking slices when both add evidence. Display order alone cannot assign left or right.
- **Cervical.** Of 729 packets with a second image, 519 explicitly labeled the second view axial. Another 129 lacked a recognized plane label. Favor an axial view at the pertinent level when supported.
- **Thoracic.** 118 of 134 packets with images included just one. A single useful overview is often sufficient.
- **Shoulder.** 419 of 622 first views and 579 of 591 second views were labeled coronal. 511 of 622 packets with images used two or three.
- **Knee.** 202 of 300 first views were labeled sagittal. Of 195 second views, 110 were sagittal and 59 coronal. Use the finding to guide the second view.

## Weighting and evaluation in Composer

1. Keep full study review independent of image preferences. Match the requested exam, series, sequence and orientation using the current study. Exclude localizers, incomplete stacks and ambiguous geometry from automatic center ranking.
2. Compute position on the complete ordered source stack before any sampling. Retain references to the original frames. Packet order, DICOM instance number and display position can differ.
3. For the first spine overview, give a strong preference to the central sagittal T2 candidates. Compare neighboring slices for actual midline anatomy and image quality. Prefer the view that illustrates the relevant finding when it conflicts with a historical favorite. Use series and image frequencies only as a secondary preference within a matching protocol.
4. For remaining slots, favor distinct, well-supported findings and complementary views. Allow fewer than two when appropriate. A preferred overview alone supplies no arrow location. Only propose an arrow on an independently localized cited finding. Keep manual review, replacement and dismissal in Weasis.
5. The current local history uses the first image in the final spine export to adjust the next matching stack’s center preferences. For the pilot, measure how often the reader keeps the overview, moves to a neighbor, changes series, or rejects a target. Keep these metrics separate from diagnostic agreement. Do not change model confidence, severity, coverage or report inclusion based on these weights.

## Transcription style

Use the original instruction field as the primary style reference. The exported text mixes typed wording and form-generated phrases. Explicit reader preferences take priority.

- Across 2,998 spine packets, 2,130 contained “disc bulge” and none used the word “shallow.” 120 contained “anterolisthesis” and none used the pattern “grade [value] anterolisthesis.” Retain the source wording and any grade for review.
- The existing spine form expands bilateral neural foraminal stenosis. Keep the requested “mild bl NF stenosis” when those qualifiers are present. Avoid using form frequency to override the reader's preference.
- In lumbar packets, “endp” appeared in 71 and “endplate” in 7. “hyperint” appeared in 23 and “nonspec” in 15. These are candidates for context-specific phrasing.
- In shoulder packets, 386 of 624 used “supraspinatus tendinosis,” including 165 with “mild supraspinatus tendinosis.” Keep uncertainty and severity independent. The reader decides whether to confirm a suggested severity.
- In 955 candidate instruction-to-report pairs, median lumbar length was 18 words in the instructions and 126 in the finished findings section (315 pairs). Cervical medians were 19 and 141 (345 pairs). The finished text includes additional template and negative findings. Avoid importing those sentences into shorthand.

## Sources and limitations

- Read local transcription exports recursively under Daily_MRI_xray. Across 4,725 files, 4,696 distinct sets of header fields remained. Collapse identical text and ordered references within each header. Exclude all 15 groups with conflicting versions. This leaves 4,681 packets, 4,324 with selections and 8,969 ordered image references. These are packet counts, not unique patient counts.
- Classify recognizable exam titles and series descriptions using literal region, plane and sequence markers. Ambiguous labels may be missed. The text exports contain image numbers but no reliable stack sizes. Match completed Weasis revisions by patient ID, birth date, accession, study date and exam description, then require the same ordered series numbers, descriptions and image numbers. Use only unambiguous position and size data. This yielded 2,912 matched packets across all exams. No anatomical labels were inferred from pixels.
- Of 9,144 Word entries in the r folders and their archives, 5 yielded no usable body text and 3,229 repeated normalized text. Of the remaining 5,910 documents, 3,132 passed a screen for an MRI header, author name, and findings and impression headings. Pair by normalized export stem, exam and date, discarding ambiguous matches. These are exploratory matches. No claim of individual authorship or exact phrase alignment is implied.
- The note contains aggregate observations only. No source reports, patient identifiers, individual image files or matching keys belong in the project or the AI prompt.

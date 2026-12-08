# Optional hierarchy metadata v1

Knowledge packs can link a matched passage to its chapter, section and nearby source-supported prerequisites. The extension adds optional `hierarchy` metadata to each record in `sources.json`. It does not change passage text, source IDs, physical PDF pages, ZIP members, format versions, encryption or licence envelopes.

## Structure

```mermaid
flowchart TD
  D[Document source] --> C[Chapter]
  C --> S[Section]
  S --> SS[Subsection]
  SS --> P[Original passage IDs]
  S --> T[Table / figure / procedure node]
  T --> R[Original page and passage IDs]
  S -. related_ids .-> Other[Related section]
```

[JSON Schema](hierarchy.schema.json) describes the shape. Runtime validation also checks graph and source relationships. An example pack and invented source records are in `examples/hierarchy/`; they contain no real machine specifications.

A hierarchy object has `version: 1`, the existing `source_id`, `total_pages` and ordered `nodes`. Each node contains:

| Field | Meaning |
| --- | --- |
| `id`, `parent_id` | Source-local identity and parent; document root has a null parent |
| `kind` | document, chapter, section, subsection, paragraph, table, figure or procedure |
| `title` | Navigation label, separate from factual evidence |
| `page_start`, `page_end` | Inclusive **physical** bounds of linked content, starting at1; not a guarantee of complete section coverage |
| `status` | publisher, reviewed or candidate |
| `origin` | bookmark, manual, heading, numbering, typography, OCR or legacy |
| `passage_ids` | Direct references to original passages; no duplicated body text |
| `related_ids` | Optional same-source links, at most8 per node |

Parent and sibling relationships follow the tree; related links do not trigger traversal. Tables, figures and procedures may have typed nodes linked to the original page and passages. Existing figure-to-passage associations still supply diagrams. This stage does not infer table cells, regenerate figures or reconstruct procedure steps. Existing chunks can contain several paragraphs; the builder does not claim that every chunk is one original paragraph. A paragraph node is available for explicitly reviewed mappings.

IDs are source-local, but passage links must point to the same source. Parents precede children, so cycles and missing parents are rejected without recursion. Duplicate IDs/assignments, unknown versions/fields, invalid ranges, cross-source links and invalid evidence labels are rejected. Child and passage ranges must fit their parent. Limits:8192nodes/source, depth12 including root,100000links/source,1MiB encoded hierarchy/source and4MiB/pack. Reference validators require integer JSON representations. The structural JSON Schema cannot express all graph, byte or aggregate constraints; runtime validation remains authoritative.

## Evidence and extraction

The existing PDF extractors supply bookmark ancestry. Builders preserve those paths and mark them `publisher`/`bookmark`. This means the path came from source metadata. It is **not** authenticated publisher identity, a correct-structure certificate or proof that a passage answers a question. `reviewed` is also a producer claim; pack integrity checks do not independently establish its truth.

Numbered/title-like headings without bookmarks remain flat `candidate` nodes. Missing numbered levels are not fabricated. Repeated paths in nonadjacent runs get different node IDs. Large fonts, bold text, centering and whitespace can suggest headings, but table headers, warnings, running headers and numeric specifications share those features. No automatic font/layout-based approval is enabled. Scanned pages retain physical page identity; OCR uncertainty remains subject to source-page review. Existing quality reports continue to flag omitted/sparse pages and layout concerns.

A private layout inspection of the1212-page JCB manual found only13bookmarks;23sampled pages contained84large-font candidates under a simple1.35×median-size diagnostic. Rendered review showed that bold warning/table/variant labels also carry essential context. These counts establish neither detector precision nor paragraph hierarchy. No manual text or images are distributed with this change. Source SHA256:21e3ce02b3fc34345b9449330ee5d540dc3e75a897aa3806d22ee57cf96e3897.

The Android extraction adapter now retains multiple bookmarks on one page. Previous-page context remains until the actual current-page heading is encountered, matching the Python approach. An unmatched bookmark is not silently inserted into technical prose. Reviewed-text exports that lack reliable origin information remain candidates on rebuilding.

Primary API references: [PyMuPDF outlines](https://pymupdf.readthedocs.io/en/latest/document.html#get_toc), [text spans and extraction](https://pymupdf.readthedocs.io/en/latest/app1.html), [font flags](https://pymupdf.readthedocs.io/en/latest/vars.html), [PdfBox-Android text stripper](https://github.com/TomRoush/PdfBox-Android/blob/master/library/src/main/java/com/tom_roush/pdfbox/text/PDFTextStripper.java).

## Retrieval

```mermaid
flowchart LR
  Q[Question] --> L[Global lexical search]
  L --> M[Primary passages in existing order]
  M --> H[Validated parent links]
  H --> B[At most2 whole parents /2000characters]
  B --> C[Existing whole-passage context planner]
  C --> A[Local model and retained source references]
  L -->|No suitable passages in strict mode| N[No model call]
```

Linux Beta keeps global lookup and its existing scoring. Only `publisher` or `reviewed` child/ancestor paths can append parent passages. Candidates, unrelated siblings, related-link graphs and entire subtrees are not automatically expanded. Parent text is not copied into the index or treated as an answer. Primary results stay first; duplicates are removed. A hard extra budget allows at most2whole passages and2000characters including metadata overhead. Existing explicit-identifier constraints also apply to added passages. Model overflow drops complete parent passages and rebuilds citations from the actual retained set.

Python indexes group chunks by source once to avoid rescanning the entire collection for every document. Hierarchy is validated on opening and indexed lazily for use. There is no persistent derived index, cloud dependency, embedding download or new runtime dependency.

The published Android change emits the optional metadata and tests compatibility; it does not switch Android chat retrieval to the desktop prototype. Linux Beta integration is tested locally. The portable Python core and frozen validation reference are reviewable separately from the unpublished full desktop UI. Phone deployment and stable promotion remain separate decisions.

## Validation and adoption decision

The frozen invented English/Russian set has8cases, including2existing no-answer controls. It is a mechanics test, not independently validated manual accuracy evidence. Primary outcomes stayed unchanged for all8cases. Required parent links available to context increased from1/10 to10/10. The Linux Beta baseline already had its separate explicit-code guard; these no-answer results are not a hierarchy improvement.

The small example grew from1877 to2429compressed bytes:552bytes extra. Hierarchy metadata was2590uncompressed bytes. Measured in-memory construction was about1.4ms lexical versus3.0ms with hierarchy validation/indexing. Median warm search was about0.019ms versus0.028ms with parent expansion. These host timings exclude model inference and archive IO. Python peak allocation rose by approximately5KiB for this tiny fixture; it is not total process RSS.

A separate invented5000-passage/601-node fixture used136992compact metadata bytes. Under Python allocation tracing, lexical construction took approximately331ms with11.7MB peak traced allocation; hierarchy validation/indexing took approximately79ms and420KB extra traced peak. These are separate construction measurements, not persistent-memory totals, phone results or battery measurements. Raw results and scope are recorded with the benchmark.

Tests cover shared Python/Kotlin acceptance/emission, legacy Android reading, malicious graph/range/type/link inputs, encrypted licence/decryption round-trips, final passage IDs, candidate handling, nested/irregular headings, missing bookmarks, tables and scanned physical-page preservation. Native Linux Qt/local Qwen0.6B CPU confirmed that parent originals enter the prompt, missing F99 skips inference, and the known80Nm test answer/source references survive reopening. The small model did not include every supplied precaution in its short answer; adding context does not guarantee its use or technical correctness.

Recommendation: retain the optional mechanism in Linux Beta. It supplies missing source context at bounded cost without changing primary ranking. Broader independent manual questions and Android device validation are needed before stable promotion or a general quality claim. No new release number or unrelated UI redesign is included.

## Compatibility and migration

- Old packs without hierarchy retain their existing behavior; no conversion is required.
- New ordinary builders emit optional source metadata after final passage IDs are assigned. Old readers ignore the extra source field and optional `page_end`. If automatically inferred hierarchy exceeds capacity/depth limits, builders omit that optional navigation and record `hierarchy_review.status: omitted` in the existing preparation report; original content remains usable. Explicitly supplied malformed hierarchy is rejected.
- Plain format1 and existing encrypted source strings keep their formats. Hierarchy travels inside `sources`, so metadata is confidential in encrypted packs and covered by existing integrity/encryption. Existing licences and packs are not rewritten.
- Rebuilding/re-encrypting creates a different artifact and uses the existing normal licence/fingerprint rules. Do not copy a licence to a different encrypted file or edit signed/encrypted archives in place.
- Illustrated packs keep their existing page/figure fields. Optional hierarchy parsing in Linux applies to source records, but this stage’s automatic writer path targets ordinary text/OCR packs; automatic figure extraction and illustrated recipe migration are not included.
- Future hierarchy versions require explicit support; malformed or unknown hierarchy is not silently trusted. Original PDFs, source hashes and reviewed content remain authoritative.

# Lexical retrieval improvements

Linux Beta uses local lexical search. No embedding model, network connection or pack conversion is required.

Russian question words such as «где» and «какой» no longer contribute to matching. Russian negation, restrictions, conditions and units remain searchable. Existing English tokenization is unchanged.

A question explicitly naming one short fuse or fault/error code requires that literal code in the passage or its source heading. For example, “Where is fuse F13?” cannot retrieve a passage containing only F12. The filter runs before the result limit. Page/figure descriptions and other search hints cannot supply the required identity. Leading zeros, letter scripts and hyphen presence remain distinct; common hyphen glyphs are equivalent.

This conservative guard covers one explicitly labelled code with one to four letters and one to six digits. Unlabelled numbers, multiple codes, ambiguous model/code queries and shorthand ranges retain ordinary lexical retrieval. It does not infer aliases, translate identifiers or verify that a matching passage answers the question. Strict mode returns no references without calling a model when no candidates remain. Flexible mode retains its outside-knowledge flag.

## Reserved-question validation, 8 December 2026

One fixed candidate was compared with the frozen pre-change Linux engine. The reserved set contains all92 original question groups in XQuAD’s Construction, Geology, Chloroplast and Immune_system articles, in both English and Russian:184 cases. These question groups were excluded from the preceding hybrid-search experiment. Ground truth comes from the original human-annotated answer spans, checked against the source paragraphs. Each language searches its244-paragraph portion of the488-paragraph bilingual corpus. This evaluates paragraph retrieval, not generated-answer correctness or technical-manual safety.

| Measure | Before | After |
| --- | ---: | ---: |
| English correct paragraph in first3 |92/92 |92/92 |
| Russian correct paragraph in first3 |82/92 |84/92 |
| English correct paragraph ranked first |88/92 |88/92 |
| Russian correct paragraph ranked first |78/92 |78/92 |
| English median search |0.157ms |0.163ms |
| Russian median search |1.826ms |1.297ms |

No formerly successful first3 case was lost in either language. Five alternated timing repetitions per question were used; these are host measurements, not phone or battery results. Index construction was approximately22–28ms for each language in this run. No new index/cache format or dependency was introduced. Broader memory, battery and hardware measurements remain unverified.

The small two-question gain supports retaining this narrow change in Beta. It does not establish a general accuracy improvement across manuals, languages or models. The fixed hybrid experiment performed worse overall, so semantic search and reranking are not enabled.

Invented regression tests additionally cover nearby unknown codes, English/Russian labels, leading zeros, hyphens, metadata-only matches, result limits, strict no-model/no-network behavior, flexible provenance, whole passages and saved chat references. All43 desktop tests pass. A native Qt check using a local Qwen0.6B CPU model correctly rejected missing F13, answered the invented F12 location and retained the source after reopening. The model omitted an inline citation marker; the app’s separate numbered source reference remained visible. Generated text still needs scrutiny.

Dataset provenance: [XQuAD revision7d30520](https://github.com/google-deepmind/xquad/tree/7d30520c717524000f0d9d2f9c10a069acd9d285), CC-BY-SA4.0. No dataset text, source manuals or model weights are bundled by this change.

## Tree-routing development decision, 9 December 2026

A finite local comparison used an unchanged four-page illustrated manual pilot, 24 newly phrased English development questions (21 answerable), source-checked passage references and one local Gemma E2B CPU bundle. This is a small same-author development set, not independently validated manual accuracy or a full-manual/phone benchmark. Language work was excluded.

| Policy | All required source references available |
| --- | ---: |
| Current global search with bounded parents | 19/21 |
| Restrict to a lexically selected branch | 18/21 |
| Lexical branch preference plus global fallback | 20/21 |
| One LLM branch call plus fallback, strict JSON parsing | 20/21 |
| Same recorded LLM outputs with Markdown-fence normalization | 21/21 |

The normalization result is a post-hoc diagnostic on the same recorded outputs, not new independent evidence. Six of 23 route calls returned fenced JSON; all 23 became structurally valid with that harmless formatting removed. Unknown explicit fuse F99 skipped routing/answer inference. Unsupported topical questions are not automatically proven unanswerable by lexical matching.

An additional model call took median 1.55 seconds excluding initial loading. Four paired answerable native checks retained more required evidence for one case, but complete source-backed answers stayed 3/4 in both arms: the model still omitted the requested identifier despite receiving its source. A fifth no-hit control passed in both. Estimated combined warm route-plus-answer median was 7.01 seconds versus 4.93 seconds for baseline answers; routes were measured in a separate phase, so this is not a controlled end-to-end speed claim.

Do not enable always-on LLM routing from this evidence. Preserve global fallback; hard branch restriction lost a successful cross-variant comparison. A cheap branch preference is promising but needs fresh broader questions and actual answer validation before adoption. Conditional model routing remains a separate candidate for difficult cases, not a proven default.

Preparation priorities: exact variant/component records and original diagram links; source-bound shared warnings/prerequisites without unnecessary repetition; careful evidence/image relevance and coverage reports. Two existing fuse rows each around 600 characters share 572 original introductory characters. Native whole-passage context replanning occurred repeatedly; any future factoring must preserve full original conditions, source ownership and existing code guards. More available context did not guarantee the model would use it.

An invented 5000-passage fixture showed approximately 74ms index construction without tracing and 9ms median warm search; under allocation tracing the index peak was about 12.4MB. Host Python only, not Android/RSS/battery. Current chat constructs Search for each question. Safely reusing a verified derived index is worth testing separately, with invalidation on pack/content/collection/lock changes and bounded memory; no cache or ranking change is enabled here.

Primary research context: [RAPTOR](https://arxiv.org/abs/2401.18059), [NavTree](https://arxiv.org/abs/2610.06902), [PageIndex](https://github.com/VectifyAI/PageIndex). Their datasets, retrieval algorithms, readers and deployment assumptions differ from DataEater; reported results are not transferred to this app.

## Required context and diagram priority

Linux Beta now supports explicit [hierarchy-v2 required evidence](HIERARCHY.md#explicit-required-evidence-linux-beta-extension-v2).
Global lexical search and its exact-code guard still establish primary matches.
Reviewed source-local dependencies are then grouped with each match; shared originals
are sent once. Whole-group character selection and model-overflow replanning preserve
required conditions together. If the last group cannot fit, no unsupported fact-only
answer is generated. Existing version1 optional-parent retrieval is unchanged.

New answer diagrams distinguish the highest-ranked retained primary figure from
supporting pages. Supporting pages start collapsed and load on expansion. Roles,
retained references and original pack identity survive reopening. Ranking a diagram
first is not a technical-accuracy certificate or model vision. This is a tested
mechanics improvement, not evidence that the earlier small JCB study now establishes
general answer accuracy or that LLM branch routing should become the default.

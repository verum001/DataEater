# Small-model improvement study — 7 October 2026

On-phone comparisons completed for the listed bundles; final corpus/release checks are recorded with the stable backup.

## Implemented changes

- Replay bounded complete user/model turns using LiteRT-LM native role templates.
- Bind memory to each saved chat and database identity. Failed, incomplete and
  no-answer turns are excluded; general answers never become database evidence.
- Expand an ambiguous follow-up search using its previous question.
- Cache token frequencies and postings once; BM25 weights actual corpus rarity,
  length and heading matches. Unicode letters and technical identifiers work.
- Give smaller-context models less history/reference text. Keep whole passages:
  an oversized passage asks for a larger model or builder review rather than
  silently cutting a number or warning.
- Database answers use temperature 0.1; general chat 0.4. These are defaults,
  not a guarantee that a small model will follow every constraint.
- LiteRT callback messages are deltas; append them without suppressing repeated
  text. Cancel native generation when the coroutine is stopped.

## Does the database need AI optimization?

Not routinely. Good original text needs extraction preservation, coherent chunks,
accurate pages and relevant retrieval. The builder previously discarded short
heading blocks including their body, and merged passages from unrelated pages.
Those deterministic bugs are fixed in builder 0.3.0. Existing databases still open;
rebuild them to receive the preservation fixes.

Use optional reviewed exports for damaged OCR, broken columns or tables. Ask the
large LLM to repair extraction, not summarize, add knowledge or infer diagrams.
Check corrections against the PDF. Better wording cannot make a 360M model a
reliable technical authority. Numbers, negation and unsupported questions must
be tested separately. Neither a valid page marker nor a citation proves accuracy.

Explicit short user declarations may be retained beyond the recent-turn window, within the same bounded budget. Legacy general-chat turns can replay; old database turns without a stored database identity are excluded. Qwen 0.5B/0.6B manual imports use an inline history fallback because native replay failed recall in the tested conversions.

`inspect` now reports oversized/repeated passages; these diagnostics are review
hints, not an automatic accuracy score. No document upload or LLM API is added.

## Reproducible phone comparison

Research APK uses `com.dataeater.app.research` and an independent data directory.
Opt-in ResearchModelTest uses invented values and eight cases: Paris, supplied
machine-code recall, recall after twelve intervening turns, rail pressure, a filter follow-up, oil-pressure causes,
prohibited compressed-air cleaning and missing coolant-cap torque. It records
raw answers, backend, load time, answer time and errors. Production chats and
existing installed model files are not read or modified by this test.

Synthetic results are limited to this phone and these cases. They cannot establish
universal model compatibility or aviation/maintenance accuracy.

## Primary references

- [Android package-scope optimization (experimental)](https://developer.android.com/topic/performance/app-optimization/optimize-specified-packages)
- [LiteRT Kotlin conversation API](https://github.com/google-ai-edge/LiteRT-LM/blob/main/kotlin/java/com/google/ai/edge/litertlm/Conversation.kt)
- [LiteRT configuration and initial messages](https://github.com/google-ai-edge/LiteRT-LM/blob/main/kotlin/java/com/google/ai/edge/litertlm/Config.kt)
- [Qwen 3 1.7B conversion](https://huggingface.co/litert-community/Qwen3-1.7B)
- [Qwen 2 0.5B conversion](https://huggingface.co/litert-community/Qwen2-0.5B-Instruct)
- [SmolLM 2 360M conversion](https://huggingface.co/litert-community/SmolLM2-360M-Instruct)

Pinned revisions, exact byte counts and SHA-256 digests are in ModelCatalog.
Gated downloads such as Gemma 3 1B/270M require account approval and are excluded
from the simple anonymous download flow. GGUF files are not LiteRT bundles.

## Results and download decisions

| Bundle | Final document checks | Observed answer time on this phone | Decision |
|---|---|---|---|
| Gemma 4 E2B, 2.01 GB | All five document checks correct; code recall and Paris correct | 1–2.5 s | Recommended; add exact tested bundle |
| Qwen 2.5 1.5B, 1.60 GB | All five document checks correct; memory and Paris correct | 2–4.5 s | Keep compact option |
| Qwen 3 1.7B, 0.98 GB | All five document checks correct | 2–3 s | Add compact option for simpler questions; identifier instruction fixes initial invented explanation, earlier corpus iteration appended a contradictory refusal; final structured corpus check passed |
| Qwen 3 4B, 2.66 GB | All five document checks correct; memory and Paris correct | 4–6.2 s | Keep larger option |
| Nemotron 3 Nano 4B, 4.13 GB | Standalone pressure correct; repeated conversations returned empty answers | 20.6 s for pressure | Excluded after multi-turn test |
| LFM 2.5 1.2B | Recall and Paris work; contradictory refusals and missed cleaning prohibition | 1–2.5 s | Exclude from document download list |
| Qwen 3 0.6B | Inline recall works; refused supplied facts and repeated refusal text | 1–11 s | Exclude |
| Qwen 2 0.5B | Inline recall works; missed prohibition and invented 1000 N·m torque | 0.7–1.5 s | Exclude |
| SmolLM2 360M | Confused 12-month fuel and 6-month oil intervals; earlier run invented a torque | 2–15 s | Exclude |
| Qwen 3.5 0.8B | GPU load exceeded six minutes; CPU invented torque and repeated units | CPU 1–16 s | Exclude; manual profile CPU only |

Untested larger conversions (LFM 2.6B, Phi-4 Mini, Qwen 3.5 4B and Gemma E4B)
are deferred from the simple download list; this is not a claim that they fail.
Unsupported GGUF-only options are removed from the picker. Existing files are
preserved, and their profiles still apply to manual imports. Failed experimental
files were kept outside the normal model folder during testing.

Shorter native instructions removed irrelevant advice in the tested Gemma/Qwen
answers and reduced prompts from roughly 500–970 to 260–670 characters. The
subject of a follow-up is also included explicitly because very small conversions
may ignore native history. Repetition suppression was a streaming bug: baseline
Qwen printed page 1 when supplied page 11. Append-only deltas preserve repetition;
legitimate repeated text must not be removed as a display workaround.

Sub-billion models can follow supplied facts but still invent a value when the
answer is absent. Clear evidence plus an abstention test matters more than size
or publisher benchmarks. An optional LLM cleanup cannot solve this behavior.

## Full manual findings

Synthetic checks hid a corpus problem: table-of-contents entries and isolated
formula fragments outranked explanations. Contents listings are now excluded from
answer evidence. English plural normalization connects “strokes” to “stroke”.
The builder preserves PDF paragraph blocks and publisher bookmarks, including
parent headings. A subsection can be found through its parent topic; this metadata
is indexed but not inserted as answer facts. Structured lists can retrieve up to six
whole passages within the same input budget. Index construction runs off the UI
thread, and initialization remains busy until the database/session is ready.

The final FAA rebuild uses untouched text, original PDF page positions and source
fingerprints. Publisher-aware review exports preserve all original export text.
No AI rewrite or cloud upload was used. The original database remains separate.
On-phone corpus reports record actual chunk count, index/search timings, references,
Ohm’s-law and four-stroke answers, and a successful question after cancellation.
All four retained bundles answered both final manual questions correctly and
answered Paris after cancellation. Gemma E2B and Qwen 1.5B are preferred. An
earlier Qwen 1.7B corpus iteration appended a contradictory refusal; the final
structured corpus check passed. This small sample does not establish reliability
for other questions: check answers against the cited manual.

Nemotron passed isolated pressure requests but its full multi-turn run produced
empty answers. It is now excluded from downloads. The app reports an empty answer
as a failed/incomplete turn with a recovery message rather than saving a blank
successful answer. Its CPU-only profile remains for already installed files.

## Final validation

The new FAA database contains 7,842 passages from two PDFs and 1,173 text-bearing
pages. Original page positions and text are preserved; the previous database is
untouched. Cached search medians were 11.2–11.5 ms across the four model runs.
Index construction took 1.59–1.73 seconds on this phone and runs off the UI thread.

Release build and lint completed: 247 JVM tests passed; lint reported no errors
and 36 existing warnings. All nine builder test scripts passed. The isolated
phone tests and reports stay with the private development backup. These results
cover one vivo V2453A running Android 16, not all Android hardware or technical
questions. No repository upload was performed.

A signed-release launch check caught a Kotlin/AndroidX class-access failure in partial dependency optimization. Release optimization is disabled for 1.2.0, and the unshrunk signed release is checked independently on the phone. Runtime retrieval and inference improvements are unaffected.

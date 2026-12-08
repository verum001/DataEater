# Stage 1 result — retain lexical search

Frozen before evaluation: PROTOCOL.md. Eight technical/scientific XQuAD articles, 184 independently human-annotated question groups, 552 language cases. All 240 paragraphs in each language retained as distractors, plus eight explicitly fictional technical passages. Supplement: 16 manually authored table/procedure/specification cases and eight no-answer controls; independent review of those labels is pending. This is a technical encyclopedia retrieval benchmark with a small manual supplement, not a representative service-manual acceptance set. All source/answer offsets and passage identities validate. Expected references come from upstream human annotations; no claim of a new independent audit of every adapted case or all possible alternative supporting passages.

## Host retrieval quality

Recall@3 is the fraction whose annotated passage is among the first three results. Each native/cross-language row has 184 cases; translations reuse groups.

| Query → corpus | Lexical | Hybrid MiniLM | Hybrid DistilUSE |
| --- | ---: | ---: | ---: |
| English → English | 98.37% | 100.00% | 59.78% |
| Russian → Russian | 89.67% | 66.30% | 42.93% |
| Russian → English | 21.20% | 21.74% | 20.11% |
| Synthetic manual supplement (16) | 75.00% | 75.00% | 81.25% |

The English gain is below the predeclared five-point improvement gate; Russian performance falls substantially. The tested fixed fusion/model/windowing configurations fail acceptance. These results do not reject all multilingual embeddings, alternative pooling or all hybrid methods. No tuning or reranking was added after seeing these scores. Across the three human-annotated scopes, Recall@3 is69.75% lexical,62.68% MiniLM hybrid and40.94% DistilUSE hybrid. These are descriptive dependent language cases, not independent samples.

All eight no-answer controls returned candidates with both methods. **Candidate retrieval does not determine answerability.** Neither method may label those candidates as verified answers. The experimental backend stays disconnected from chat; existing generation/source guards remain unchanged. The supplementary negative labels still require an independent reviewer, but the result plainly supplies no abstention success.

## Host costs

Desktop Intel Core i5-9400, Linux x86_64, approximately 16 GB physical RAM, JDK25, ONNX Runtime1.23.2 CPU, two intra-op threads. Each query timed three times in alternating arm order; table gives p95 of per-query median wall times. Indices built once per model/language, following model load. See raw results for all samples; filesystem/model pages may be warm. No model-size or phone-speed claim.

| Scope | Lexical p95 | Hybrid MiniLM p95 | Hybrid DistilUSE p95 |
| --- | ---: | ---: | ---: |
| English | 0.36–0.38 ms | 3.29 ms | 9.66 ms |
| Russian | 1.94–1.98 ms | 11.26 ms | 13.01 ms |
| Russian → English | 0.69–0.81 ms | 10.17 ms | 11.75 ms |

All hybrid scopes exceed the provisional three-times relative latency gate, despite small absolute host times. Model load: MiniLM128 ms, DistilUSE442 ms. English/Russian indexing: MiniLM4.23/18.36 s, DistilUSE13.40/18.77 s for248/240 passages. These are host observations, not extrapolated Android timings.

Vector payloads: MiniLM380,928/368,640 bytes, DistilUSE507,904/491,520 bytes for English/Russian. A persisted cache adds112 bytes per index; the main benchmark used memory only. Weight files are23,026,053 and135,336,307 bytes; DistilUSE also needs1,574,912 bytes of Dense parameters, plus vocabularies/manifests. The measured JVM-process RSS samples range about462–638 MiB, and process lifetime high-water samples about535–694 MiB. These include the JVM, lexical indices, native runtime, allocations and prior model runs. They are **not per-model incremental RAM, retained-memory measurements or Android peak PSS**. Host heap snapshots are in the raw report. No phone, battery or thermal test was run because no device was connected; the native harness is prepared, not validated on hardware.

## Verification and recommendation

Twenty independent Python/tokenizers/ONNX reference vectors agree with Kotlin token IDs and normalized output within1e-4, including English, Russian, numerical/Unicode and multi-window cases. This verifies the implemented recipe on the host; it does not validate the full-window adaptation against a human retrieval criterion or guarantee native Android output equivalence. Cache corruption, identity changes, protected/default no-disk behavior, limits, cancellation, lazy reuse and exact source objects have regression tests. Full test/build/lint outcomes are recorded in VERIFICATION.md.

**Do not make hybrid retrieval the default.** No production dependency, model download, database migration, version change or UI switch is introduced. This PR is a research baseline and negative-result implementation. A future candidate would need a new frozen comparison, independently reviewed service-manual/no-answer examples, a validated answerability policy and real Android resource measurements. Do not keep adjusting this exposed test set to manufacture a gain.

Machine-readable summary: host-summary.json; all case rankings/timings: results/host-2026-12-08.json; host environment: results/host-environment.json; exact source/model hashes: provenance.json and tools/retrieval/models.lock.json.

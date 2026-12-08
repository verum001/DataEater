# Stage 1 protocol — frozen before retrieval evaluation, 8 December 2026

Lexical search remains the production default. No changes to database schemas, extraction, hierarchy, diagrams, action packs, generation prompts or evidence decisions. The hybrid implementation is a candidate-retrieval experiment; semantic similarity cannot certify an answer. It is not connected to chat.

## Data and independent reference answers

Use all 240 original English paragraphs and all 240 professionally translated Russian paragraphs from the pinned XQuAD snapshot. Select all 184 original human-annotated questions in these eight technical/scientific articles, before examining retrieval outputs: Nikola Tesla, Computational complexity theory, Steam engine, Oxygen, Apollo program, Packet switching, Prime number, Force. Evaluate each as English→English, Russian→Russian and Russian→English (552 cases, 184 question groups). Each expected passage and answer span comes from independent upstream human annotations; verify exact offsets and SHA-256. These are paragraphs from technical encyclopedic articles, not service manuals. Do not equate retrieval success with answer correctness or claim full manual coverage.

Add two original, explicitly fictional technical manuals (eight passages, 16 questions with exact terms/paraphrases/numbers/tables/headings/procedures and eight no-answer controls). Supplementary labels are source checked by their author, not independently reviewed. They are reported separately and cannot establish the independent manual acceptance gate. No copyrighted service manuals are included. Keep CC BY-SA 4.0 dataset material distinct from Apache-2.0 code/fixtures.

All translated versions share a question group. Do not count them as independent questions. No expected answers, labels or questions enter document preparation, embeddings or indexes. No training or fine-tuning. These public data may have appeared in model pretraining; no contamination-free claim. This is a retrieval adaptation, not official XQuAD QA evaluation.

## Fixed methods

Baseline: unchanged current SearchEngine. Candidate: equal-weight reciprocal-rank fusion, constant 60, top 30 from each branch, exact dot product of L2-normalized embeddings, deterministic ties. No threshold tuning, query expansion, reranker or question-specific logic. Compare two optional pinned CPU ONNX qint8 models: all-MiniLM-L6-v2 (English control, 384 dimensions) and distiluse-base-multilingual-cased-v2 (50-language candidate, 512 dimensions). Complete disjoint token windows, including CLS/SEP in mean pooling; DistilUSE then its original Dense+tanh. This windowing is an experimental deviation from the upstream truncation recipe, not a validated model recommendation. Preserve complete original chunks/citations. More than 16 windows or other input failures trigger lexical fallback, never partial semantic indexing.

## Metrics and provisional promotion gates

Report Recall@1/3/10, MRR@10 per scope, and all ranks per case. Supplementary no-answer controls measure candidate-return rate (not answer accuracy). Any returned candidate is not proof of answerability. Hybrid must not be used by chat until a safe evidence/abstention policy is separately validated.

Provisional quality gate: ≥5 percentage-point Recall@3 improvement over baseline overall, no native-English drop >2 points, ≥5-point Russian/cross-language gains, and no increased no-answer candidate-return rate. Bootstrap or further claims must cluster by original question ID. No reranking without a predeclared subsequent comparison demonstrating benefit.

Provisional device gates: warm p95 ≤200 ms and ≤3× lexical, incremental peak PSS ≤160 MiB, indexing ≤30 seconds per 1,000 passages, derived vectors ≤8 MiB, no unexpected background work. Measure model load, index build, query embedding+search, warm lexical, vector cache size, host heap and process RSS separately. Host RSS includes JVM/runtime and is not Android PSS; end samples are not peaks. Phone/battery/thermal measurements require a connected device and controlled foreground/screen/power state. No energy claim from wall time.

## Storage and failure behavior

Lazy index on first experimental query, sequential embeddings, two intra-op threads, one inter-op thread, ≤4,096 passages and ≤8 MiB vectors. Larger corpora fall back entirely to lexical. No mandatory model or model download; runtime is research-only. Cache is off by default, memory only for protected packs; opt-in plain-pack derived cache is application-private, content/model/recipe keyed, bounded and checksum checked, atomically replaced. No plaintext passages/queries in cache, no decrypted content or private keys in logs. Corrupt/missing cache rebuilds; invalid vectors/model files fall back. Cancellation does not publish an incomplete index.

## Release decision

Retain lexical unless all gates pass on independent references and actual Android hardware, including source/abstention regression tests. A desktop candidate gain is insufficient. Report failures and pending independent review plainly; do not promote or alter versions/releases during this stage.

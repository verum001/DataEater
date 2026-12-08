# Experimental local hybrid retrieval — Stage 1

**Keep lexical search as the default.** The first frozen desktop comparison failed its quality and relative-latency gates. Hybrid search is an executable research backend, not a chat option or a verified-answer mechanism. No database format, version number, source citation, generation policy or normal chat path changes.

## Existing path inspected

`DatabaseReader` checks package limits, source/passage identifiers, integrity and, for protected packs, licence/decryption before handing unchanged chunks to `RagEngine`. `DatabaseCollection` namespaces IDs for several packs. `SearchEngine` tokenizes, caches lexical postings, scores body/heading matches and preserves original chunks. `RagEngine` retrieves whole passages and fits them to the model budget; `ChatResponder` handles no suitable context without inventing a sourced answer. A positive lexical or semantic match itself does not prove that the passage answers the question. Existing source/crypto/grounding tests remain necessary.

The benchmark uses legacy text fields. No hierarchy, diagrams, actions or extraction changes are included.

## Implementation

`engine/experimental/HybridSearchEngine` accepts a local embedding provider, builds vectors on first use and fuses lexical/semantic ranks with fixed reciprocal-rank fusion (k=60). Exact bounded top-K vector scanning avoids adding an ANN runtime for this small experiment. It returns the original `Chunk` object; no rewritten text or model-generated references. The corpus identity includes ordered source/chunk IDs, text, page, heading, navigation text, model and recipe. Bounds are 4,096 passages, 8 MiB vector payload, 16,000 characters per input and 16 complete token windows. Exceeding a bound or provider failure falls back to the full lexical engine; no partially indexed corpus is presented as complete. Cancellation discards partial construction.

The optional ONNX CPU provider is **only in the research build**, with two CPU threads. Production APKs have no ONNX dependency or embedding download. A separately prepared local directory is required. Model/recipe and all component hashes are pinned; there is no app-side network code. The adapter implements the BERT WordPiece recipe for the two pinned models, complete disjoint token-window mean pooling and, for DistilUSE, its Dense+tanh layer. This full-window recipe differs from upstream truncation and is part of the experimental identity. Twenty Python/tokenizers/ORT reference cases test EN/RU tokens, numerical text, Unicode, empty and multi-window inputs against Kotlin. That is host-runtime parity, not Android native validation or a guarantee for every tokenizer input.

Derived cache is optional and off by default. Protected packs must stay memory-only. A caller opting in for plain content supplies a dedicated application-private directory. The cache stores vectors, not queries or plaintext; schema/shape/key/size/checksum/unit-norm checks reject damaged files. Writes use temporary files, fsync and rename; cancelled/incomplete indexes are not published. Pruning keeps at most two configured vector budgets plus small headers in this dedicated cache. Vectors still reveal semantic information; do not export them or treat them as encryption. The current experiment is not wired to pack-opening UI, so no protected pack is persistently indexed.

## Models investigated

| Candidate | Relevant properties | Decision |
| --- | --- | --- |
| [all-MiniLM-L6-v2](https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2) | Apache-2.0, English, 384 dimensions; pinned qint8 export 23,026,053 bytes | English control only; not recommended for Russian |
| [distiluse-base-multilingual-cased-v2](https://huggingface.co/sentence-transformers/distiluse-base-multilingual-cased-v2) | Apache-2.0, 50 languages, 512 dimensions after Dense; qint8 export 135,336,307 bytes, plus tokenizer/Dense | Tested multilingual candidate; poor retrieval in this configuration, not recommended |
| [multilingual-e5-small](https://huggingface.co/intfloat/multilingual-e5-small) | MIT, 384 dimensions, requires query/passage prefixes and its own compatible tokenizer; 512-token input limit | Plausible future candidate, not downloaded/tested or accepted as an Android recommendation |

[ONNX Runtime Android deployment](https://onnxruntime.ai/docs/tutorials/mobile/deploy-android.html) supports a local Java/C++ inference path; its runtime is MIT. A compile-successful adapter is not proof of phone performance. [MediaPipe TextEmbedder](https://developers.google.com/edge/litert/libraries/task_library/text_embedder) is another documented on-device API, but arbitrary embedding exports are not interchangeable with its supported model format. No runtime/model replacement was necessary for the production engine.

Model choices/hashes: `tools/retrieval/models.lock.json`. Fixed design and acceptance gates: `benchmarks/retrieval/PROTOCOL.md`. Results and limitations: `benchmarks/retrieval/REPORT.md`.

## Reproduce

The checked-in benchmark is offline and includes its own attribution/licence. From a configured Android build environment:

```sh
python3 tools/retrieval/validate_benchmark.py
./gradlew :app:testResearchUnitTest
./gradlew -PdeviceTestBuildType=release :app:testReleaseUnitTest :app:assembleRelease :app:lintRelease
```

Those unit checks do not download models. The two optional native-model tests skip unless their environment is configured. To perform the actual model comparison, create an isolated Python environment and install `tools/retrieval/requirements.txt`, then explicitly obtain the pinned model exports:

```sh
python tools/retrieval/prepare_models.py --download --output /absolute/local-models
export DATAEATER_RETRIEVAL_BENCHMARK="$PWD/benchmarks/retrieval"
export DATAEATER_EMBEDDING_MODELS=/absolute/local-models
export DATAEATER_RETRIEVAL_REPORT=/absolute/raw-host.json
./gradlew :app:testResearchUnitTest --tests '*OnnxParityTest' --tests '*RetrievalBenchmarkTest' --rerun-tasks
python3 tools/retrieval/report.py --benchmark benchmarks/retrieval --raw /absolute/raw-host.json --output /absolute/summary.json
```

The initial explicit model acquisition uses the internet; inference/indexing/search after preparation do not. Existing `.dataeater` users need neither these files nor this experiment. `--input` in prepare_models.py instead imports already acquired local files. Binary hashes and the exact manifest identity are verified against the source lock.

To regenerate the benchmark, acquire `xquad.en.json`, `xquad.ru.json`, and `CC-BY-SA4.0.txt` at the revision in provenance.json from [XQuAD](https://github.com/google-deepmind/xquad); run prepare_benchmark.py with `--upstream`, `--revision` and `--output`. Its outputs must match the checked-in JSON hashes. `parity.py` regenerates reference vectors from the original tokenizer JSON and prepared local models; it never consumes benchmark labels.

## Android validation still pending

`RetrievalDeviceTest` is opt-in and accepts only an isolated `.research` application. Seed its own `files/retrieval-stage1/` with corpus.json, questions.json, models.lock.json and prepared `models/minilm` / `models/distiluse`. Set `runRetrievalStage1=true`, select `embeddingModel`, and target this test only. It writes one device report under that same test-owned directory and reads no owner chats/packs. Do not overwrite an existing research installation or change power settings without preserving its state. The benchmark runner records model load, index/search times, sampled PSS/native heap, phone/OS, temperature, plug state and charge counter. PSS snapshots are not peak RAM; charge changes on a plugged phone are not a battery-impact measurement. A controlled unplugged energy/thermal study and broader manual validation are separate, still unrun checks. The host result already rejects default promotion.

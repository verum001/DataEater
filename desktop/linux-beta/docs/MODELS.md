# Local CPU model checks

Gemma4E2B is a tested candidate for further Linux Beta use on a six-core Intel i5-9400 with16GB RAM. The GPU is not required for this checked CPU bundle. This is a local development result, not a general model-quality certification.

Use the CPU-capable `gemma-4-E2B-it.litertlm` from [LiteRT Community](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm), linked by [Google's runtime guide](https://developers.google.com/edge/litert-lm/models/gemma-4). The older `-gpu` file tested locally reports GPU-only text support; filenames alone are not capability checks.

Checked artifact:

- Repository commit: `2e12bfd869b2962984f97a1f2a26807316d534cc`.
- Size:2588147712bytes, approximately2.59GB on disk.
- SHA256: `181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c`.
- Runtime: pinned `litert-lm-api0.20.1`, CPU4threads,2048context,384output limit, Short reply,temperature0.2.

Add the downloaded model under **Settings → Models → Add local model**, then select it below the composer. Use **CPU** as the backend. Model weights remain external to the source distribution. A filename match does not establish that another download has the checked contents.

## Measured result on this computer

| Exact tested bundle | Peak test-process RAM | Median warm answer time |
| --- | ---: | ---: |
| Qwen3 0.6B mixed-int4 |3.06GiB |9.67seconds |
| Gemma4E2B CPU-capable |1.50GiB |5.05seconds |

Warm times exclude the first model call and two no-hit controls. The three warm generated responses ranged7.62–10.20seconds for Qwen and4.63–5.81seconds for Gemma. First engine load was2.21 versus3.36seconds; first complete answer16.25 versus9.25seconds. Peak process RAM includes Qt, runtime, file-backed weights, pack text/images and temporary caches; it is not model-only memory or total system use. The larger file using less resident memory in this check is a property of these exact bundles/runtime paths, not a rule about parameter counts.

Four generated answers used identical JCB pilot reference prompts. Same-assistant source-based review found all four Gemma answers supported, including abstaining on an omitted value. Qwen had one supported, one partial and two incorrect/unsupported answers. Two additional no-hit controls skipped inference in both runs; they test the app guard, not model accuracy. Required common context was retained for both models and no overflow retry occurred. Native model selection, streaming, separate page references, original diagrams and saved-chat reopening passed.

The cases were previously exposed development questions, with one sample per model/case. Model blocks were not counterbalanced; a model download overlapped the baseline run, and OS file caching was uncontrolled. Outputs differ in length and tokenizer, so wall latency is practical responsiveness rather than controlled decode throughput. No GPU, phone, battery, broad Russian-query or image-understanding result is claimed. The app supplied text; displayed diagrams were not sent as vision inputs. No application source changes, automatic default change, release or stable promotion were required.


## GGUF on Linux Beta

Add a single-file `.gguf` instruction/chat model through **Settings → Models → Add local model**. Select it below the composer just like LiteRT-LM. Under **Download models**, choose **GGUF · CPU**, enter a repository/model name and press **Search**. Search returns at most35recent repositories per request; use an exact repository to find an older release. Only an explicit download fetches weights. LiteRT-LM files and existing selections remain supported; no default is changed.

The first GGUF backend is text-only CPU inference with four threads and2048context. GPU selection applies to LiteRT-LM; GGUF always uses CPU and records that in benchmark results. Use Automatic prompt format unless the model card specifically requires an override. Split GGUF files, separate vision projectors and models without a suitable chat template are outside this build's scope. Different architectures/quantizations may need a newer runtime; a `.gguf` extension alone does not establish support. Stop is cooperative; loading/prefill can finish a native call before cancellation takes effect.

The actual compatibility check used [official Qwen3 0.6B GGUF](https://huggingface.co/Qwen/Qwen3-0.6B-GGUF), revision `23749fefcc72300e3a2ad315e1317431b06b590a`, file `Qwen3-0.6B-Q8_0.gguf`,639446688bytes, SHA256 `9465e63a22add5354d9bb4b99e90117043c7124007664907259bd16d043bb031`. This is an Apache2.0 model, external to the source distribution. It is installed in the local external model folder for manual selection, not selected automatically.

Native Linux Beta checks passed for streaming reference answers, source/diagram cards, saved-chat reopening, Stop and subsequent Russian response, a real switch to Gemma's LiteRT-LM backend and back, the native file chooser, the format catalogue, a mixed-backend benchmark and the file-review caller using an invented PDF. Offline inference starts no service and downloads no additional weights. These are integration checks, not broad model recommendations.

This Qwen bundle still omitted procedure conditions and invented a missing technical value in the exposed JCB diagnostic. It is **not recommended for dependable manual answers**. GGUF does not by itself improve a model's knowledge or grounding. The Gemma CPU result above remains the stronger small local trial on these exposed cases. No causal speed/memory claim about GGUF versus LiteRT-LM is made: the tested Qwen bundles use different quantization, packaging and execution paths.


## Gemma E2B: GGUF versus LiteRT-LM on this computer

A fresh Linux Beta comparison on the same i5-9400/16GB computer used the existing CPU LiteRT bundle above and [Google's QAT4bit GGUF](https://huggingface.co/google/gemma-4-E2B-it-qat-q4_0-gguf). Four separate native app processes ran in LiteRT/GGUF/GGUF/LiteRT order, after downloads completed. Each ran the same six exposed JCB questions with CPU4threads,2048context,384output limit and temperature0.2. Logical source/user messages were identical; embedded templates differ. Model-only context was closed between processes; owner profiles/defaults were preserved.

| Measure | Gemma LiteRT-LM | Gemma QAT Q4_0 GGUF |
| --- | ---: | ---: |
| File size |2.59GB |3.35GB |
| Peak app-process RAM |1.50GiB |4.44GiB |
| Median warm complete answer |5.07s |6.99s |
| Median warm first streamed text |3.03s |3.87s |
| Median first engine load |3.37s |0.85s |
| Median first complete answer |9.28s |13.18s |

GGUF loaded faster. For ongoing reference chat, LiteRT-LM gave faster answers and used about one third of the process RAM, with no observed quality disadvantage. **Continue using the LiteRT Gemma CPU bundle as the preferred tested candidate for this computer.** No model was selected automatically.

Both passed the four generated answer-quality checks in both rounds, including refusing to invent an omitted value. These are four previously exposed questions per backend, not eight independent examples; repeated outputs were identical. Two further no-hit controls in each round skipped inference and are app guards, not model accuracy. All20required common-context links across the four runs were retained, no context-overflow retry occurred, and sources/diagrams/saved-chat reopening passed. Grading was by the same assistant against source paragraphs, without independent review; this is not broad reliability evidence.

Each warm median uses six responses across two fresh processes, excluding first generated calls and no-hit controls; ranges4.62–5.82s LiteRT and5.58–9.41s GGUF. RAM includes Qt/runtime/weights/file-backed pages/source images/caches. OS caching was uncontrolled; first load does not mean cold disk startup. Different output lengths/tokenization and quantization/training/conversion bundles prevent attributing the result solely to file format. No GPU, battery, phone or vision result is claimed.

Checked GGUF file: `gemma-4-E2B_q4_0-it.gguf`,3349516256bytes, SHA256 `fa401b55b07ee70a54c6dae3903c783a6e65064312529ea57175cb5f8dec6634`, Google repository revision `675cff42a74c774d6cb76f76d8eacb49b48c9b93`; runtime `llama-cpp-python0.3.38`, CPU. The model weights are retained externally for manual selection. No vision projector is needed for these text tests, and chat images are not passed to either text-model test path. This build required no compatibility code change.

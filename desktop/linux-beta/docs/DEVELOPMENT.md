# Development and Android compatibility

Run tests with:

```sh
QT_QPA_PLATFORM=offscreen .runtime/bin/python -m unittest discover -s tests -p 'test_*.py'
```

The GUI is Qt Widgets. UI updates stay on its main thread; a serial worker handles model inference, builds, downloads and file actions. No listening web server is started. Profiles live under `$XDG_DATA_HOME/DataEater` or `DataEater_beta` (normally `~/.local/share/`). Large model files are referenced in place rather than copied.

Stable and Beta have separate source folders and Python environments. Their common starting snapshot is deliberate. Develop experimental changes in Beta, test there, then review a focused patch before promotion. Do not replace Android or stable source wholesale. No version changes or publication happen automatically.

Compatibility boundaries:

- Keep `.dataeater` archive members, fingerprints, page/source IDs and encrypted licence envelopes compatible. `tests/illustrated-vectors.json` is the same invented13case fixture used by Android/Python preparation tests.
- Declarative pack definitions supply the chat interface and `files.review` tool configuration. No pack ID/name selects implementation behavior. Pack/model text cannot execute code or grant permissions.
- Filesystem adapters remain platform-specific: Linux uses directory descriptors, no-follow opens and `renameat2(RENAME_NOREPLACE)`; Android uses its guarded local/SAF implementations.
- Context planning drops complete history messages and whole passages. Rebuild citations/diagram references from the final retained passages; never cut a passage to fit.
- Public regression fixtures use invented documents. Native local CPU checks also include a private four-page source-reviewed JCB pilot; the manual and derived private pack are not bundled. A successful answer is not general accuracy evidence.

The builder Python source is included as a recorded snapshot; see BUILDER_SNAPSHOT.json. Its only initial Linux-specific API patch allows an optional extraction callback in review export so the desktop can reuse offline OCR while retaining original page markers and fingerprints. Future fixes should be compared with the independent builder before updating both channels.

Runtime references: [LiteRT-LM Python API](https://developers.google.com/edge/litert-lm/python), [Qt for Python](https://doc.qt.io/qtforpython-6/). Exact installed versions are pinned in requirements.lock.txt. No model weights, runtime wheels, user data, original manuals or signing keys belong in the source tree.

## GGUF backend

`Engine.generate` dispatches validated `.gguf` files to the direct `llama-cpp-python0.3.38` CPU adapter and `.litertlm` files to the existing runtime. The serial worker owns loading/generation/closing; Stop sets a cooperative event and never destroys a native context from the UI thread. One model context is resident at a time; switching formats closes the previous one. Python modules remain imported. Model loading and native prefill can delay Stop until the current native call returns.

The GGUF adapter uses four CPU threads, mmap weights,128token batches,2048context and up to768output tokens. Automatic/Embedded uses the model's embedded immutable-sandboxed Jinja chat template, passing `enable_thinking=False`. Missing templates are rejected rather than silently falling back to Llama2; Legacy ChatML is an explicit override for models whose cards require it. Unsupported architectures/templates produce errors. No remote tokenizer, custom Python model code, GPU offload, vision projector or split-model support is enabled.

Count the fully rendered special-token prompt before inference, reserve the requested output, then pass exactly those token IDs to llama.cpp. A `ContextBudget` exception follows the existing whole-history/whole-passage replanning path, rebuilding citations and diagram references from retained evidence. The runtime cannot silently shorten this input to fit. Strict no-hit skips either backend. Normal chat, file review and benchmarks share the same interface. Benchmark JSON rows and text tables record the actual runtime/backend; the legacy report-level `backend` field remains the user's LiteRT preference.

Catalogue search selects a format and lists actual matching files at pinned HF commits. Selected-file metadata is fetched separately because the search endpoint omits size/LFS details. Downloads retain the8GiB model cap, staged/no-replace publication, cancellation and header checks, and verify exact size and available SHA256. Single-file little-endian GGUFv2/v3 headers are accepted for native parsing; a header/checksum is not an architecture or publisher trust guarantee.

The installed CPU runtime was built from the PyPI0.3.38 source archive, SHA256 `0570c9736b5e2a239b651da18687238eeba7fc2369dcdfd8cbb009dc1321e23f`, with CUDA/Vulkan/CURL disabled, four build jobs and host-native CPU instructions. Rebuild on the target machine; this local native library is not a portable binary release. NumPy/Jinja2/MarkupSafe/DiskCache and existing dependencies are pinned separately. See [model checks and limits](MODELS.md).

# DataEater Beta for Linux

A local AI chat app with DataEater packs and reviewed file actions. The desktop has a conversation sidebar, model/pack selectors and settings.

Version **0.2.0.2**: improvement of knowledge packs. Stable and Beta have separate source folders, launchers, chats, settings, packs and encrypted vaults. Stable and Beta are released separately.

## Open

```sh
./run.sh
```

The installed app is also available in the Linux application menu. To register a fresh checkout’s menu entry, run `.runtime/bin/python tools/install_desktop.py`.

Choose a local `.litertlm` or single-file `.gguf` text model under **Settings → Models**, then choose a pack below the message box. GGUF uses the CPU through llama.cpp; LiteRT-LM remains available. The included File sorter runs in chat. Start scans a selected folder; Confirm applies only checked suggestions. New chats start fresh progress.

[Tested CPU model and measured Linux results](docs/MODELS.md).

Features:

- Saved chats: search, pin, rename, export and remove.
- Local streaming with LiteRT-LM (CPU/GPU) and GGUF (CPU); optional OpenRouter with separate document-sharing confirmation.
- Pack import, public pack catalogue, Hugging Face model search and multiple-pack reference answers.
- Improved Russian keyword retrieval and literal fuse/fault-code matching; see the [retrieval validation](docs/RETRIEVAL.md).
- Optional [source hierarchy](docs/HIERARCHY.md) with bounded parent context; existing packs remain compatible.
- PDF/text pack creation, English offline OCR, quality reports and source-inclusive LLM review ZIPs.
- Password-encrypted publisher vaults, licence generation and separate Linux device unlocking.
- File review: automatic first-page OCR, at most15suggestions, no-overwrite confirmation, resumable per-chat progress.
- Model benchmarks, hardware/timing records, human ratings and JSON/text exports.
- Both channels read/create illustrated packs and displays original diagrams with enlargement/full-page context.

[Platform status and remaining differences](docs/PLATFORM_STATUS.md) · [Development and Android compatibility](docs/DEVELOPMENT.md) · [Security](docs/SECURITY.md)

## Setup

Debian13 is the tested system. Use Python3.11 or newer, Qt’s normal Linux runtime libraries, and Tesseract English data for OCR. Install Python dependencies into an isolated environment:

```sh
uv venv --python python3 .runtime
CMAKE_ARGS='-DGGML_CUDA=OFF -DGGML_VULKAN=OFF -DLLAMA_CURL=OFF' CMAKE_BUILD_PARALLEL_LEVEL=4 uv pip install --python .runtime/bin/python -r requirements.lock.txt
```

The GGUF dependency builds llama.cpp locally and requires a C/C++ compiler; its Python build tooling provides CMake/Ninja when needed. This is a CPU build, with no server. Alternatively use Python’s `venv` and `pip` when the system has the venv package installed. Setup downloads dependencies; ordinary local chat, pack search and OCR work offline afterwards. Catalogues/downloads and optional OpenRouter require an explicit online operation.

Original application source is Apache-2.0. Dependencies retain their own licences; see [third-party notices](THIRD_PARTY_NOTICES.md). Models and source manuals have separate terms.

AI-assisted illustrated preparation is available under Settings → Create pack → Prepare AI pack; checked illustrated ZIPs also work with Continue after optimisation. [Creation workflow](docs/CREATION.md). Search remains the existing lexical engine with bounded source context; experimental tree-routing findings are documented in [retrieval](docs/RETRIEVAL.md).


Original diagrams, searchable descriptions and reviewed required-context groups are supported in both channels. [Knowledge-pack compatibility](docs/HIERARCHY.md). Survival 0.2.0 requires this release or newer.

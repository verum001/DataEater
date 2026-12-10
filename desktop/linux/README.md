# DataEater for Linux

A local AI chat app with DataEater packs and reviewed file actions. The desktop has a conversation sidebar, model/pack selectors and settings.

Version **0.2.0.2**: improvement of knowledge packs. Stable and Beta have separate source folders, launchers, chats, settings, packs and encrypted vaults. Stable and Beta are released separately.

## Open

```sh
./run.sh
```

The installed app is also available in the Linux application menu. To register a fresh checkout’s menu entry, run `.runtime/bin/python tools/install_desktop.py`.

Choose a local `.litertlm` model under **Settings → Models**, then choose a pack below the message box. The included File sorter runs in chat. Start scans a selected folder; Confirm applies only checked suggestions. New chats start fresh progress.

Features:

- Saved chats: search, pin, rename, export and remove.
- Local CPU/GPU model selection; optional OpenRouter with separate document-sharing confirmation.
- Pack import, public pack catalogue, Hugging Face model search and multiple-pack reference answers.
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
uv pip install --python .runtime/bin/python -r requirements.lock.txt
```

Alternatively use Python’s `venv` and `pip` when the system has the venv package installed. Setup downloads dependencies; ordinary local chat, pack search and OCR work offline afterwards. Catalogues/downloads and optional OpenRouter require an explicit online operation.

Original application source is Apache-2.0. Dependencies retain their own licences; see [third-party notices](THIRD_PARTY_NOTICES.md). Models and source manuals have separate terms.

Original diagrams, searchable descriptions and reviewed required-context groups are supported in both channels. [Knowledge-pack compatibility](docs/HIERARCHY.md). Survival 0.2.0 requires this release or newer.

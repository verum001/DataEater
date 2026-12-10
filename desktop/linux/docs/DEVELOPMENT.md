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
- Native local CPU tests use an existing model and invented documents. A successful answer is not general accuracy evidence.

The builder Python source is included as a recorded snapshot; see BUILDER_SNAPSHOT.json. Its only initial Linux-specific API patch allows an optional extraction callback in review export so the desktop can reuse offline OCR while retaining original page markers and fingerprints. Future fixes should be compared with the independent builder before updating both channels.

Runtime references: [LiteRT-LM Python API](https://developers.google.com/edge/litert-lm/python), [Qt for Python](https://doc.qt.io/qtforpython-6/). Exact installed versions are pinned in requirements.lock.txt. No model weights, runtime wheels, user data, original manuals or signing keys belong in the source tree.

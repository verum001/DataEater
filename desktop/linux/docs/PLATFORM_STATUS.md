# Platform support — 0.2.0.2

Stable and Beta are separate releases with separate profiles and keys. No automatic user-data or key migration occurs.

| Feature | Android | Linux |
| --- | --- | --- |
| Models | LiteRT-LM, compatible ARM64/x86-64 devices | LiteRT-LM CPU/GPU; Beta also offers CPU GGUF |
| Knowledge packs | Plain/encrypted text; unencrypted illustrated packs | Same formats |
| Source metadata | Optional hierarchy versions 1/2, source pages, AI-written search descriptions | Same contract |
| Required context | Whole fact-and-condition groups; refuse if the group cannot fit | Same contract |
| Images | Original diagrams, enlargement/full page, saved references | Original diagrams, enlargement/full page, saved references |
| Creation | PDF/text, offline OCR, quality reports, checked AI return ZIP | PDF/text, English OCR, AI page workspace and checked return ZIP |
| Licensing | Android Keystore device identity | Password-encrypted Linux identity; separate device licence |
| File sorter | Guarded Android storage operations after confirmation | Native scoped no-overwrite rename after confirmation |

Text models search image descriptions; showing a diagram does not make the model visual. No mandatory semantic model, cloud connection or embedding download is required. Search remains lexical with bounded reviewed source context. Illustrated encryption remains unsupported and is refused.

Survival 0.2.0 requires DataEater 0.2.0.2 or newer. It contains all existing manual passage texts and five reviewed illustrated pages, not complete-manual image coverage or modernised guidance. Older Survival releases remain available.

Linux uses filesystem scopes and a desktop vault rather than Android SAF/Keystore/background services. Models and OCR can run while minimized; closing requests Stop. GPU/model/hardware support and OCR languages vary. Functional release checks are not general model-accuracy certification.

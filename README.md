![DataEater](assets/dataeater2.jpg)

# DataEater

Ask questions about a manual, open the drawing behind an answer and check the original page. DataEater runs on Android with a local model. You can also use ordinary chat, compare models or organise files with File sorter.

**[Download Android 0.2.0.5](https://github.com/verum001/DataEater/releases/tag/v0.2.0.5)** · **[Download packs](https://github.com/verum001/DataEater-Packs/releases)** · [Linux desktop downloads](https://github.com/verum001/DataEater/releases/tag/v0.2.0.2)

## Start on your phone

1. Open **Settings → Model settings → Download models** and choose a compatible LiteRT-LM model. Local chat and OCR work offline once installed. OpenRouter is optional.
2. Open **Settings → Pack settings → Download packs** to see the online catalogue. You can also import a pack, create one or install File sorter offline.
3. Choose a model and a pack below the chat box. Ask a question, expand **Sources** and tap the drawing to zoom. Select **None** for ordinary chat.

<p align="center">
  <img src="assets/screenshots/source-diagram.jpg" width="310" alt="A manual answer with five sources and a fuse panel drawing">
  <img src="assets/screenshots/model-settings.jpg" width="310" alt="Model settings with local models, AI connection and reply strictness">
</p>

*Earlier Beta screens showing a source diagram and model settings. The example answer is AI-generated. Check the original manual before acting on it.*

## How a database is organised

A database is a portable pack. A simple pack contains searchable passages. A structured pack can also record where each passage belongs and which pages, tables and drawings explain it.

```mermaid
flowchart TD
    P[Database pack] --> D[Source document]
    D --> C[Chapter]
    C --> S[Section]
    S --> U[Subsection]
    U --> T[Original passage]
    T -->|requires| R[Conditions or warnings]
    T -->|links to| F[Table or figure]
    F --> I[Source page and image]
    F --> K[Caption, labels and parts key]
```

For example, a parts list may name a pump while the wiring sheet shows only its number. A reviewed link lets a search for the pump find the drawing too. Search uses the stored words and descriptions. The text model does not read the pixels. The image stays inside the pack so you can zoom without keeping a separate PDF.

The hierarchy is optional. Search still looks across the whole pack. When a passage requires a condition such as a serial-number range, DataEater keeps both passages together in the model's references or leaves the group out.

[Hierarchy and required context](docs/HIERARCHY.md) · [How image search works](docs/ILLUSTRATED_PACKS.md)

## Choose how to create a pack

| Approach | What you get |
| --- | --- |
| Publisher-reviewed pack | A creator can check headings, references, illustrations and conditions against the source before distribution. |
| **Optimise with LLM** | Prepare one ZIP for an eligible manual. An external AI can describe images and link labels to keys. Import the reply ZIP on the same phone and check its work. |
| **Improve with local AI** | Pick an installed model to identify headings and captions from extracted text offline. The original wording stays intact. |
| **Create** | Build a searchable text database locally. Use offline OCR for scans. |

Longer illustrated requests include selected pages and text. Choose **Include all eligible page images** for drawings with few labels. Check free space and the receiving AI's upload limits. **Review ZIPs contain unencrypted source material.** Only share content you have permission to send. [Android creation guide](docs/ANDROID_BUILDER.md) · [OCR](docs/OCR.md)

## Local models and requirements

Android 8+ on ARM64 or x86-64 is required. File sorter needs Android 10+. Review proposed file changes before confirming. Downloads require internet. Models and manuals are separate downloads.

LiteRT-LM remains the standard option. The [experimental GGUF CPU engine](native-moe/README.md) supports compatible single-file text models on Android 10+ ARM64 phones with FP16, dot product and i8mm. Copy a trusted `.gguf` into the phone's **DataEater** folder, tap **Refresh** and compare the checksum with the publisher's record before loading. Dense models need enough RAM. Compatible mixture-of-experts models can read experts from storage and cache them when memory allows. Speed varies by device and model. SafeTensors and split files require conversion first.

[Build](docs/DEVELOPMENT.md) · [Pack format](docs/PACK_CONTAINERS.md) · [Security](docs/SECURITY.md) · [Changelog](CHANGELOG.md)

Original software and documentation are licensed under [Apache-2.0](LICENSE). Dependencies, models and manuals keep their own terms. See [third-party notices](THIRD_PARTY_NOTICES.md).

# DataEater

Local AI chat, document search and phone tools in one Android app.

**[Download Android 0.2.0.4](https://github.com/verum001/DataEater/releases/tag/v0.2.0.4)** · **[Download packs](https://github.com/verum001/DataEater-Packs/releases)**

- Run compatible `.litertlm` models offline, or optionally connect to OpenRouter.
- Ask questions using document packs, with page references and optional encryption.
- Create document packs on the phone, including offline OCR for scanned PDFs.
- Use File sorter in chat: review suggested names and confirm selected changes.
- Compare models with local benchmarks.

Download a model in **Settings → Model settings** and a pack in **Pack settings**.
Both selectors sit below the chat box. Choose **None** for ordinary chat.

Android 8+ on ARM64 or x86-64 is required; models need additional memory/storage.
File sorter requires Android 10+. Model quality varies; review answers and file changes.
No models or manuals are bundled. Downloads need internet; local AI and OCR do not.

[Build](docs/DEVELOPMENT.md) · [Packs](docs/PACK_CONTAINERS.md) · [OCR](docs/OCR.md) · [Security](docs/SECURITY.md) · [Changelog](CHANGELOG.md)

Original software and documentation: [Apache-2.0](LICENSE). Dependencies, models and manuals keep their own terms; see [notices](THIRD_PARTY_NOTICES.md).

Try **Figure 4**, **Fig. 7.2** or **hinge assembly drawing** in an illustrated pack. Search uses printed captions and stored descriptions. A component name can lead to a drawing even when the parts list is on another page. Tap the image to zoom or open the full source page.

[Create a searchable illustrated pack on Android](docs/ANDROID_BUILDER.md#searchable-page-images-without-desktop-software) with **Optimise with LLM** and one readable PDF of up to 64 pages. The exported ZIPs contain unencrypted document content. You decide whether to share them with an external AI. Use **Create** for local text and OCR.

[How image search works](docs/ILLUSTRATED_PACKS.md). Reviewed required-context links keep conditions with technical records. [Format and compatibility](docs/HIERARCHY.md). [Linux desktop downloads](https://github.com/verum001/DataEater/releases/tag/v0.2.0.2) are separate stable/Beta source distributions.

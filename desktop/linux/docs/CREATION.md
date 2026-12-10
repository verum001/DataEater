# AI-assisted pack creation on Android and Linux 0.2.0.2+

Open Settings → Create pack → Prepare AI pack. Choose the original PDF, physical page range and a parent folder for a new workspace. The app creates original selected-page images, text/layout clues, candidate hierarchy and AI_PACK_GUIDE.md. Nothing is uploaded or annotated by a phone model automatically. A strong AI working with the source on the computer must inspect and describe each original image, verify source text and section links, and record actual coverage/uncertainty.

Use the builder's `prepare-ai` CLI for the same workflow. The authoring stage is bounded to 32 selected pages per batch and existing illustrated storage limits; it does not claim whole-manual coverage. Stop is checked between pages and before publishing the workspace. Original image hashes/source/page geometry are frozen for consistency checks; review status is not a factual certificate.

Build the checked authoring folder using `build-illustrated --preparation-output`, then choose the returned ZIP under Continue after optimisation. Illustrated returns use the same validated compiler and preserve source hierarchy, image descriptions, original PNGs and page references. The legacy text/OCR review path and its original-source checks remain available. Selecting Encrypt for an illustrated return fails clearly; encrypted illustrated packs are unsupported.

Existing packs need no conversion. Old owner chats/models/keys and profiles are preserved. No default model, version number, search backend or online provider is changed by the authoring update.

### Required source context — 0.2.0.2+

For Android and Linux 0.2.0.2+, checked source hierarchy version 2 can associate a technical passage with up to eight required original context passages. Endpoints must have same-source reviewed/publisher owners. Nested, self, duplicate, missing and cross-source dependencies fail validation. Whole evidence groups survive budget planning together or generation stops; original text is not shortened. Version 1 remains the default initial navigation schema and is suitable for older readers with self-contained source records. Never remove dependency metadata while leaving compact facts behind. See [hierarchy](HIERARCHY.md).

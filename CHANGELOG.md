# 0.2.0.5 · Android Stable

- **Download packs** opens the online catalogue directly. File sorter also has a separate offline install button.
- **Optimise with LLM** prepares one review ZIP for an eligible manual. It selects likely drawings, captions, keys and neighbouring pages. You can include all eligible page images. Exported material is unencrypted. Check the receiving AI’s limits and review its descriptions.
- **Improve with local AI** lets you choose an installed model to pick printed headings and captions offline.
- **Model settings** includes confirmed deletion for GGUF and LiteRT-LM files. Deleting a shared file affects both apps.
- **Experimental GGUF support** adds CPU inference for compatible single-file text models, including MoE models with expert caching when memory allows. Requires Android 10+ ARM64 with FP16, dot product and i8mm. Check the model checksum before trusting it. SafeTensors and split files need conversion. LiteRT-LM remains the standard option.

Install **DataEater-0.2.0.5.apk** for Android. Models and manuals are separate downloads. Existing packs remain usable. Use this version for larger illustrated packs. Linux builds are unchanged.

# 0.2.0.4 · Android Stable

## Sharper diagrams, stored in the database

Open a drawing and pinch to zoom. DataEater shows a preview as you move, then loads the visible area in greater detail. The drawings travel inside the pack, so you can leave the original PDF off your phone.

Android now opens images up to 48 megapixels with a maximum edge of 8192 pixels. When creating an illustrated pack on Android, the app gives drawings and dense tables more resolution where memory and storage allow. Older packs still open. To see finer print in an old low-resolution drawing, rebuild the pack from a better source.

## Find the right wiring sheet

Try **washer wiring diagram** or **whole machine wiring diagram**. In compatible illustrated manuals, search can connect a numbered component list to a nearby schematic and distinguish a component sheet from an overview. Matching depends on the captions, labels and pages included in the pack.

For short follow-ups like **wiring diagram**, database chat can use your previous question from the same pack. It leaves earlier AI answers out of the new prompt to reduce unrelated replies. The model still reads the supplied text. Open the drawing to verify its labels.

## Updating

Install the signed APK over the previous Stable version. Keep older packs available for saved chat references. Packs above the previous image limits require this update on Android.

# 0.2.0.3 · Android Stable

## Find the right drawing

In an illustrated pack, try **Figure 4**, **Fig. 7.2** or **hinge assembly drawing**. DataEater gives more weight to the printed caption, so a nearby paragraph that mentions the figure is less likely to take its place.

You can also search by a part name. When a parts list and a drawing share matching labels, a newly prepared pack can link them even on different pages. Open the image in chat, zoom in or choose **Full page** to check the original labels.

Search uses the text, captions and descriptions stored in the pack. It works offline without a vision model. Existing illustrated packs benefit from better ranking immediately. Missing pictures and new component links require an updated pack.

## Create searchable page images on Android

1. In **Create pack**, choose one PDF with readable text on every page, up to 64 pages. Leave **Encrypt** off.
2. Select **Optimise with LLM** and **Prepare optimisation ZIP**. For more than 12 pages, DataEater splits the job into numbered ZIPs.
3. Give each ZIP to an AI that can inspect images and return files. Ask it to follow `LLM_PROMPT.txt`. Import the replies in any order on the same phone.

The ZIPs contain unencrypted document content. You choose whether to share them. DataEater uploads nothing automatically. For a local text pack, use **Create**.

## Other changes

- Chat can show matching table rows separately for each model, with the original column headings. Check the source page for footnotes and extraction errors.
- An optional offline page check with Gemma 4 E2B flags possible OCR errors, skipped steps and mixed columns for review.
- File sorter can check the previous operation in the same chat and offer a confirmed undo when the files still match.

This release updates Android Stable only. Install the signed APK over your existing Stable app. No model or manual is bundled with this update.

# 0.2.0.2

Improvement of knowledge packs.

- Original source diagrams, searchable image descriptions and page references in chat.
- Optional hierarchy and explicit required source context stay together within model limits.
- Checked AI-preparation ZIP import; existing text/encrypted packs remain supported.
- Survival 0.2.0 requires this release or newer.

# 0.2.0.1

- Packs bring document search and supported phone tools into the same chat.
- File sorter reviews all eligible PDFs with local AI and automatic offline OCR.
- Review up to 15 suggestions and apply only checked changes.
- Review progress belongs to each chat; new sessions start fresh.
- Unified model and pack management; Help moved into Settings.
- Three text sizes; Large uses the former Largest size.
- Pack downloads now use DataEater-Packs.

# DataEater 0.1.7.8 — 13 November 2026

Offline English/Russian OCR for scanned-PDF database creation, optimisation packages and page-level quality provenance. Includes accumulated stable interface improvements: session pin/rename menus and dedicated model/database settings screens. Android version code22; existing signing certificate. Modules and folder sorter remain in the separate Beta app.

# Changelog

## Source publication — 9 October 2026

- Publish original Android source, tests, build configuration and technical documentation under Apache-2.0.
- Update Linux Builder source to include the 0.4.0 desktop and packaging.
- Add build/contribution guidance and distinguish current source from unchanged older APKs.

## 1.4.2 — 8 October 2026

- Delete conversations with the trash button in the side panel and a confirmation.
- Deleting the current conversation selects another; deleting the last opens a blank conversation.
- Deletion waits until the app is idle. Storage failures keep the conversation visible for retry.

## 1.4.1 — 8 October 2026

- Reduced the regular input budget for Qwen 4B.
- Retry local-model input overflow with less history and fewer complete database passages.
- Retain references for passages actually supplied and explain when a passage cannot fit.

## 1.4.0 — 8 October 2026

- Create databases on Android from selectable-text PDFs, text, Markdown and folders.
- Review extraction and rebuild with original page references.
- Save or import databases, create protected copies, manage signing keys and issue access codes.
- Offline builder help, progress and cancellation; compatible Linux builder workflows.
- No OCR or diagram reconstruction; extracted text and input file limits apply.

## 1.3.1 — 8 October 2026

- Database strictness: Strict, Balanced and Flexible.
- Reply length: Short, Normal and Detailed.
- Online model selection in the composer.

## 1.3.0 — 8 October 2026

- Optional online AI through OpenRouter using a personal API key.
- Local AI remains available offline; online mode shares selected messages and optional document excerpts with external providers.

## 1.2.0 — 7 October 2026

- Chat memory for recent exchanges and short facts within each conversation.
- Better follow-up questions about the selected database.
- Faster document search and improved answer streaming and cancellation.
- Four phone-tested downloads: Gemma E2B, Qwen 1.5B, Qwen 1.7B and Qwen 4B.
- Removed unreliable and untested choices from the simple download list.
- Updated model recommendations and device-specific benchmark results.

Existing chats and databases remain compatible. Model behavior and speed depend
on the device and question; check important answers against their sources.

## 1.1.0 — first public preview prepared, 7 October 2026

- Local Android AI chat and document-backed questions with source references.
- Optional AI downloads, progress, cancellation and verified installation.
- First-use Download AI entry point and expanded model catalog.
- Model and database deletion with confirmation.
- Android message selection and copy.
- Sliding conversation panel, Help, version and changelog.
- Responsive layouts and Android text-size support.
- Encrypted databases with device-bound creator access codes.
- Disabled private app-data cloud backup and migration; removed response-text logging.
- Apache 2.0 licensing selected for original software and public documentation; source was not published with this earlier release.

This earlier release published documentation and the APK before Android source publication. Model downloads and online database downloads are separate features: the latter is not yet implemented.

## Earlier private development — October 2026

Local inference, database questions, conversation management and offline licensing were developed and tested before preparing this public showcase. The original development Git history is preserved privately, not rewritten into a claimed public publication history.

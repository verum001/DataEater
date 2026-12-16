# Create databases on Android

Open **Settings → Pack settings → Create pack**. Building and encryption run locally; no account or online model is needed.

## Create a database

1. Enter a name and tap **Choose files** to select PDF, text or Markdown documents.
2. Turn **Encrypt** on for a private database, or leave it off for an open database.
3. Turn **Optimise with LLM** on to prepare a review ZIP, or leave it off to build directly.
4. For scanned PDFs, optionally enable **Read scanned PDFs (OCR)** and choose English, Russian or both.
5. Tap **Create** for an offline text pack or **Prepare optimisation ZIP** for an external AI review. The full-screen status explains that the result is saved in `/sdcard/DataEater`. Tap **Continue in background** to leave the progress screen.

The progress bar indicates work rather than a percentage. Cancel stops at a safe checkpoint; complex PDF pages may take time before cancellation is acknowledged. Existing files are preserved. Preparation continues while the activity is closed, but does not automatically restart after Android terminates the process.

The builder extracts text into searchable passages. It does not train a model or reconstruct diagrams. Optional offline OCR reads pages with little selectable text. It checks every PDF page and needs no AI model. Quality reports mark recognised pages and confidence; these are review hints. See [OCR limits and accuracy](OCR.md). Reading order and tables can be imperfect even in selectable-text PDFs. Verify values, units, warnings and page references against the originals before sharing a database.

Source text is limited to 12 MB per collection and 256 MB per input file. Split larger collections or use the [Linux builder](BUILDER.md). Retained passages preserve PDF page positions, which can differ from printed page labels. Android extraction uses PDFBox and may produce different passage boundaries from the Linux builder.

## Check a page offline

Choose **one** source file. For a scan, select the OCR language first. Tap
**Check a page with local AI**, enter the PDF page position (starting at 1),
select Gemma 4 E2B and tap **Check page offline**. For plain text
without page markers, use page 1. Keep DataEater open. Install Gemma 4 E2B in Model settings before running the check.

Compare each suggested line with the original. Line numbers refer to the
extracted text. Pattern checks flag some skipped numbers and unusual digits.
The model can also suggest mixed columns or conflicting values. A valid
response can still be wrong. The model sees only text and cannot verify
diagrams. Longer pages are checked in up to six separate sections of complete
lines. Errors spanning sections may be missed. Split oversized inputs.

**Save quality report** exports the page number, source and extraction hashes,
model filename, section ranges and unverified flags. The JSON omits source
text and raw replies. This check creates no pack and makes no edits. Correct
the source separately if necessary, select it again and tap **Create** when
ready. No optimisation ZIP or network connection is required.

## Optimise with LLM

**Prepare optimisation ZIP** saves unencrypted original files, extracted text, a quality report and instructions. This applies even when Encrypt is on for a final text pack. Nothing is sent automatically. Share the ZIP only with a service you trust and never include private keys.

### Searchable page images without desktop software

1. Choose one PDF with up to 64 pages and leave **Encrypt** off. Each page must have readable text. For scans, try **Read scanned PDFs (OCR)**. Very dense pages (more than 32,000 characters or 64 passages) use standard review.
2. Tap **Prepare optimisation ZIP**. For up to 12 pages you get one ZIP including the PDF. For 13–64 pages, open the folder shown in the result. Each ZIP holds the images and text for up to 12 pages. The phone retains a private copy of the export. Keep the app and its data on this phone until you finish.
3. Give each ZIP separately to an AI that can inspect images and create ZIP files. Ask it to follow `LLM_PROMPT.txt` and return a ZIP containing only `reply.json`. It fills in a supplied template with section headings, page and diagram descriptions, search terms and uncertainties.
4. On the same phone, turn on **Optimise with LLM**, tap **Choose optimised ZIP** and pick one reply at a time in any order. DataEater remembers accepted parts and lists the missing numbers even after reopening. Continue becomes available after all parts pass the checks. Check any AI notes, then tap **Continue after optimisation**.

Android keeps the original extracted passages and attaches a full-page image to each page. Search can find the page by its description. This mode does not correct OCR or crop individual diagrams. Verify important claims against the PDF. An inspected flag is the AI's statement and cannot prove that the description is correct. The app checks page ownership and file integrity. A missing workspace requires a new export.

### Component drawings and keys

**Optimise with LLM** can pair a drawing with the page listing its parts, even across separate ZIPs. The AI marks visible labels and copies legend lines. DataEater also looks for figure captions and keys in the extracted text. The import summary reports how many component labels matched. Open the full page to check the part number, model and drawing.

When a component search finds the key first, chat can show the linked drawing first and include both original passages if they fit. A reused figure number or unclear label can prevent a match. Scans, merged columns, missing labels and unusual caption styles can still cause omissions. The existing limit of 64 readable PDF pages applies. Existing packs remain as built.

### Standard review

Other selections use the existing text workflow. This includes multiple files, encrypted text packs, larger PDFs and PDFs with omitted pages. For standard review the AI edits `reviewed/` and returns the complete archive. Use the same picker and **Continue after optimisation**. The app reuses the reviewed text without repeating OCR. Older [illustrated preparations](ILLUSTRATED_PACKS.md) made with desktop Builder also remain supported.

For text returns, Android checks original-file fingerprints, text fingerprints and page markers before building. These checks do not establish factual accuracy. Finish all batches before importing the returned ZIP.

## Private databases and secret key vault

The first use of Encrypt asks to create the secret key vault. Database content keys and signing keys are encrypted in app storage using Android's key store. Private database filenames end in `-priv.dataeater`.

The vault list below Create shows each private database name. Tap a name to open the licence generator. Enter the receiving phone's request code and an expiry such as `never`, `30d` or `YYYY-MM-DD`, then tap **Generate** and save the licence key. The receiving phone applies the code from its database unlock screen. Encrypted access-code unlocking requires Android 13 or later.

**Backup** saves a private JSON bundle containing both the content key and matching signing key. Keep it in secure storage, separate from shared databases and optimisation ZIPs. **Restore key backup** verifies that the keys match an available private database. Uninstalling DataEater removes keys stored only inside the app. **Remove key** removes the stored content key and leaves the database file in place. Without a backup, new licences cannot be issued for that database.

See [encryption design](ENCRYPTION_DESIGN.md) for compatibility and verification details. Formats remain compatible with existing format-v1 files and portable Linux builder keys.


Preparation quality report (0.1.7.7 Android / 0.5.0 Linux)
------------------------------------------------------
Every new database embeds a source-linked preparation report. It lists original
page numbers, included/omitted text and available character/byte counts, sparse
pages, oversized passages and PDF pages whose reading order needs manual review.
PDF columns, table associations and component ownership are NOT automatically
verified. Older review exports may have unknown omitted-page sizes.

Reviewed builds also list changed page IDs and heuristic flags for restrictions,
numbers, units, part identifiers and numbered steps. These hints do not certify
technical accuracy, and legitimate formatting edits remain allowed. Restriction
hints cover English/Russian; all other changed text still needs source review.
No AI or internet is needed. Optional manual LLM review remains unchanged.

In Android, use Save quality report after creation. On desktop, use Inspect
database to read the complete report in the results pane; CLI users can use
inspect FILE.dataeater. Optimisation/review packages include quality_report.json;
that advisory copy is regenerated from validated originals and edits at build,
not trusted as proof supplied by the reviewer. Preserve every original page marker.

The embedded report is part of fingerprinted sources.json and is encrypted with
private database text. An explicitly exported report is unencrypted: keep it
private if source fingerprints or page counts are sensitive. Reports do not
contain document text or secret keys. Private-database inspection without a key
cannot display its encrypted report; retain the creator's saved report if needed.

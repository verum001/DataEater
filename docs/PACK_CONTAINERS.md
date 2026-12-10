# Knowledge and action packs

Both kinds use a `.dataeater` ZIP container. Existing knowledge packs keep their original manifest, sources/chunks or encrypted payload, integrity checks and licensing. They need no conversion.

Action packs contain exactly `manifest.json` followed by `pack.json`. The manifest has `format: "dataeater"`, `format_version: 1`, `pack_type: "action"`, `pack_id`, `name`, `encryption: "none"`, and a `files["pack.json"].sha256` fingerprint. The ID/name must match the definition. The current action-container limit is 128 KiB compressed, with at most 32 KiB for each of its two entries. Duplicate, unexpected, oversized or incomplete entries are rejected. These fingerprints detect damage relative to the manifest; they do not authenticate a publisher. Action-pack encryption and nested knowledge payloads are not supported in this preview.

`pack.json` contains the existing bounded pack definition, validated tool/permission declarations, advisory AI instructions and a `chat_ui` description. The historical `dataeater-module` marker inside the definition is retained for compatibility; users see “pack”. Legacy JSON imports remain loadable.

## Declarative chat interface

The app renders pack-supplied cards and maps button presses to the same guarded commands as explicit chat input. Selecting an action pack opens its start card in chat. Selecting that pack again opens a fresh start page; downloading it again is unnecessary. Knowledge and action packs use the same main ChatScreen, composer, session drawer and saved conversation. Selecting a different pack keeps existing messages; reselecting an action pack appends a fresh start card. Only the latest card for the active pack is interactive. Messages and card markers survive reopening. Saved folder access can be retained for packs that use a selected folder; content consent, proposals and execution approval are never restored after changing/reloading a pack or reopening its runtime. File sorter defaults to Downloads and can remember a separately granted internal-storage subfolder.

The first interface version accepts:

- `chat_ui.version`: integer `1`.
- `chat_ui.start`: a card with bounded `title`, `text` and one to six `buttons`.
- Each button has `label` and `command`. Commands come from the app's registry: `/help`, `/folder`, `/scan`, `/plan`, `/names`, `/check`, `/cancel`, and must fit the pack's capabilities.
- `chat_ui.panels`: a unique list of supported native components: `folder_scope`, `pdf_names`, `proposal_review`. Each component requires the corresponding declared capabilities. Commands requiring an omitted panel are rejected.

For example:

```json
"chat_ui": {
  "version": 1,
  "start": {
    "title": "My folder helper",
    "text": "Choose a local subfolder to inspect its metadata.",
    "buttons": [{"label": "Start", "command": "/folder"}]
  },
  "panels": ["folder_scope"]
}
```

This is a description language, not executable mapping code. There are no JavaScript, WebView, HTML, expression, URL or dynamic-library controls. A downloaded pack cannot add a phone capability, bypass consent, impersonate a completed tool operation, or make AI prose dispatch tools. Adding a new native component or tool requires an app update. Pack text remains untrusted, including any claims about its origin or safety.

The generic renderer handles pack-defined start cards. App-owned components handle Android folder selection, explicit permissions, PDF/OCR consent, progress, proposal selection and rechecks. Progress uses actual operations, without fabricated percentages. The interface does not display “files organised” when only a proposal was generated.

## File sorter example

The complete example is `examples/packs/downld_sorter.dataeater`. Its editable definition is `examples/packs/downld_sorter/pack.json`. Rebuild it deterministically with:

```sh
python3 tools/build_action_pack.py examples/packs/downld_sorter/pack.json examples/packs/downld_sorter.dataeater
```

The script packages the definition; the Android importer performs the authoritative schema, tool and UI validation. To distribute an updated included example in an APK, copy the rebuilt file into `app/src/main/assets/packs/downld_sorter.dataeater` before building.

Use Settings → Pack settings → Download pack → File sorter, or import the `.dataeater` file. It installs locally without a network request. Existing knowledge downloads use the existing catalogue. Files copied into `/sdcard/DataEater/` are also discovered: valid action containers go to the action runtime, while knowledge containers keep the database-reader path. Privately imported packs can be removed with confirmation; original files and knowledge databases are kept.

File sorter uses the phone’s standard Downloads directory by default, or a local internal-storage subfolder chosen through Android’s folder picker. Android blocks granting Downloads itself through that picker; the default uses the app’s existing file-access permission. Custom roots additionally require the selected tree’s persistent read/write grant. Both are checked on each operation. Other folder packs retain their explicitly granted local scopes. File sorter Start initiates local PDF reading/OCR; other generic packs retain separate content controls. Proposals and changed-folder rechecks use the existing validators. Legacy generic write controls remain disabled; the compiled guided sorter has a dedicated confirmation flow described below. A pack cannot enable arbitrary writes.

## Pack-defined tool workflows

A new definition may use `format: "dataeater-pack"` and omit `type`: the loader infers its internal reader/capabilities from `database` and/or `action_pack`. Existing `dataeater-module` and database archives retain their formats, licences and fingerprints. The interface presents one list, without knowledge/action sections. These internal content distinctions do not confer trust or extra phone permissions.

No application branch selects behaviour by a particular pack ID or display name. The validated `chat_ui` declares its title, text, buttons, panels and supported native-tool configuration. The included pack uses:

```json
"workflow": {
  "tool": "files.review",
  "default_source": "downloads",
  "batch_size": 15,
  "ocr": "auto"
}
```

The shared file-review tool accepts `default_source` downloads/selected, `batch_size`1–15 and `ocr`auto/off. Its pack must declare the required existing metadata/organisation/rename capabilities. Unsupported tools, fields, sources and values fail closed. Legacy `sorted-folder-v1` declarations map to the same tool with default settings; definitions without a workflow retain their read-only generic panels. Packs choose their own start page and command labels. The app supplies shared scope/progress/review/confirmation widgets and constrained native file tools, not an embedded named sorter page. Checkboxes update selection without issuing a new conversation-scroll event.

New packs using these tools and controls need no app-specific ID or title change. Adding a new native capability still requires implementing and validating that tool in the app; downloading a pack never installs scripts, shell commands or dynamic code. Source scope, hashes, collisions, permissions, thermal/battery limits and confirmation remain enforced by the native tools.

Settings → Pack settings opens Available packs directly. Tap a name to open it in chat, expand its description, check/uncheck its visibility in the selector, or request removal with confirmation. Visibility does not erase the file or change a saved conversation. Download pack lists bundled `.dataeater` files from assets generically and links to the online catalogue. Import pack accepts supported document archives and declarative definitions through one importer; existing filenames are never replaced. Create pack opens preparation and private-key management.

## File sorter

Start in the main chat loads the session's selected on-device model and begins local analysis immediately. Choose a model first if none is available. Downloads is the default; Choose source folder selects a granted internal-storage subfolder, and Use Downloads restores the default. Selection alone never scans or changes files. Android file access and custom-root persistent grants are checked on every operation; unsupported or revoked custom scopes never silently fall back to Downloads.

Each batch examines at most 15 pending candidates and offers at most 15 changes. Select all and individual checkboxes control which suggestions Confirm applies. Unchecked files remain untouched and are remembered as reviewed when Confirm is pressed. Cancel discards the proposal without recording those choices. Successful work sends Done, followed by overall progress and Scan next. No next batch or file operation starts automatically. Review decisions in this chat survive closing/reloading the app; proposals and execution approval do not. Every resumed run needs Start or Scan next and a fresh Confirm.

Private per-chat, per-source progress records contain hashed source identities and reviewed/changed/kept/uncertain states, bounded to 20,000 records. Counts describe eligible candidates observed over time, including previously processed files within this chat; they are not a count of every file in the folder. Source identity includes path, name, size and modification time. Metadata changes create a new candidate. Cached PDF suggestions additionally verify full SHA-256 before reuse and before actual changes. If a PDF was uncertain, the batch records that outcome and continues to later files without repeating it automatically.

Ordinary sources move approved files into reusable Sorted/category folders. Choosing Sorted or a descendant instead reviews all eligible PDF names in place, without reorganising or creating nested Sorted folders. Already suitable PDF names are kept when the model finds no useful improvement; non-PDF files remain untouched in such a scope. Root scans are bounded to 2,000 entries; Sorted review covers at most sixteen subfolder levels and 256 directories. Destination listings retain their existing bounds.

## Local PDF understanding

Start initiates local first-page reading, with English/Russian offline OCR automatically used where native text is insufficient. It has no separate OCR, retry-uncertain or online-help switches. No pages, text or images are sent to OpenRouter by this sorter; ordinary optional online chat has its separate controls. Files other than PDFs use deterministic type-based categories. PDF limits remain 64 MB per file, the first three pages and 6,000 text characters. Text from files and pack instructions is untrusted data.

Native heading candidates use relative font size, boldness, centring and whitespace; OCR supplies line geometry for scanned pages. Useful existing names are retained. The local model proposes evidence-bound titles and a topic from compiled categories; naming and topic requests are independently validated. Invented dates, models and unsupported names are rejected. Uncertain names retain the original, and an uncertain in-place review can yield no suggestion. These checks aid review and do not guarantee semantic accuracy.

Private resumable PDF checkpoints contain names/categories, identity hashes and content fingerprints with bounded notes, never extracted text, images, API keys or execution approval. Results can be reused only for the matching profile and verified source. Interrupted analysis resumes without approval or automatic writes.

## Confirm and background safeguards

Only Confirm invokes the compiled executor on checked suggestions. Approval is consumed once and expires after ten minutes for File sorter (two minutes for other legacy guided workflows). Current inventory, source hashes, permissions, destination identity and collision checks still apply. Existing Sorted/category folders are reused; conflicts are skipped, without replacement or copy/delete fallback. Partial or unverified outcomes remain descriptive rather than claiming success. Generic write controls remain disabled. Private journals retain execution details, while successful chat output says Done.

Android file APIs do not provide an atomic no-overwrite guarantee against another app changing the folder at exactly the same instant. Keep the source unchanged while sorting. The app does not claim rollback or an all-or-nothing transaction.

User-started analysis and execution use a foreground service, bounded wake lock and Stop control. Work is sequential, with two-second pauses between PDFs and ten seconds after each three newly analysed PDFs. Analysis has a thirty-minute session ceiling; execution retains three minutes. Moderate-or-higher thermal status, battery at least 40°C, Battery Saver or battery at most 20% while not charging stops work. Unknown sensor readings do not prove that the phone is cool. Cancellation is cooperative during native calls. There is no boot start, automatic repeat or saved approval.

Keep the app visible until model loading finishes. On the tested vivo, longer GPU requests can pause offscreen despite the foreground service. Returning Home is supported but uninterrupted GPU scheduling or screen-off completion is not guaranteed. Activity/process destruction cancels current work; private checkpoints support a user-started new run. No owner document enters automated tests.

PDFs found counts discovery; eligible PDFs excludes unsupported names and files outside the size limit. Readable-looking names are also reviewed. Review decisions/checkpoints are scoped to the current chat and source, not shared across sessions. A new chat starts from zero; verified renamed results are not requeued in the same chat. No proposal or approval restores automatically.

## 0.2.0.2 knowledge packs

Optional original diagrams, source-bound descriptions, hierarchy and complete required-context groups are supported. See [hierarchy](HIERARCHY.md) and [illustrated packs](ILLUSTRATED_PACKS.md). Existing text licensing is unchanged; illustrated encryption is refused.

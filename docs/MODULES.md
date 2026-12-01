# Packs

Packs use `.dataeater` files and the same chat and selector. A pack may provide document passages, a declarative interface for supported phone tools, or both through a reference to an installed document database. “Module” remains an internal compatibility name.

**Settings → Pack settings** opens one list for all packs: open, show/hide, remove, download, import or create. Reload a pack to show its start card again. Existing databases and valid licences remain compatible.

A pack supplies text, buttons and a validated tool declaration. The app supplies compiled tools and shared progress/review widgets. No pack can install code, create permissions or execute a model reply. File writes require current scope, fresh validation and one-use Confirm. See [format and tool boundaries](PACK_CONTAINERS.md).

File sorter reviews all eligible PDFs, including readable-looking filenames. A model may keep an already suitable name. Batches contain at most 15 suggestions. Sorted sources are renamed in place; ordinary sources move approved files into Sorted/category directories. No intentional overwrite or deletion is supported. First-page reading and OCR can miss details.

Progress/checkpoints belong to the current chat and source. Reopening that chat resumes it; a new chat starts fresh. Old global progress is not inherited. Saved progress never grants execution approval.

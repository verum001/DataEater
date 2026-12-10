# Local data and trust

Chat, pack and benchmark data stay in the selected Linux profile. Private records are written with owner-only permissions. Publisher backups and the Linux device key are password encrypted; Linux does not inherit Android’s hardware-backed Keystore identity. Losing the device key/password prevents using licences issued for that identity. Back up private material securely, never with a public pack or review ZIP.

Pack SHA-256 checks detect damage relative to supplied metadata. They do not authenticate a publisher or certify technical correctness. Check the original source for machine variants, fuse numbers, ratings, units and diagram associations. Original diagrams are displayed, not generated. Text models do not gain visual understanding merely because an image is shown.

Beta’s explicit-code filter rejects nearby different identifiers for supported single-code queries. A literal match and a displayed source reference are retrieval aids, not verification of model-generated statements. See RETRIEVAL.md for its scope and remaining limitations.

Licence signatures, strict database IDs, available encrypted fingerprints, expiry and device wrapping are checked before decryption. Remembered in-memory licences are reverified when answering. Legacy correctly bound licences remain accepted. Completely offline expiry depends on the system clock and cannot defeat an owner controlling the computer. No mandatory internet is introduced.

Packs are bounded data containers, not programs. File operations come only from compiled tools and reviewed UI actions. Plans expire, execute once, recheck source hashes/identity and never replace an existing destination. Source/target directories are opened without following symlinks. Other applications can still modify an opened file concurrently; do not treat a successful rename as protection from all concurrent writers. Failed operations remain visible.

Source-inclusive optimisation ZIPs are unencrypted. Nothing is uploaded automatically. Optional OpenRouter sends messages/history and separately approved excerpts; its API key is held in memory. File review always uses local inference. Downloads occur only on explicit actions and are staged/checked before publication.

This development build has focused regression/native checks; it has not received a complete independent desktop security audit. Existing Android audits do not certify new desktop code.

Model files also need a trusted source. GGUF is parsed by native llama.cpp; format/size/checksum checks do not prove a model safe or its output correct. Embedded chat templates use the runtime's immutable Jinja sandbox, with bounded template/rendered-prompt size. No custom model Python, remote tokenizer or pack-supplied executable code is loaded. GGUF requests remain entirely local; no listening inference server is started. Only text is sent to this backend, including when chat displays diagrams.

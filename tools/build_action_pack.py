#!/usr/bin/env python3
"""Package a declarative action pack as a deterministic .dataeater ZIP (no executable code)."""
import argparse
import hashlib
import json
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

def build(source: Path, destination: Path):
    raw = source.read_bytes()
    if len(raw) > 32768:
        raise ValueError('pack.json exceeds 32 KB')
    definition = json.loads(raw)
    if not ('database' in definition or 'action_pack' in definition) or ('action_pack' in definition and 'chat_ui' not in definition):
        raise ValueError('A pack needs document content or a tool definition with chat_ui')
    manifest = {'format': 'dataeater', 'format_version': 1, 'pack_type': 'action',
                'pack_id': definition['id'], 'name': definition['name'], 'encryption': 'none',
                'files': {'pack.json': {'sha256': 'sha256:' + hashlib.sha256(raw).hexdigest()}}}
    destination.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(destination, 'w') as archive:
        for name, data in [('manifest.json', (json.dumps(manifest, indent=2) + '\n').encode()), ('pack.json', raw)]:
            info = ZipInfo(name, (2026, 1, 1, 0, 0, 0))
            info.compress_type = ZIP_DEFLATED
            info.external_attr = 0o100644 << 16
            archive.writestr(info, data)

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('definition', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    build(args.definition, args.output)

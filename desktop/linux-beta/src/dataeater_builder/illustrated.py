"""Bounded, source-linked illustrated preparation. No extraction, AI calls or encryption."""
import hashlib
import json
import math
import os
import re
import shutil
import struct
import tempfile
import zipfile
from contextlib import ExitStack
from pathlib import Path
from . import packaging as p

INDEX = 256 * 1024
PAGE_INDEX = 1024 * 1024
RECIPE = 16 * 1024 * 1024
IMAGE = 4 * 1024 * 1024
IMAGE_TOTAL = 24 * 1024 * 1024
TOTAL = 64 * 1024 * 1024
ASSET = re.compile(r'media/[A-Za-z0-9][A-Za-z0-9_.-]{0,95}\.png')
ID = re.compile(r'[A-Za-z0-9][A-Za-z0-9_.-]{0,95}')
SHA = re.compile(r'sha256:[0-9a-f]{64}')
REQUIRED = {'sources.json', 'chunks.jsonl', 'figures.json'}


def need(ok, message):
    if not ok:
        raise ValueError(message)


def dump(value):
    return (json.dumps(value, ensure_ascii=False, indent=2, allow_nan=False) + '\n').encode('utf-8')


def record(value):
    return {'sha256': 'sha256:' + hashlib.sha256(value).hexdigest(), 'bytes': len(value)}


def read_limited(stream, limit):
    chunks = []; total = 0
    while True:
        block = stream.read(65536)
        if not block: break
        total += len(block); need(total <= limit, 'Preparation byte limit exceeded.')
        chunks.append(block)
    return b''.join(chunks)


def fingerprints(records, data):
    return isinstance(records, dict) and set(records) == set(data) and all(
        isinstance(records[n], dict) and type(records[n].get('bytes')) is int and records[n] == record(b) for n, b in data.items())


def text(value, maximum, label, empty=False):
    need(isinstance(value, str) and len(value.encode('utf-16-le')) // 2 <= maximum and (empty or value.strip()), 'Invalid ' + label + '.')
    return value


def path(value):
    need(isinstance(value, list) and 1 <= len(value) <= 8, 'Invalid section ancestry.')
    for heading in value:
        text(heading, 160, 'section heading')


def png(value):
    need(33 <= len(value) <= IMAGE and value[:8] == b'\x89PNG\r\n\x1a\n' and value[8:16] == b'\0\0\0\rIHDR', 'Invalid PNG image.')
    w, h = struct.unpack('>II', value[16:24])
    need(1 <= w <= 8192 and 1 <= h <= 8192 and w * h <= 12_000_000, 'Image dimensions exceed the preview limit.')


def validate_data(manifest, data):
    """Matches the Beta v2 reader; hashes detect damage, not publisher authenticity."""
    need(manifest.get('format') == 'dataeater' and type(manifest.get('format_version')) is int and manifest['format_version'] == 2, 'Unsupported illustrated format.')
    need(manifest.get('encryption') == 'none', 'Encrypted illustrated packs are not supported.')
    p.require_database_id(manifest.get('database_id'))
    names = set(data) - {'manifest.json'}
    need(REQUIRED <= names and len(data) <= 133 and all(n in REQUIRED | {'pages.json'} or ASSET.fullmatch(n) for n in names), 'Unexpected illustrated files.')
    need(set(manifest.get('files', {})) == names and len(data['manifest.json']) <= INDEX, 'Invalid illustrated file index.')
    need(sum(map(len, data.values())) <= TOTAL, 'Illustrated pack exceeds the total byte limit.')
    image_bytes = 0
    for name in names:
        value = data[name]
        need(fingerprints({name: manifest['files'][name]}, {name: value}), 'File fingerprint or size mismatch: ' + name)
        limit = PAGE_INDEX if name == 'pages.json' else INDEX if name == 'figures.json' else p.MAX_ENTRY_BYTES
        need(len(value) <= limit, 'Illustrated member too large: ' + name)
        if ASSET.fullmatch(name):
            png(value); image_bytes += len(value)
    need(image_bytes <= IMAGE_TOTAL, 'Illustrated pack exceeds the total image limit.')
    sources = p._json_loads(data['sources.json'].decode('utf-8'))
    chunks = [p._json_loads(line) for line in data['chunks.jsonl'].decode('utf-8').splitlines() if line.strip()]
    need(isinstance(sources, list) and len(sources) <= 10000 and len(chunks) <= 100000, 'Too many sources/passages.')
    need(all(isinstance(x, dict) for x in sources + chunks), 'Invalid source/passages.')
    source_map = {}; chunk_map = {}
    for s in sources:
        key = text(s.get('id'), 256, 'source ID'); need(key not in source_map, 'Duplicate source ID.')
        text(s.get('title'), 500, 'source title')
        need(isinstance(s.get('sha256'), str) and SHA.fullmatch(s['sha256']) and type(s.get('pages')) is int and 1 <= s['pages'] <= 100000, 'Invalid source fingerprint/page count.')
        source_map[key] = s
    for c in chunks:
        key = text(c.get('id'), 256, 'passage ID'); need(key not in chunk_map, 'Duplicate passage ID.')
        need(c.get('source_id') in source_map and type(c.get('page')) is int and 1 <= c['page'] <= source_map[c['source_id']]['pages'], 'Passage/source page mismatch.')
        text(c.get('text'), p.MAX_ENTRY_BYTES, 'passage text', True)
        text(c.get('search_context', ''), 2000, 'search context', True)
        chunk_map[key] = c
    from .hierarchy import Index
    Index(sources, chunks)
    for source in sources:
        if 'hierarchy' in source:
            need(source['hierarchy']['total_pages'] == source['pages'], 'Hierarchy/source page count mismatch.')
    for chunk in chunks:
        last = chunk.get('page_end', chunk['page'])
        need(type(last) is int and chunk['page'] <= last <= source_map[chunk['source_id']]['pages'], 'Invalid passage end page.')
    counts = manifest.get('counts', {})
    need(type(counts.get('documents')) is int and type(counts.get('chunks')) is int and counts == {'documents': len(sources), 'chunks': len(chunks)}, 'Incorrect illustrated counts.')
    index = p._json_loads(data['figures.json'].decode('utf-8'))
    need(isinstance(index, dict), 'Invalid figure index object.')
    need(index.get('version') == 1 and type(index.get('version')) is int and isinstance(index.get('figures'), list) and 1 <= len(index['figures']) <= 64, 'Invalid figure index.')
    figures = {}; used = set(); per_chunk = {}
    for f in index['figures']:
        need(isinstance(f, dict), 'Invalid figure object.')
        key = text(f.get('id'), 96, 'figure ID'); need(ID.fullmatch(key) and key not in figures, 'Duplicate/invalid figure ID.')
        source = source_map.get(f.get('source_id')); need(source is not None, 'Unknown figure source.')
        need(f.get('source_sha256') == source['sha256'] and type(f.get('page')) is int and 1 <= f['page'] <= source['pages'], 'Figure source/page mismatch.')
        text(f.get('printed_page'), 160, 'printed page'); text(f.get('caption'), 500, 'figure caption')
        text(f.get('applicability', ''), 1000, 'applicability', True); text(f.get('description', ''), 2000, 'figure description', True); path(f.get('section_path'))
        size = f.get('page_size'); crop = f.get('crop')
        need(isinstance(size, list) and len(size) == 2 and isinstance(crop, list) and len(crop) == 4 and all(type(n) in (int, float) and math.isfinite(n) for n in size + crop), 'Invalid source geometry.')
        w, h = size; x0, y0, x1, y1 = crop
        need(0 < w <= 20000 and 0 < h <= 20000 and 0 <= x0 < x1 <= w and 0 <= y0 < y1 <= h and type(f.get('rotation')) is int and f['rotation'] in (0, 90, 180, 270), 'Invalid figure crop/rotation.')
        for field in ('asset', 'full_page_asset'):
            name = text(f.get(field), 110, 'asset'); need(ASSET.fullmatch(name) and name in names, 'Invalid figure asset.'); used.add(name)
        ids = f.get('passage_ids'); need(isinstance(ids, list) and 1 <= len(ids) <= 64 and all(isinstance(x, str) for x in ids) and len(set(ids)) == len(ids), 'Invalid figure passage links.')
        for cid in ids:
            c = chunk_map.get(cid); need(c is not None and c['source_id'] == f['source_id'] and c['page'] == f['page'], 'Figure/passage ownership mismatch.')
            per_chunk[cid] = per_chunk.get(cid, 0) + 1; need(per_chunk[cid] <= 4, 'Too many figures per passage.')
        figures[key] = f
    need(used == {n for n in names if ASSET.fullmatch(n)}, 'Unreferenced image assets.')
    if 'pages.json' in data:
        index = p._json_loads(data['pages.json'].decode('utf-8')); need(isinstance(index, dict), 'Invalid page index object.'); pages = index.get('pages')
        need(type(index.get('version')) is int and index['version'] == 1 and isinstance(pages, list) and 1 <= len(pages) <= 4096, 'Invalid page index.')
        need(all(f.get('description', '').strip() for f in figures.values()), 'Every indexed figure needs a description.')
        seen = set(); linked = set(); figure_links = set()
        for page in pages:
            need(isinstance(page, dict), 'Invalid page object.')
            source = source_map.get(page.get('source_id')); number = page.get('page')
            need(source is not None and type(number) is int and 1 <= number <= source['pages'] and page.get('source_sha256') == source['sha256'], 'Invalid page ownership.')
            key = (page['source_id'], number); need(key not in seen, 'Duplicate page.'); seen.add(key)
            text(page.get('printed_page'), 160, 'printed page'); text(page.get('description'), 2000, 'page description'); path(page.get('section_path'))
            ids = page.get('passage_ids'); fids = page.get('figure_ids')
            need(isinstance(ids, list) and 1 <= len(ids) <= 512 and isinstance(fids, list) and len(fids) <= 64, 'Invalid page links.')
            for cid in ids:
                need(isinstance(cid, str) and cid in chunk_map and cid not in linked, 'Invalid/duplicate page passage.')
                c = chunk_map[cid]; need((c['source_id'], c['page']) == key, 'Wrong page passage.'); linked.add(cid)
            for fid in fids:
                need(isinstance(fid, str) and fid in figures and fid not in figure_links, 'Invalid/duplicate page figure.')
                f = figures[fid]; need((f['source_id'], f['page']) == key and f['printed_page'] == page['printed_page'], 'Wrong page figure.'); figure_links.add(fid)
        need(linked == set(chunk_map) and figure_links == set(figures), 'Incomplete page index.')
    return {'documents': len(sources), 'passages': len(chunks), 'figures': len(figures)}


def checked_recipe(recipe):
    need(isinstance(recipe, dict) and set(recipe) <= {'format','version','manifest','sources','chunks','figures','pages','assets'}, 'Unsupported recipe fields.')
    fields = {
        'manifest': {'database_id','name','description','language','license','creator','contact','publisher','preparation','created_utc','builder_version','encryption'},
        'sources': {'id','title','publisher','year','sha256','pages','language','license','hierarchy'},
        'chunks': {'id','source_id','page','page_end','section','text','search_context'},
        'figures': {'id','source_id','source_sha256','page','printed_page','caption','description','applicability','section_path','page_size','crop','rotation','asset','full_page_asset','passage_ids'},
        'pages': {'source_id','source_sha256','page','printed_page','section_path','description','passage_ids','figure_ids'},
    }
    for key, allowed in fields.items():
        values = [recipe.get(key)] if key == 'manifest' else recipe.get(key, [])
        need(isinstance(values, list) and all(isinstance(v, dict) and set(v) <= allowed for v in values), 'Unsupported ' + key + ' fields; do not include key records or local paths.')


def compiled(recipe, assets):
    checked_recipe(recipe)
    need(recipe.get('format') == 'dataeater-illustrated-recipe' and type(recipe.get('version')) is int and recipe['version'] == 1, 'Choose a checked illustrated recipe.')
    need(isinstance(recipe.get('assets'), dict) and recipe['assets'] == {n: n for n in assets}, 'Recipe assets must use safe media names.')
    need(isinstance(recipe.get('manifest'), dict) and all(isinstance(recipe.get(n), list) for n in ('sources', 'chunks', 'figures')), 'Invalid recipe structure.')
    manifest = dict(recipe['manifest']); need(manifest.get('encryption', 'none') == 'none', 'Illustrated encryption is not supported.')
    data = {'sources.json': dump(recipe['sources']), 'chunks.jsonl': ''.join(json.dumps(c, ensure_ascii=False, allow_nan=False) + '\n' for c in recipe['chunks']).encode(),
            'figures.json': dump({'version': 1, 'figures': recipe['figures']}), **assets}
    if 'pages' in recipe:
        data['pages.json'] = dump({'version': 1, 'pages': recipe['pages']})
    manifest.update(format='dataeater', format_version=2, encryption='none', counts={'documents': len(recipe['sources']), 'chunks': len(recipe['chunks'])}, files={n: record(b) for n, b in data.items()})
    data = {'manifest.json': dump(manifest), **data}; report = validate_data(manifest, data)
    return data, report


def load(source):
    source = Path(source).resolve()
    if source.is_dir():
        if (source / 'authoring.json').exists():
            from .ai_authoring import check_review
            check_review(source)
        recipe_file = source / 'recipe.json'
        need(not recipe_file.is_symlink() and recipe_file.stat().st_size <= RECIPE, 'Invalid/oversized recipe file.')
        with recipe_file.open('rb') as stream: raw = read_limited(stream, RECIPE)
        recipe = p._json_loads(raw.decode('utf-8')); assets = {}
        need(isinstance(recipe, dict), 'Invalid recipe object.')
        need(isinstance(recipe.get('assets'), dict) and len(recipe['assets']) <= 128, 'Invalid asset list.')
        for name, location in recipe['assets'].items():
            need(ASSET.fullmatch(name) and name == location, 'Use safe relative media paths.')
            file = source / name
            need(not file.is_symlink() and not file.parent.is_symlink() and file.resolve().is_relative_to(source) and file.stat().st_size <= IMAGE, 'Unsafe or oversized image.')
            with file.open('rb') as stream: assets[name] = read_limited(stream, IMAGE)
            need(sum(map(len, assets.values())) <= IMAGE_TOTAL, 'Too many image bytes.')
        return {'recipe.json': raw, **assets}
    need(source.stat().st_size <= p.MAX_PACKAGE_BYTES, 'Preparation archive too large.')
    with zipfile.ZipFile(source) as z:
        names = z.namelist(); need(len(names) <= 130 and len(set(names)) == len(names) and names and names[0] == 'preparation.json', 'Invalid preparation ZIP entries.')
        need(all(n in ('preparation.json', 'recipe.json') or ASSET.fullmatch(n) for n in names), 'Unexpected preparation entry.')
        data = {}; total = 0
        for entry in z.infolist():
            limit = INDEX if entry.filename == 'preparation.json' else RECIPE if entry.filename == 'recipe.json' else IMAGE
            need(entry.compress_type in (0, 8) and not entry.flag_bits & 1, 'Unsupported ZIP compression/encryption.')
            with z.open(entry) as stream: value = read_limited(stream, min(limit, TOTAL - total))
            total += len(value); data[entry.filename] = value
    header = p._json_loads(data.pop('preparation.json').decode('utf-8'))
    need(isinstance(header, dict), 'Invalid preparation header.')
    need(header.get('format') == 'dataeater-illustrated-preparation' and type(header.get('version')) is int and header['version'] == 1, 'Unsupported preparation ZIP.')
    need(fingerprints(header.get('files'), data), 'Preparation fingerprint/size mismatch.')
    need('recipe.json' in data, 'Missing recipe.'); return data


def write_zip(file, data):
    with zipfile.ZipFile(file, 'w', zipfile.ZIP_DEFLATED) as z:
        for name, content in data.items():
            info = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0)); info.compress_type = zipfile.ZIP_DEFLATED; info.external_attr = 0o600 << 16
            z.writestr(info, content)


def build(source, output, preparation_output=None):
    """Stage and validate every result before publishing; rollback failed multi-output writes."""
    source = Path(source).resolve(); output = Path(output).resolve()
    targets = [output] + ([Path(preparation_output).resolve()] if preparation_output else [])
    need(output.suffix == '.dataeater' and (not preparation_output or targets[1].suffix == '.zip'), 'Choose .dataeater and .zip output names.')
    need(len(set(targets)) == len(targets) and source not in targets, 'Outputs must not replace the input or each other.')
    raw = load(source); recipe = p._json_loads(raw['recipe.json'].decode('utf-8')); assets = {n: b for n, b in raw.items() if n != 'recipe.json'}
    data, report = compiled(recipe, assets)
    header = {'format': 'dataeater-illustrated-preparation', 'version': 1, 'files': {n: record(b) for n, b in raw.items()}}
    with ExitStack() as cleanup:
        staged = []
        for i, target in enumerate(targets):
            folder = Path(cleanup.enter_context(tempfile.TemporaryDirectory(prefix='.illustrated-', dir=target.parent)))
            stage = folder / 'output'; write_zip(stage, data if i == 0 else {'preparation.json': dump(header), **raw})
            backup = folder / 'previous'
            if target.exists():
                need(target.is_file(), 'Output must be a file.'); shutil.copy2(target, backup)
            staged.append((stage, target, backup if backup.exists() else None))
        published = []
        try:
            for stage, target, backup in staged:
                os.replace(stage, target); published.append((target, backup))
        except BaseException:
            for target, backup in reversed(published):
                if backup: os.replace(backup, target)
                else: target.unlink(missing_ok=True)
            raise
    return {**report, 'bytes': output.stat().st_size, 'sha256': hashlib.sha256(output.read_bytes()).hexdigest(), 'format_version': 2,
            'note': 'Checks verify structure and integrity, not technical correctness. Requires the illustrated Beta reader; encryption is unsupported.'}

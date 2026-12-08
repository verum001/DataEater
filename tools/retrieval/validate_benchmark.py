#!/usr/bin/env python3
"""Source/annotation consistency checks, not a substitute for independent semantic review."""
import hashlib,json
from pathlib import Path
root=Path(__file__).resolve().parents[2]/'benchmarks/retrieval'
p=json.loads((root/'provenance.json').read_text());corpus=json.loads((root/'corpus.json').read_text());questions=json.loads((root/'questions.json').read_text())
for name,digest in p['files'].items():assert hashlib.sha256((root/name).read_bytes()).hexdigest()==digest
by_id={r['id']:r for r in corpus};assert len(by_id)==len(corpus)
assert len({r['id'] for r in questions})==len(questions)
for r in corpus:assert hashlib.sha256(r['text'].encode()).hexdigest()==r['text_sha256']
for q in questions:
 assert isinstance(q['expected'],list) and q['review']
 for target in q['expected']:
  chunk=by_id[target]
  assert all(chunk['text'][a['answer_start']:a['answer_start']+len(a['text'])]==a['text'] for a in q['answers'])
  assert chunk['language']==('ru' if q['scope']=='ru' else 'en')
 assert bool(q['expected'])==bool(q['answers'])
human=[q for q in questions if 'human-annotated' in q['tags']]
assert len({q['group'] for q in human})>=100
assert len(human)==3*len({q['group'] for q in human})
print(f'Validated {len(corpus)} passage hashes, {len(questions)} cases, {len(set(q["group"] for q in human))} independent upstream question groups; supplementary semantic review remains pending.')

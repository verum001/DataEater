import json,unittest
from pathlib import Path
from hierarchy import validate,from_chunks,Index
ROOT=Path(__file__).resolve().parents[2]
class HierarchyParity(unittest.TestCase):
 def test_shared_vectors(self):
  v=json.loads((ROOT/'app/src/test/resources/hierarchy-vectors.json').read_text())
  for c in v['cases']:
   try:validate(c['value'],v['source_id'],v['chunks']);accepted=True
   except (ValueError,TypeError):accepted=False
   self.assertEqual(c['accepted'],accepted,c['name'])
  self.assertEqual(v['expected_emitter'],from_chunks('mx','Invented MX workshop manual',v['chunks'],7,'bookmark'))
 def test_parent_context_bounds(self):
  d=json.loads((ROOT/'examples/hierarchy/documents.json').read_text());chunks=d['chunks'];sources=d['sources']
  for s in sources:s['hierarchy']=from_chunks(s['id'],s['title'],chunks,max(c['page'] for c in chunks if c['source_id']==s['id']),'bookmark')
  i=Index(sources,chunks);result=i.expand([chunks[2]],'cover bolts')
  self.assertEqual(['mx3','mx2','mx1'],[c['id'] for c in result]);self.assertEqual([chunks[2]],i.expand([chunks[2]],'cover bolts',max_chars=1))
if __name__=='__main__':unittest.main()

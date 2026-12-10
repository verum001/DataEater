"""Invented fixtures only; optional hierarchy cannot weaken illustrated checks."""
import base64, copy, json, sys, tempfile, unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'src'))
from dataeater_builder import illustrated as i, hierarchy as h
from dataeater_linux.packs import read

class IllustratedHierarchy(unittest.TestCase):
 def fixture(self, root):
  case=next(c for c in json.loads(Path(__file__).with_name('illustrated-vectors.json').read_text())['cases'] if c['accepted'])
  source=root/'invented.zip';source.write_bytes(base64.b64decode(case['zip']))
  data=i.load(source);recipe=json.loads(data.pop('recipe.json'));source=recipe['sources'][0]
  source['hierarchy']=h.from_chunks(source['id'],source['title'],recipe['chunks'],source['pages'])
  return recipe,data
 def test_optional_hierarchy_preserves_text_pages_and_png_bytes(self):
  with tempfile.TemporaryDirectory() as tmp:
   recipe,assets=self.fixture(Path(tmp));data,report=i.compiled(recipe,assets)
   plain=copy.deepcopy(recipe);plain['sources'][0].pop('hierarchy');old,_=i.compiled(plain,assets)
   self.assertEqual(report, i.validate_data(json.loads(data['manifest.json']), data))
   for name in old:
    if name not in ('manifest.json','sources.json'):self.assertEqual(old[name],data[name])
   out=Path(tmp)/'new.dataeater';i.write_zip(out,data);opened=read(out,True)
   self.assertTrue(opened.structure.sources);self.assertEqual(recipe['chunks'],opened.chunks)
 def test_malformed_links_and_page_count_fail_before_write(self):
  with tempfile.TemporaryDirectory() as tmp:
   recipe,assets=self.fixture(Path(tmp));original=copy.deepcopy(recipe)
   for mutate in [lambda v:v.update(source_id='other'),lambda v:v.update(total_pages=v['total_pages']+1),lambda v:v['nodes'][0].update(passage_ids=['missing']),lambda v:v.update(version=99),lambda v:v.update(secret_key='not-allowed')]:
    value=copy.deepcopy(original);mutate(value['sources'][0]['hierarchy'])
    with self.assertRaises(ValueError):i.compiled(value,assets)
 def test_preparation_roundtrip_and_failure_preserves_outputs(self):
  with tempfile.TemporaryDirectory() as tmp:
   root=Path(tmp);recipe,assets=self.fixture(root);folder=root/'input';folder.mkdir();(folder/'recipe.json').write_bytes(i.dump(recipe))
   for name,data in assets.items():
    file=folder/name;file.parent.mkdir(exist_ok=True);file.write_bytes(data)
   output=root/'new.dataeater';prep=root/'checked.zip';i.build(folder,output,prep)
   second=root/'second.dataeater';i.build(prep,second);self.assertEqual(output.read_bytes(),second.read_bytes())
   old=output.read_bytes();recipe['sources'][0]['hierarchy']['nodes'][0]['passage_ids']=['unknown'];(folder/'recipe.json').write_bytes(i.dump(recipe))
   with self.assertRaises(ValueError):i.build(folder,output)
   self.assertEqual(old,output.read_bytes())
 def test_hierarchy_does_not_enable_illustrated_encryption(self):
  with tempfile.TemporaryDirectory() as tmp:
   recipe,assets=self.fixture(Path(tmp));recipe['manifest']['encryption']='aes-256-gcm'
   with self.assertRaisesRegex(ValueError,'encryption'):i.compiled(recipe,assets)

if __name__=='__main__':unittest.main()

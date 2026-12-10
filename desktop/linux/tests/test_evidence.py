"""Invented evidence dependencies; no real manual or benchmark answers."""
import copy,json,sys,tempfile,threading,unittest
from pathlib import Path
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'src'))
from dataeater_builder import hierarchy as h,packaging as p,illustrated as i
from dataeater_linux.packs import Pack,Search,ContextResults,read,DeviceVault
from dataeater_linux.evidence import Plan
from dataeater_linux.inference import answer,ContextBudget
from dataeater_linux.storage import Store
from dataeater_linux.vault import PublisherVault

def fixture():
 chunks=[dict(id='warn',source_id='s',page=1,section='Original conditions',text='Disconnect the supply. Type R only; confirm the machine variant before replacement.'),
         dict(id='a',source_id='s',page=2,section='Pump circuit',text='Fuse F12 protects the type R pump, rated 4 A.'),
         dict(id='b',source_id='s',page=3,section='Fan circuit',text='Fuse F13 protects the type R fan, rated 8 A.')]
 nodes=[dict(id='root',parent_id=None,kind='document',title='Invented manual',page_start=1,page_end=3,status='reviewed',origin='manual',passage_ids=['warn'])]
 for c in chunks[1:]:nodes.append(dict(id=c['id'],parent_id='root',kind='paragraph',title=c['section'],page_start=c['page'],page_end=c['page'],status='reviewed',origin='manual',passage_ids=[c['id']]))
 source=dict(id='s',title='Invented',hierarchy=dict(version=2,source_id='s',total_pages=3,nodes=nodes,required_context={'a':['warn'],'b':['warn']}))
 return Pack(Path('invented.dataeater'),{'name':'Invented'},{},'invented-sha',[source],chunks)

def run(model,manual,question='fuse F12?',history=None):
 return answer(model,'',question,history or [],[manual],{'strict':True},threading.Event(),lambda _:None)

class Recording:
 def __init__(self):self.calls=[]
 def generate(self,path,messages,*args):self.calls.append(copy.deepcopy(messages));return 'Invented answer [1].',{}

class Evidence(unittest.TestCase):
 def test_unknown_code_is_not_established_by_hierarchy_or_dependency_metadata(self):
  manual=fixture();manual.sources[0]['hierarchy']['nodes'][0]['title']='Fuse F99'
  self.assertEqual([],Search([manual]).search('fuse F99'))
  model=Recording();result=run(model,manual,'fuse F99?');self.assertEqual([],model.calls);self.assertEqual([],result['sources'])
 def test_required_warning_survives_exact_code_filter(self):
  manual=fixture();model=Recording();result=run(model,manual)
  self.assertEqual([2,1],[r['page'] for r in result['sources']]);self.assertIn(manual.chunks[0]['text'],model.calls[-1][0]['content']);self.assertIn('Required source context for [1]',model.calls[-1][0]['content']);self.assertNotIn('Fuse F13',model.calls[-1][0]['content'])
 def test_shared_context_deduplicated_and_kept_when_tail_group_dropped(self):
  manual=fixture();rows=[(manual,c) for c in manual.chunks[1:]]
  class Limited(Recording):
   def generate(self,path,messages,*args):
    self.calls.append(copy.deepcopy(messages))
    if 'Fuse F13' in messages[0]['content']:raise ContextBudget('Invented envelope')
    return 'F12 [1].',{}
  model=Limited()
  with patch('dataeater_linux.inference.Search') as search:
   search.return_value.with_parent_context.return_value=ContextResults(rows,rows)
   result=run(model,manual)
  self.assertEqual(2,len(model.calls));self.assertEqual([2,1],[x['page'] for x in result['sources']])
  for messages in model.calls:self.assertEqual(1,messages[0]['content'].count(manual.chunks[0]['text']))
  self.assertNotIn('Fuse F13',model.calls[-1][0]['content']);self.assertNotIn('[3]',model.calls[-1][0]['content'])
 def test_final_group_refuses_instead_of_dropping_condition_with_history(self):
  manual=fixture()
  class Tiny(Recording):
   def generate(self,path,messages,*args):self.calls.append(copy.deepcopy(messages));raise ContextBudget('Too small')
  model=Tiny()
  with self.assertRaisesRegex(ValueError,'required context'):run(model,manual,history=[{'role':'user','text':'Earlier complete turn'}])
  self.assertEqual(2,len(model.calls))
  for messages in model.calls:
   self.assertIn(manual.chunks[1]['text'],messages[0]['content']);self.assertIn(manual.chunks[0]['text'],messages[0]['content'])
 def test_character_envelope_never_admits_a_fact_without_its_large_dependency(self):
  manual=fixture();manual.chunks[0]['text']='Original condition. '*800;model=Recording()
  with self.assertRaisesRegex(ValueError,'required context'):run(model,manual)
  self.assertEqual([],model.calls)
 def test_collection_identity_does_not_cross_bind_equal_source_and_passage_ids(self):
  a,b=fixture(),fixture();b.path=Path('other.dataeater');b.digest='other-sha';b.chunks[0]['text']='Different original condition for the other source.'
  rows=[(a,a.chunks[1]),(b,b.chunks[1])];plan=Plan(ContextResults(rows,rows));entries=plan.entries()
  self.assertEqual(4,len(entries));self.assertEqual([a.chunks[0]['text'],b.chunks[0]['text']],[c['text'] for _,c in entries[2:]])
 def test_malformed_required_links_are_rejected(self):
  base=fixture()
  changes=[lambda h:h.update(version=True),lambda h:h.update(version=3),lambda h:h.update(version=1),lambda h:h.update(required_context={}),lambda h:h.update(required_context=[]),lambda h:h.update(required_context={'missing':['warn']}),lambda h:h.update(required_context={'a':['missing']}),lambda h:h.update(required_context={'a':['a']}),lambda h:h.update(required_context={'a':['warn','warn']}),lambda h:h.update(required_context={'a':['b'],'b':['warn']}),lambda h:h.update(required_context={'a':['warn']*9}),lambda h:h.update(required_context={'a':[{}]}),lambda h:h['nodes'][1].update(status='candidate'),lambda h:h['nodes'][0].update(status='candidate')]
  for mutate in changes:
   with self.subTest(mutate=mutate):
    manual=copy.deepcopy(base);mutate(manual.sources[0]['hierarchy'])
    with self.assertRaises(ValueError):h.Index(manual.sources,manual.chunks)
 def test_cross_source_context_and_unowned_references_are_rejected(self):
  for changed in ['source','owner']:
   manual=fixture()
   if changed=='source':manual.chunks[0]['source_id']='other'
   else:manual.sources[0]['hierarchy']['nodes'][0]['passage_ids']=[]
   with self.assertRaises(ValueError):h.Index(manual.sources,manual.chunks)
 def test_required_links_share_existing_total_link_and_byte_budgets(self):
  manual=fixture()
  with patch.object(h,'MAX_LINKS',4):
   with self.assertRaisesRegex(ValueError,'too many links'):h.Index(manual.sources,manual.chunks)
  with patch.object(h,'MAX_BYTES',100):
   with self.assertRaisesRegex(ValueError,'too large'):h.Index(manual.sources,manual.chunks)
 def test_primary_figure_is_separate_from_required_support_and_duplicates(self):
  manual=fixture();main={'id':'main','passage_ids':['a'],'caption':'Invented pump layout'};support={'id':'support','passage_ids':['warn'],'caption':'Original condition page'}
  manual.data['figures.json']=json.dumps({'figures':[support,main]}).encode()
  result=run(Recording(),manual);self.assertEqual([('main','primary'),('support','support')],[(d['figure']['id'],d['role']) for d in result['diagrams']])
  manual=fixture();main['passage_ids']=['a','warn'];manual.data['figures.json']=json.dumps({'figures':[main]}).encode()
  self.assertEqual(1,len(run(Recording(),manual)['diagrams']))
 def test_dropped_fact_diagram_never_persists(self):
  manual=fixture();manual.data['figures.json']=json.dumps({'figures':[{'id':'afig','passage_ids':['a']},{'id':'bfig','passage_ids':['b']},{'id':'wfig','passage_ids':['warn']}]}).encode();rows=[(manual,c) for c in manual.chunks[1:]]
  class Limited(Recording):
   def generate(self,path,messages,*args):
    if 'Fuse F13' in messages[0]['content']:raise ContextBudget('Invented envelope')
    return 'F12',{}
  with patch('dataeater_linux.inference.Search') as search:
   search.return_value.with_parent_context.return_value=ContextResults(rows,rows);result=run(Limited(),manual)
  self.assertEqual(['afig','wfig'],[x['figure']['id'] for x in result['diagrams']])
 def test_plain_and_encrypted_v1_container_preserves_required_hierarchy(self):
  from dataeater_builder.chunker import Chunk
  with tempfile.TemporaryDirectory() as tmp:
   root=Path(tmp);build=p.DatabaseBuild('invented-dependencies','Invented');source=p.SourceRecord('s','Invented');build.sources=[source];build.chunks=[Chunk('Fuse F12 is rated4A.',2,2,source_id='s'),Chunk('Disconnect power. Type R only.',1,1,source_id='s')];build.finalise()
   rows=h.records(build.chunks);source.hierarchy=h.from_chunks('s','Invented',rows,2)
   for n in source.hierarchy['nodes']:n.update(status='reviewed',origin='manual')
   source.hierarchy.update(version=2,required_context={'c001':['c002']})
   plain=root/'plain.dataeater';p.write_database(build,plain);opened=read(plain);self.assertEqual('c002',opened.structure.required(opened.chunks[0])[0]['id'])
   store=Store('beta',root/'profile');vault=PublisherVault(store,'invented-long-password');locked=root/'encrypted.dataeater';vault.encrypt(plain,locked);device=DeviceVault(store);request=device.open('invented-device-password');private=read(locked);code=vault.licence(locked.name,private,request,'never');decrypted=device.unlock(private,code)
   self.assertEqual(opened.sources,decrypted.sources);self.assertEqual(opened.chunks,decrypted.chunks);self.assertEqual('c002',decrypted.structure.required(decrypted.chunks[0])[0]['id'])
 def test_illustrated_compiler_and_return_preserve_version2_and_reject_bad_dependency(self):
  import base64
  from dataeater_linux.creation import continue_review
  with tempfile.TemporaryDirectory() as tmp:
   root=Path(tmp);case=next(c for c in json.loads(Path(__file__).with_name('illustrated-vectors.json').read_text())['cases'] if c['accepted']);original=root/'original.zip';original.write_bytes(base64.b64decode(case['zip']));raw=i.load(original);recipe=json.loads(raw.pop('recipe.json'));source=recipe['sources'][0];head=recipe['chunks'][0];dep=copy.deepcopy(head);dep.update(id='warning',text='Invented original: disconnect power.');recipe['chunks'].append(dep)
   for page in recipe.get('pages',[]):
    if page['source_id']==dep['source_id'] and page['page']==dep['page']:page['passage_ids'].append(dep['id'])
   source['hierarchy']=h.from_chunks(source['id'],source['title'],recipe['chunks'],source['pages'])
   for n in source['hierarchy']['nodes']:n.update(status='reviewed',origin='manual')
   source['hierarchy'].update(version=2,required_context={head['id']:['warning']});folder=root/'input';folder.mkdir();(folder/'recipe.json').write_bytes(i.dump(recipe))
   for name,data in raw.items():p_=folder/name;p_.parent.mkdir(exist_ok=True);p_.write_bytes(data)
   output=root/'output.dataeater';returned=root/'return.zip';i.build(folder,output,returned);continued=root/'continued.dataeater';continue_review(returned,continued);opened=read(continued,True);self.assertEqual('warning',opened.structure.required(opened.chunks[0])[0]['id'])
   recipe['sources'][0]['hierarchy']['required_context'][head['id']]=['missing'];(folder/'recipe.json').write_bytes(i.dump(recipe));before=output.read_bytes()
   with self.assertRaises(ValueError):i.build(folder,output)
   self.assertEqual(before,output.read_bytes())

if __name__=='__main__':unittest.main()

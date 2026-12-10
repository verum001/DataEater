import sys,tempfile,unittest,os,json,copy,zipfile,threading,hashlib,time
from pathlib import Path
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'src'))
from dataeater_linux.storage import Store,atomic
from dataeater_linux import packs,creation,files
from dataeater_linux.vault import PublisherVault
from dataeater_linux.inference import answer,ContextBudget
from dataeater_linux.templates import template_for
from dataeater_builder import packaging as p

class Core(unittest.TestCase):
 def setUp(self):
  self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup);self.root=Path(self.tmp.name);self.store=Store('stable',self.root/'app');self.source=self.root/'guide.txt';self.source.write_text('INVENTED PX MANUAL\n\nThe PX fuel pump fuse is F7 rated4amps. Disconnect the supply first.\n'*4);self.pack=self.store.root/'packs/guide.dataeater';creation.create([self.source],'Invented PX',self.pack)
 def test_creation_search_and_no_overwrite(self):
  pack=packs.read(self.pack);self.assertEqual('Invented PX',pack.name);self.assertTrue(packs.Search([pack]).search('fuel pump fuse'));before=self.pack.read_bytes()
  with self.assertRaises(ValueError):creation.create([self.source],'Other',self.pack)
  self.assertEqual(before,self.pack.read_bytes())
 def test_state_atomic_and_new_session_memory(self):
  s=self.store.new();s['progress']={'source':{'done':True}};self.store.save(s);self.assertEqual(s['progress'],self.store.sessions()[0]['progress']);self.assertEqual({},self.store.new()['progress'])
  with patch('dataeater_linux.storage.os.replace',side_effect=OSError('disk error')):
   with self.assertRaises(OSError):atomic(self.pack,b'bad')
  self.assertTrue(packs.read(self.pack).chunks);self.assertFalse(list(self.pack.parent.glob('.pending-*')))
 def test_channel_paths_are_separate(self):
  with patch.dict(os.environ,{'XDG_DATA_HOME':str(self.root)}):
   a=Store('stable');b=Store('beta');self.assertNotEqual(a.root,b.root);a.new();self.assertEqual([],b.sessions())
 def test_archive_damage_and_duplicate(self):
  with zipfile.ZipFile(self.pack,'a') as z:z.writestr('chunks.jsonl',b'changed')
  with self.assertRaises(ValueError):packs.read(self.pack)
 def test_licence_binding_device_expiry_and_vault_confidentiality(self):
  vault=PublisherVault(self.store,'invented-test-password');locked=self.store.root/'packs/private.dataeater';vault.encrypt(self.pack,locked);device=packs.DeviceVault(self.store);request=device.open('invented-device-password');pack=packs.read(locked)
  code=vault.licence(locked.name,pack,request,'never');opened=device.unlock(pack,code);self.assertEqual(packs.read(self.pack).chunks,opened.chunks)
  self.assertEqual(opened.chunks,device.recheck(opened).chunks)
  raw=vault.path.read_bytes();self.assertNotIn(b'private',raw);self.assertNotIn(b'BEGIN',raw)
  with self.assertRaises(Exception):PublisherVault(self.store,'wrong-test-password')
  other=packs.DeviceVault(Store('beta',self.root/'other'));other.open('invented-device-password')
  with self.assertRaises(Exception):other.unlock(pack,code)
  record=p.decode_licence(code);record['database_id']='another'
  with self.assertRaises(ValueError):device.unlock(pack,p.encode_licence(record))
  key=p.read_creator_key_file if False else None
  expired=vault.licence(locked.name,pack,request,'2000-01-01')
  with self.assertRaises(ValueError):device.unlock(pack,expired)
 def test_vault_failure_does_not_publish_or_lose_old_records(self):
  v=PublisherVault(self.store,'invented-test-password');out=self.store.root/'packs/locked.dataeater'
  with patch.object(v,'save',side_effect=OSError('disk failure')):
   with self.assertRaises(OSError):v.encrypt(self.pack,out)
  self.assertFalse(out.exists());self.assertEqual({},v.records)
 def test_declared_tools_not_pack_name(self):
  src=Path(__file__).resolve().parents[1]/'assets/file_sorter.dataeater';pack=packs.read(src);definition=copy.deepcopy(pack.definition);definition['id']='invented.custom';definition['name']='Different name';self.assertIsNotNone(packs.definition(definition))
  definition['action_pack']['allowed_tools'].append('shell.exec')
  with self.assertRaises(ValueError):packs.definition(definition)
 def test_strict_no_hit_does_not_invoke_model(self):
  class Never:
   def generate(self,*a,**k):raise AssertionError('Model called')
  result=answer(Never(),'', 'xyzzunrelated',[],[packs.read(self.pack)],{'strict':True},threading.Event(),lambda _:None)
  self.assertEqual([],result['sources'])
 def test_whole_passage_replanning_and_reference_ids(self):
  class Limited:
   def __init__(self):self.calls=[]
   def generate(self,path,messages,*args):
    self.calls.append(messages)
    if messages[0]['content'].count('PDF page')>1:raise ContextBudget('Too big')
    return 'F7 [1]',{'load_seconds':0}
  model=Limited();result=answer(model,'','fuel pump',[],[packs.read(self.pack)],{'strict':True},threading.Event(),lambda _:None)
  self.assertEqual(1,len(result['sources']));self.assertGreater(len(model.calls),1);self.assertIn(packs.read(self.pack).chunks[0]['text'],model.calls[-1][0]['content'])
 def test_legacy_template_detected_from_metadata_not_filename(self):
  path=self.root/'unnamed.litertlm';path.write_bytes(b"<|im_start|> message.content is string set content = '' enable_thinking")
  self.assertIn('</think>',template_for(path));self.assertIsNone(template_for(path,'embedded'))
 def test_folder_confirmation_collision_no_repeat_and_new_memory(self):
  root=self.root/'source';root.mkdir();(root/'one.txt').write_text('one');(root/'two.txt').write_text('two');ledger={}
  plan=files.preview(root,ledger,None,'',threading.Event(),lambda _:None,{'batch_size':15,'ocr':'off'})
  plan['rows'][1]['selected']=False;result=files.execute(plan,ledger);self.assertEqual(1,result['moved']);self.assertTrue((root/'Sorted/Documents/one.txt').exists());self.assertTrue((root/'two.txt').exists())
  with self.assertRaises(ValueError):files.execute(plan,ledger)
  again=files.preview(root,ledger,None,'',threading.Event(),lambda _:None,{'batch_size':15,'ocr':'off'});self.assertEqual([],again['rows'])
  fresh=files.preview(root,{},None,'',threading.Event(),lambda _:None,{'batch_size':15,'ocr':'off'});self.assertEqual(1,len(fresh['rows']))
 def test_collision_and_modified_source_preserved(self):
  root=self.root/'source';root.mkdir();source=root/'one.txt';source.write_text('original');ledger={};plan=files.preview(root,ledger,None,'',threading.Event(),lambda _:None,{'batch_size':15,'ocr':'off'});dest=root/plan['rows'][0]['target'];dest.parent.mkdir(parents=True);dest.write_text('keep')
  result=files.execute(plan,ledger);self.assertTrue(result['errors']);self.assertEqual('original',source.read_text());self.assertEqual('keep',dest.read_text())
  plan=files.preview(root,ledger,None,'',threading.Event(),lambda _:None,{'batch_size':15,'ocr':'off'});source.write_text('modified');result=files.execute(plan,ledger);self.assertTrue(result['errors']);self.assertTrue(source.exists())
 def test_symlink_escape_is_rejected(self):
  root=self.root/'source';root.mkdir();(root/'one.txt').write_text('one');outside=self.root/'outside';outside.mkdir();(root/'Sorted').symlink_to(outside,target_is_directory=True)
  plan=files.preview(root,{},None,'',threading.Event(),lambda _:None,{'batch_size':15,'ocr':'off'});result=files.execute(plan,{});self.assertTrue(result['errors']);self.assertEqual([],list(outside.iterdir()));self.assertTrue((root/'one.txt').exists())
 def test_scoped_sorted_does_not_create_nested_sorted(self):
  root=self.root/'Sorted';(root/'Manuals').mkdir(parents=True);(root/'Manuals/one.txt').write_text('one');items,inplace=files.inventory(root);self.assertTrue(inplace);self.assertEqual(1,len(items));plan=files.preview(root,{},None,'',threading.Event(),lambda _:None,{'batch_size':15,'ocr':'off'});self.assertEqual([],plan['rows'])
 def test_all_160_files_are_found_batch15_session_progress(self):
  root=self.root/'source';root.mkdir()
  for n in range(160):(root/f'{n:03}.txt').write_text(str(n))
  ledger={};total=0
  while True:
   plan=files.preview(root,ledger,None,'',threading.Event(),lambda _:None,{'batch_size':15,'ocr':'off'})
   if not plan['rows']:break
   self.assertLessEqual(len(plan['rows']),15);result=files.execute(plan,ledger);self.assertEqual([],result['errors']);total+=result['moved']
  self.assertEqual(160,total)
 def test_sorted_pdf_proposal_is_in_place_and_evidence_bound(self):
  import pymupdf as fitz
  root=self.root/'Sorted';root.mkdir();file=root/'34545we3.pdf';doc=fitz.open();page=doc.new_page();page.insert_text((100,100),'Invented PX Service Manual',fontsize=24);page.insert_text((80,170),'Workshop instructions for invented PX model. '*6);doc.save(file);doc.close()
  class Model:
   def generate(self,*a,**k):return '{"title":"Invented PX Service Manual","category":"Manuals"}',{}
  plan=files.preview(root,{},Model(),'',threading.Event(),lambda _:None,{'batch_size':15,'ocr':'auto'})
  self.assertEqual('Invented PX Service Manual.pdf',plan['rows'][0]['target']);self.assertNotIn('Sorted/',plan['rows'][0]['target'])
  class Invented:
   def generate(self,*a,**k):return '{"title":"Unsupported Vehicle 1995","category":"Manuals"}',{}
  rejected=files.preview(root,{},Invented(),'',threading.Event(),lambda _:None,{'batch_size':15,'ocr':'auto'});self.assertEqual([],rejected['rows'])
if __name__=='__main__':unittest.main()

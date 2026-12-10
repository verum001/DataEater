import sys,json,copy,tempfile,unittest,zipfile,threading
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'src'))
from dataeater_builder import hierarchy as h,packaging as p
from dataeater_linux import packs,creation
from dataeater_linux.inference import answer
EXAMPLES=Path(__file__).resolve().parents[1]/'examples/hierarchy'
def fixture():
 data=json.loads((EXAMPLES/'documents.json').read_text());chunks=data['chunks'];sources=data['sources']
 for s in sources:s['hierarchy']=h.from_chunks(s['id'],s['title'],chunks,max(c['page'] for c in chunks if c['source_id']==s['id']),'bookmark')
 return sources,chunks
class Hierarchy(unittest.TestCase):
 def test_writer_and_reader_share_aggregate_budget(self):
  from unittest.mock import patch
  build=p.DatabaseBuild('invented-many-sources','Invented')
  build.sources=[p.SourceRecord('s'+str(i),'Invented') for i in range(20)]
  with patch.object(h,'MAX_BYTES',512):
   h.attach(build)
   self.assertTrue(any(s.preparation_quality.get('hierarchy_review',{}).get('status')=='omitted' for s in build.sources))
   self.assertLessEqual(sum(len(json.dumps(s.hierarchy,ensure_ascii=False,separators=(',',':')).encode()) for s in build.sources if s.hierarchy),2048)
 def test_excessive_inferred_depth_omits_navigation_without_changing_content(self):
  from dataeater_builder.chunker import Chunk
  build=p.DatabaseBuild('deep','Deep');build.sources=[p.SourceRecord('s','Deep',hierarchy_origin='bookmark')]
  text='Original source content is retained.';context=' > '.join('Level '+str(i) for i in range(12));build.chunks=[Chunk(text,1,1,source_id='s',search_context=context)]
  h.attach(build);self.assertEqual(text,build.chunks[0].text);self.assertEqual(context,build.chunks[0].search_context);self.assertFalse(build.sources[0].hierarchy);self.assertEqual('omitted',build.sources[0].preparation_quality['hierarchy_review']['status'])
 def test_validated_parent_sibling_related_and_original_pages(self):
  sources,chunks=fixture();index=h.Index(sources,chunks);nodes,owners=index.sources['mx'];owner=owners['mx3'];info=index.neighbours('mx',owner)
  self.assertIn(owners['mx4'],info['siblings']);self.assertEqual(owners['mx2'],info['parent']);self.assertEqual(['mx2','mx1'],[c['id'] for c in index.parents(chunks[2])]);self.assertEqual(3,chunks[2]['page'])
  nodes[owner]['related_ids']=[owners['mx6']];self.assertEqual([owners['mx6']],h.Index(sources,chunks).neighbours('mx',owner)['related'])
 def test_candidate_ancestry_never_expands(self):
  sources,chunks=fixture()
  for n in sources[0]['hierarchy']['nodes']:n['status']='candidate'
  self.assertEqual([],list(h.Index(sources,chunks).parents(chunks[2])))
 def test_unlinked_legacy_packs_work_without_context(self):
  sources,chunks=fixture();[s.pop('hierarchy') for s in sources];index=h.Index(sources,chunks);self.assertEqual([chunks[2]],index.expand([chunks[2]],'cover bolts'))
 def test_complete_passages_bounded_and_primary_not_reordered(self):
  sources,chunks=fixture();index=h.Index(sources,chunks);primary=[chunks[2]];expanded=index.expand(primary,'cover bolts')
  self.assertIs(primary[0],expanded[0]);self.assertEqual(['mx3','mx2','mx1'],[c['id'] for c in expanded]);self.assertEqual(primary,index.expand(primary,'cover bolts',max_chars=1));self.assertEqual(2,len(index.expand(primary,'cover bolts',max_passages=1)))
 def test_no_sibling_or_related_automatic_expansion(self):
  sources,chunks=fixture();index=h.Index(sources,chunks);nodes,owners=index.sources['mx'];nodes[owners['mx3']]['related_ids']=[owners['mx6']]
  self.assertNotIn('mx4',[c['id'] for c in index.expand([chunks[2]],'cover bolts')]);self.assertNotIn('mx6',[c['id'] for c in index.expand([chunks[2]],'cover bolts')])
 def test_invalid_metadata_is_rejected(self):
  sources,chunks=fixture();base=sources[0]['hierarchy']
  def bad(change):
   value=copy.deepcopy(base);change(value)
   with self.assertRaises((ValueError,TypeError)):h.validate(value,'mx',chunks)
  bad(lambda v:v.update(version=2));bad(lambda v:v.update(version=True));bad(lambda v:v.update(source_id='ru'));bad(lambda v:v.update(total_pages=0));bad(lambda v:v['nodes'][1].update(parent_id='n2'));bad(lambda v:v['nodes'][1].update(id='n0'));bad(lambda v:v['nodes'][1].update(page_end=999));bad(lambda v:v['nodes'][1].update(page_start=True));bad(lambda v:v['nodes'][1].update(kind={}));bad(lambda v:v['nodes'][1].update(related_ids=['missing']));bad(lambda v:v['nodes'][1].update(passage_ids=['ru1']));bad(lambda v:v['nodes'][1].update(passage_ids=['mx1','mx1']));bad(lambda v:v['nodes'][2].update(passage_ids=['mx1']));bad(lambda v:v['nodes'][1].update(status='publisher',origin='typography'));bad(lambda v:v['nodes'][1].update(title='X'*241));bad(lambda v:v['nodes'][1].update(related_ids=['n1']));bad(lambda v:v.update(extra='unknown'));bad(lambda v:v['nodes'].extend([copy.deepcopy(v['nodes'][1])]*8192))
 def test_depth_and_encoded_size_limits(self):
  rows=[]
  for i in range(13):rows.append(dict(id='n'+str(i),parent_id='n'+str(i-1) if i else None,kind='section' if i else 'document',title='Section',page_start=1,page_end=1,status='candidate',origin='legacy',passage_ids=[]))
  with self.assertRaisesRegex(ValueError,'depth'):h.validate(dict(version=1,source_id='s',total_pages=1,nodes=rows),'s',[])
  rows=[dict(id='n0',parent_id=None,kind='document',title='Root',page_start=1,page_end=1,status='candidate',origin='legacy',passage_ids=[])]
  for i in range(6000):rows.append(dict(id='n'+str(i+1),parent_id='n0',kind='section',title='💡'*200,page_start=1,page_end=1,status='candidate',origin='legacy',passage_ids=[]))
  with self.assertRaisesRegex(ValueError,'too large'):h.validate(dict(version=1,source_id='s',total_pages=1,nodes=rows),'s',[])
 def test_repeated_paths_get_separate_instances_without_number_invention(self):
  chunks=[dict(id=str(i),source_id='s',page=i+1,text='Original',section=title,search_context=title) for i,title in enumerate(['4 Odd','4 Odd > 4.9 Nested','7 Other','4 Odd > 4.9 Nested'])]
  value=h.from_chunks('s','Manual',chunks,4,'bookmark');nodes,owners=h.validate(value,'s',chunks);self.assertNotEqual(owners['1'],owners['3']);self.assertEqual(6,len(nodes))
 def test_exact_code_filter_remains_on_expanded_context(self):
  from dataeater_linux.retrieval import explicit_code_pattern
  sources,chunks=fixture();chunks[0]['text']='Other fuse F14.';chunks[2]['text']='Fuse F12.'
  result=h.Index(sources,chunks).expand([chunks[2]],'fuse F12',explicit_code_pattern('fuse F12'));self.assertEqual(['mx3'],[c['id'] for c in result])
 def test_malformed_optional_metadata_rejected_in_payload(self):
  sources,chunks=fixture();manifest={'counts':{'documents':len(sources),'chunks':len(chunks)}}
  def data():return {'sources.json':json.dumps(sources).encode(),'chunks.jsonl':'\n'.join(json.dumps(c) for c in chunks).encode()}
  self.assertEqual(chunks,packs.payload(manifest,data())[1]);sources[0]['hierarchy']['nodes'][1]['parent_id']='missing'
  with self.assertRaises(ValueError):packs.payload(manifest,data())
 def test_builder_final_ids_and_encryption_roundtrip(self):
  from dataeater_builder.chunker import Page,chunk_pages
  from dataeater_linux.storage import Store
  from dataeater_linux.vault import PublisherVault
  with tempfile.TemporaryDirectory() as tmp:
   root=Path(tmp);build=p.DatabaseBuild('invented-hierarchy','Invented')
   for sid in ('s1','s2'):
    build.sources.append(p.SourceRecord(sid,sid,hierarchy_origin='bookmark'));build.chunks+=chunk_pages([Page(1,'CHAPTER\n'+'Original text. '*20,section_paths={'CHAPTER':'CHAPTER'})],source_id=sid,start_number=1)
   out=root/'plain.dataeater';p.write_database(build,out);opened=packs.read(out);self.assertEqual(['c001','c002'],[c['id'] for c in opened.chunks]);self.assertTrue(opened.structure.sources)
   store=Store('beta',root/'profile');vault=PublisherVault(store,'invented-long-password');locked=root/'encrypted.dataeater';vault.encrypt(out,locked);device=packs.DeviceVault(store);req=device.open('invented-long-device-password');private=packs.read(locked);code=vault.licence(locked.name,private,req,'never');decrypted=device.unlock(private,code);self.assertEqual(opened.sources,decrypted.sources);self.assertEqual(opened.chunks,decrypted.chunks)
   with zipfile.ZipFile(locked) as z:self.assertEqual(['manifest.json','payload.enc'],z.namelist());self.assertNotIn(b'CHAPTER',z.read('payload.enc'))
 def test_parent_context_in_answer_keeps_source_text(self):
  sources,chunks=fixture();manual=packs.Pack(Path('invented.dataeater'),{'name':'Invented'},{},'digest',sources,chunks)
  class Model:
   def generate(self,path,messages,*args):self.messages=messages;return '80 Nm [1]',{}
  model=Model();result=answer(model,'','cover bolts 80 Nm',[],[manual],{'strict':True},threading.Event(),lambda _:None)
  self.assertIn(chunks[2]['text'],model.messages[0]['content']);self.assertTrue(result['sources']);self.assertIn(chunks[1]['text'],model.messages[0]['content'])
 def test_context_overflow_drops_whole_parents_and_rebuilds_citations(self):
  from dataeater_linux.inference import ContextBudget
  sources,chunks=fixture();manual=packs.Pack(Path('invented.dataeater'),{'name':'Invented'},{},'digest',sources,chunks)
  class Limited:
   calls=0
   def generate(self,path,messages,*args):
    self.calls+=1;self.messages=messages
    if messages[0]['content'].count('PDF page')>1:raise ContextBudget('Invented small context')
    return '80 Nm [1]',{}
  model=Limited();result=answer(model,'','cover bolts 80 Nm',[],[manual],{'strict':True},threading.Event(),lambda _:None)
  self.assertEqual(3,model.calls);self.assertEqual(1,len(result['sources']));self.assertEqual(3,result['sources'][0]['page']);self.assertIn(chunks[2]['text'],model.messages[0]['content']);self.assertNotIn(chunks[1]['text'],model.messages[0]['content'])
 def test_bookmarks_missing_and_scanned_pdf_keep_original_pages(self):
  import pymupdf as fitz
  with tempfile.TemporaryDirectory() as tmp:
   root=Path(tmp);pdf=root/'invented.pdf';d=fitz.open()
   for heading in ['1 SERVICE','1.9 TEST PROCEDURE','TABLE 2','SCANNED TITLE']:
    page=d.new_page();page.insert_text((60,65),heading,fontsize=18);page.insert_textbox(fitz.Rect(60,100,540,700),'Original training material. Disconnect power before work. '*15,fontsize=11)
   pix=d[3].get_pixmap();d.delete_page(3);page=d.new_page();page.insert_image(page.rect,pixmap=pix)
   d.set_toc([[1,'1 SERVICE',1],[2,'1.9 TEST PROCEDURE',2],[2,'TABLE 2',3]]);d.save(pdf);d.close()
   doc=creation.extract_document(pdf,False);self.assertEqual([1,2,3],[p.number for p in doc.pages]);self.assertEqual(4,doc.total_pages)
   out=root/'with.dataeater';creation.create([pdf],'Invented',out);opened=packs.read(out);self.assertTrue(any(n['status']=='publisher' for n in opened.sources[0]['hierarchy']['nodes']))
   with fitz.open(pdf) as plain:plain.set_toc([]);plain.save(root/'no-bookmarks.pdf')
   other=root/'without.dataeater';creation.create([root/'no-bookmarks.pdf'],'No bookmarks',other);self.assertTrue(all(n['status']=='candidate' for n in packs.read(other).sources[0]['hierarchy']['nodes']))
   ocr=creation.extract_document(pdf,True);self.assertIn(4,[p.number for p in ocr.pages]);self.assertEqual(4,ocr.total_pages)
if __name__=='__main__':unittest.main()

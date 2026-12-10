import json,tempfile,unittest,copy
from pathlib import Path
import sys
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"src"))
import pymupdf as fitz
from dataeater_builder.ai_authoring import prepare,parse_pages,check_review
from dataeater_builder.illustrated import build
from dataeater_builder.desktop_model import make_request

class AiAuthoringTest(unittest.TestCase):
 def setUp(self):
  self.t=tempfile.TemporaryDirectory();self.addCleanup(self.t.cleanup);self.root=Path(self.t.name)
  self.pdf=self.root/'invented.pdf'
  with fitz.open() as doc:
   for text in ['ELECTRICAL SYSTEM\nInvented fuse F7 protects the demonstration lamp.\nIsolate power before inspection.', 'HYDRAULICS\nInvented demonstration pump.']:
    page=doc.new_page();page.insert_text((60,60),text,fontsize=12)
   doc.set_toc([[1,'Electrical system',1],[1,'Hydraulics',2]]);doc.save(self.pdf)
  self.out=self.root/'authoring';prepare(self.pdf,self.out,'1',name='Invented example')
 def approve(self):
  r=json.loads((self.out/'recipe.json').read_text());r['figures'][0].update(caption='Original demonstration electrical page',description='Original page with the visible label F7 and lamp text. Электрическая система, предохранитель. No fuse box position diagram is supplied.')
  r['pages'][0]['description']='Original electrical page with an isolation warning; an invented test document.'
  (self.out/'recipe.json').write_text(json.dumps(r));(self.out/'review-notes.json').write_text(json.dumps(dict(inspected_pages=[1],unresolved=[])))
  return r
 def test_draft_requires_review_and_exact_image_link_survives_build(self):
  with self.assertRaises(ValueError):build(self.out,self.root/'draft.dataeater')
  r=self.approve();check_review(self.out);result=build(self.out,self.root/'ready.dataeater',self.root/'return.zip');self.assertEqual(result['passages'],1)
  import zipfile
  with zipfile.ZipFile(self.root/'ready.dataeater') as z:
   source=json.loads(z.read('sources.json'))[0];self.assertEqual(source['hierarchy'],r['sources'][0]['hierarchy'])
   self.assertEqual(z.read(r['figures'][0]['asset']),(self.out/r['figures'][0]['asset']).read_bytes())
   self.assertEqual(json.loads(z.read('figures.json'))['figures'][0]['description'],r['figures'][0]['description'])
 def test_changed_render_rejected_without_output(self):
  r=self.approve();p=self.out/r['figures'][0]['asset'];p.write_bytes(p.read_bytes()+b'changed')
  with self.assertRaisesRegex(ValueError,'original page render'):build(self.out,self.root/'bad.dataeater')
  self.assertFalse((self.root/'bad.dataeater').exists())
 def test_changed_page_geometry_or_source_rejected(self):
  r=self.approve()
  for mutation in ['page','geometry','source','coverage','description']:
   changed=copy.deepcopy(r)
   if mutation=='page':changed['figures'][0]['page']=2
   if mutation=='geometry':changed['figures'][0]['crop'][2]-=1
   if mutation=='source':changed['sources'][0]['sha256']='sha256:'+'b'*64
   if mutation=='coverage':changed['pages'][0]['page']=2
   if mutation=='description':changed['figures'][0]['description']=''
   (self.out/'recipe.json').write_text(json.dumps(changed))
   with self.assertRaises(ValueError,msg=mutation):build(self.out,self.root/(mutation+'.dataeater'))
 def test_unknown_hierarchy_or_changed_page_count_rejected(self):
  r=self.approve();r['sources'][0]['hierarchy']['version']=2;(self.out/'recipe.json').write_text(json.dumps(r))
  with self.assertRaises(ValueError):build(self.out,self.root/'bad.dataeater')
 def test_ranges_are_explicit_bounded_and_do_not_replace_prior_review(self):
  self.assertEqual(parse_pages('1-2,2',2),[1,2])
  for value in ['','0','1-3','2-1','1-1000000000']:
   with self.assertRaises(ValueError):parse_pages(value,2)
  with self.assertRaises(ValueError):prepare(self.pdf,self.out,'1')
  self.assertTrue((self.out/'AI_PACK_GUIDE.md').is_file())
 def test_desktop_exposes_the_same_page_selection_and_new_folder(self):
  request=make_request('prepare-ai',{'input':str(self.pdf),'output':str(self.root/'gui'),'pages':'1'})
  self.assertTrue(request.outputs[0][2]);self.assertIn('--pages',request.args)

 def test_linux_ai_continue_keeps_images_and_refuses_encryption(self):
  from dataeater_linux.creation import continue_review
  from dataeater_linux.packs import read
  self.approve();build(self.out,self.root/'prepared.dataeater',self.root/'return.zip')
  with self.assertRaisesRegex(ValueError,'Illustrated encryption'):
   continue_review(self.root/'return.zip',self.root/'encrypted.dataeater',True)
  self.assertFalse((self.root/'encrypted.dataeater').exists())
  continue_review(self.root/'return.zip',self.root/'continued.dataeater')
  pack=read(self.root/'continued.dataeater',True)
  self.assertEqual('F7',pack.chunks[0]['text'].split('fuse ')[1].split()[0])
  self.assertTrue(pack.figures([pack.chunks[0]['id']])[0]['description'])

 def test_cancelled_authoring_does_not_publish_workspace(self):
  import threading
  stopped=threading.Event();stopped.set()
  with self.assertRaises(InterruptedError):prepare(self.pdf,self.root/'cancelled','1',stop=stopped)
  self.assertFalse((self.root/'cancelled').exists())

 def test_return_size_limit_precedes_zip_detection(self):
  from dataeater_linux.creation import continue_review
  from unittest.mock import patch
  huge=self.root/'oversized.zip'
  with huge.open('wb') as stream:stream.truncate(128*1024*1024+1)
  with patch('zipfile.ZipFile',side_effect=AssertionError('Oversized ZIP must not be opened')):
   with self.assertRaisesRegex(ValueError,'too large'):continue_review(huge,self.root/'result.dataeater')
  self.assertFalse((self.root/'result.dataeater').exists())

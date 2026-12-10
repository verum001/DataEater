"""Native Qt presentation and saved-reference checks with invented images only."""
import base64,copy,json,sys,tempfile,unittest,uuid
from pathlib import Path
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'src'))
from PySide6.QtWidgets import QApplication,QPushButton,QLabel
from PySide6.QtCore import Qt,QEvent
from dataeater_builder import illustrated as i,hierarchy as h
from dataeater_linux.packs import read
from dataeater_linux.gui import Window
from dataeater_linux.inference import answer
import threading
app=QApplication.instance() or QApplication([])

def make_pack(output):
 case=next(c for c in json.loads(Path(__file__).with_name('illustrated-vectors.json').read_text())['cases'] if c['accepted'])
 with tempfile.TemporaryDirectory() as tmp:
  source=Path(tmp)/'input.zip';source.write_bytes(base64.b64decode(case['zip']));raw=i.load(source)
 recipe=json.loads(raw.pop('recipe.json'));head=recipe['chunks'][0];head['text']='Fuse F12 for invented type R pump:4A.';head['section']='Invented pump'
 warning=copy.deepcopy(head);warning.update(id='warning',text='Disconnect supply. Confirm type R before work.',section='Original conditions');recipe['chunks'].append(warning)
 primary=recipe['figures'][0];primary['caption']='Invented pump diagram';support=copy.deepcopy(primary);support.update(id='support-image',caption='Invented condition page',passage_ids=['warning']);recipe['figures'].append(support)
 for page in recipe.get('pages',[]):
  if page['source_id']==warning['source_id'] and page['page']==warning['page']:page['passage_ids'].append('warning');page['figure_ids'].append(support['id'])
 source=recipe['sources'][0];source['hierarchy']=h.from_chunks(source['id'],source['title'],recipe['chunks'],source['pages'])
 for n in source['hierarchy']['nodes']:n.update(status='reviewed',origin='manual')
 source['hierarchy'].update(version=2,required_context={head['id']:['warning']})
 data,_=i.compiled(recipe,raw);i.write_zip(output,data);return read(output,True)

class DiagramUI(unittest.TestCase):
 def setUp(self):
  self.tmp=tempfile.TemporaryDirectory();self.root=Path(self.tmp.name);self.w=Window('beta',self.root/'profile');self.w.show();app.processEvents();self.pack=make_pack(self.w.store.root/'packs/invented.dataeater')
  class Model:
   def generate(self,*a):return 'F12,4A. Disconnect supply [1,2].',{}
  self.result=answer(Model(),'', 'fuse F12?',[],[self.pack],{'strict':True},threading.Event(),lambda _:None)
 def tearDown(self):self.w.close();app.processEvents();self.tmp.cleanup()
 def display(self,result):
  self.w.session['messages']=[dict(id=str(uuid.uuid4()),role='assistant',**copy.deepcopy(result))];self.w.render();app.processEvents();app.sendPostedEvents(None,QEvent.Type.DeferredDelete)
 def diagrams(self):return [b for b in self.w.feed.findChildren(QPushButton) if b.text().startswith('Open diagram')]
 def test_support_is_collapsed_lazy_and_can_expand_without_duplicate_widgets(self):
  with patch('dataeater_linux.gui.read',wraps=read) as reader:
   self.display(self.result);self.assertEqual(1,reader.call_count);self.assertEqual(1,len(self.diagrams()))
   toggle=next(b for b in self.w.feed.findChildren(QPushButton) if b.text()=='Supporting pages (1)');self.assertFalse(toggle.isChecked());toggle.click();app.processEvents();self.assertEqual(2,reader.call_count);self.assertEqual(2,len(self.diagrams()));toggle.click();toggle.click();app.processEvents();self.assertEqual(2,reader.call_count);self.assertEqual(2,len(self.diagrams()))
 def test_saved_chat_roles_sources_and_support_expansion_survive_reopening(self):
  self.display(self.result);self.w.store.save(self.w.session);saved=copy.deepcopy(self.w.session);self.w.close();app.processEvents();self.w=Window('beta',self.root/'profile');self.w.show();app.processEvents()
  item=next(self.w.session_list.item(j) for j in range(self.w.session_list.count()) if self.w.session_list.item(j).data(Qt.ItemDataRole.UserRole)['id']==saved['id']);self.w.choose_session(item);app.processEvents();app.sendPostedEvents(None,QEvent.Type.DeferredDelete);self.assertEqual(saved['messages'],self.w.session['messages']);self.assertEqual(1,len(self.diagrams()));self.assertTrue(any(b.text()=='Supporting pages (1)' for b in self.w.feed.findChildren(QPushButton)))
 def test_old_chat_without_roles_keeps_original_images_visible(self):
  old=copy.deepcopy(self.result)
  for ref in old['diagrams']:ref.pop('role')
  self.display(old);self.assertEqual(2,len(self.diagrams()));self.assertFalse(any(b.text().startswith('Supporting pages') for b in self.w.feed.findChildren(QPushButton)))
 def test_missing_or_changed_pack_never_substitutes_an_image(self):
  for operation in ['missing','changed']:
   with self.subTest(operation=operation):
    if operation=='missing':self.pack.path.unlink()
    else:make_pack(self.pack.path);self.pack.path.write_bytes(self.pack.path.read_bytes()+b'changed')
    self.display(self.result);self.assertEqual([],self.diagrams());self.assertTrue(any('unavailable' in x.text() for x in self.w.feed.findChildren(QLabel)))
 def test_saved_asset_metadata_is_resolved_from_checked_pack_not_replayed_as_authority(self):
  result=copy.deepcopy(self.result);result['diagrams'][0]['figure']['asset']='media/not-present.png';self.display(result);self.assertEqual(1,len(self.diagrams()))
  with patch.object(self.w,'image_view') as viewer:
   self.diagrams()[0].click();self.assertEqual(1,viewer.call_count);pack,figure=viewer.call_args.args
   self.assertEqual(self.pack.digest,pack.digest);self.assertIn(figure['asset'],pack.data);self.assertNotEqual('media/not-present.png',figure['asset'])

if __name__=='__main__':unittest.main()

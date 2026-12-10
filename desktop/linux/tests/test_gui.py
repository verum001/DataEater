import sys,tempfile,unittest,time,json,threading
from pathlib import Path
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'src'))
from PySide6.QtWidgets import QApplication,QDialog,QVBoxLayout,QCheckBox,QComboBox,QLineEdit,QPlainTextEdit,QPushButton
from PySide6.QtCore import Qt
from dataeater_linux.gui import Window
from dataeater_linux import creation,packs,files
app=QApplication.instance() or QApplication([])

class Gui(unittest.TestCase):
 def setUp(self):
  self.tmp=tempfile.TemporaryDirectory();self.root=Path(self.tmp.name);self.w=Window('stable',self.root/'app');self.errors=[];self.w.error=lambda e:self.errors.append(str(e));self.w.show();app.processEvents()
 def tearDown(self):
  self.w.close();app.processEvents();self.tmp.cleanup()
 def wait(self):
  end=time.monotonic()+15
  while self.w.jobs.busy and time.monotonic()<end:app.processEvents();time.sleep(.01)
  app.processEvents();self.assertFalse(self.w.jobs.busy);self.assertEqual([],self.errors)
 def test_separate_profiles_and_bundled_pack(self):
  beta=Window('beta',self.root/'beta');beta.show();app.processEvents();self.assertNotEqual(self.w.store.root,beta.store.root);self.assertTrue(beta.beta);self.assertFalse(self.w.beta);self.assertEqual('File sorter',self.w.catalogue[0].name);beta.close()
 def test_settings_pages_construct_without_platform_dependencies(self):
  for name in ('models','packs','create_pack','benchmark','appearance','help'):
   d=QDialog(self.w);v=QVBoxLayout(d);getattr(self.w,'settings_'+name)(v,d);d.show();app.processEvents();self.assertGreater(v.count(),0);d.close()
 def test_in_chat_pack_controls_and_none(self):
  self.w.pack_combo.setCurrentIndex(1);app.processEvents();self.assertEqual('pack_start',self.w.session['messages'][-1]['kind']);self.assertTrue(any(b.text()=='Start' for b in self.w.feed.findChildren(QPushButton)))
  self.w.pack_combo.setCurrentIndex(0);app.processEvents();self.assertEqual([],self.w.active_packs);self.assertFalse(any(b.text()=='Start' for b in self.w.feed.findChildren(QPushButton) if b.isVisible()))
 def test_checkbox_does_not_scroll_and_only_checked_move(self):
  root=self.root/'source';root.mkdir()
  for n in range(15):(root/f'{n:02}.txt').write_text(str(n))
  self.w.pack_combo.setCurrentIndex(1);self.w.session['model']='invented-model';self.w.session['source:'+self.w.action_pack().digest]=str(root)
  self.w.command(self.w.action_pack(),'/folder');self.wait();self.assertEqual(15,len(self.w.plan['rows']))
  checks=[c for c in self.w.feed.findChildren(QCheckBox) if c.isVisible()];self.assertEqual(16,len(checks));scroll=self.w.scroll.verticalScrollBar();scroll.setValue(max(1,scroll.maximum()//2));before=scroll.value();checks[12].setChecked(False);app.processEvents();self.assertEqual(before,scroll.value());self.assertEqual(14,sum(r['selected'] for r in self.w.plan['rows']))
  next(b for b in self.w.feed.findChildren(QPushButton) if b.text()=='Confirm').click();self.wait();self.assertEqual(14,len(list((root/'Sorted/Documents').glob('*.txt'))));self.assertEqual(1,len(list(root.glob('*.txt'))));self.assertEqual('Done.',self.w.session['messages'][-1]['text'])
  self.w.new_chat();self.assertEqual({},self.w.session['progress'])
 def test_grounded_chat_worker_and_persistence(self):
  source=self.root/'manual.txt';source.write_text('The invented PX pump fuse is F7 rated4amps.\n'*8);pack=self.w.store.root/'packs/manual.dataeater';creation.create([source],'PX',pack);self.w.refresh_packs();self.w.session['model']='invented-model';self.w.pack_combo.setCurrentIndex(self.w.pack_combo.findData(pack.name))
  class Model:
   def generate(self,*a,**k):return 'The fuse is F7 [1].',{'load_seconds':0,'answer_seconds':.1}
   def close(self):pass
  self.w.engine=Model();self.w.composer.setPlainText('Which pump fuse?');self.w.send();self.wait();self.assertIn('F7',self.w.session['messages'][-1]['text']);self.assertTrue(self.w.session['messages'][-1]['sources']);self.assertEqual(self.w.session['messages'],self.w.store.sessions()[0]['messages'])
 def test_rating_updates_saved_benchmark(self):
  path=self.w.store.root/'benchmark/test.json';report={'date':'test','hardware':{},'rows':[{'model':'Invented','question':'Q','answer':'A','rating':None}]};path.write_text(json.dumps(report));self.w.append({'role':'assistant','text':'A','benchmark':{'file':path.name,'row':0}});self.w.render();app.processEvents();combo=next(c for c in self.w.feed.findChildren(QComboBox));combo.setCurrentIndex(4);app.processEvents();self.assertEqual(4,json.loads(path.read_text())['rows'][0]['rating']);self.assertIn('| 4',path.with_suffix('.md').read_text())
if __name__=='__main__':unittest.main()

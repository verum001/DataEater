import sys,tempfile,unittest,threading,copy,zipfile
from pathlib import Path
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'src'))
from dataeater_linux import creation,packs
from dataeater_linux.storage import Store
from dataeater_linux.vault import PublisherVault
class Extra(unittest.TestCase):
 def test_backup_restore_preserves_existing_keys(self):
  with tempfile.TemporaryDirectory() as temp:
   root=Path(temp);source=root/'source.txt';source.write_text('The invented PX pump fuse is F7 rated4amps.\n'*8);plain=root/'plain.dataeater';creation.create([source],'Test',plain)
   a=Store('stable',root/'a');v=PublisherVault(a,'invented-test-password');v.encrypt(plain,a.root/'packs/private.dataeater');backup=v.path.read_bytes()
   other=PublisherVault(Store('beta',root/'b'),'another-test-password');other.restore(backup,'invented-test-password');self.assertEqual(v.records,other.records)
   wrong=copy.deepcopy(other.records);wrong['private.dataeater']['key']='different';other.records=wrong
   with self.assertRaises(ValueError):other.restore(backup,'invented-test-password')
   self.assertEqual(wrong,other.records)
 def test_cancelled_build_never_publishes(self):
  with tempfile.TemporaryDirectory() as temp:
   root=Path(temp);source=root/'source.txt';source.write_text('Invented text. '*100);out=root/'out.dataeater';stop=threading.Event();stop.set()
   with self.assertRaises(InterruptedError):creation.create([source],'Test',out,stop=stop)
   self.assertFalse(out.exists())
 def test_ocr_review_zip_preserves_original_pdf(self):
  import pymupdf as fitz
  with tempfile.TemporaryDirectory() as temp:
   root=Path(temp);file=root/'scan.pdf';original=fitz.open();page=original.new_page();page.insert_text((70,100),'INVENTED PX SERVICE MANUAL',fontsize=22);page.insert_text((70,160),'Disconnect power before service.',fontsize=14);image=page.get_pixmap(matrix=fitz.Matrix(2,2));original.close();pdf=fitz.open();page=pdf.new_page();page.insert_image(page.rect,stream=image.tobytes('png'));pdf.save(file);pdf.close()
   out=root/'review.zip';creation.review_zip([file],out,True)
   with zipfile.ZipFile(out) as z:self.assertEqual(file.read_bytes(),z.read('source_files/scan.pdf'))
   pack=root/'checked.dataeater';creation.continue_review(out,pack);self.assertIn('INVENTED',' '.join(c['text'] for c in packs.read(pack).chunks))
 def test_all_160_pdf_names_checked_in_resumable_batches(self):
  import pymupdf as fitz,json,re,os
  from dataeater_linux import files
  with tempfile.TemporaryDirectory() as temp:
   root=Path(temp)/'Sorted';root.mkdir();original=Path(temp)/'master.pdf';doc=fitz.open();page=doc.new_page();page.insert_text((100,100),'Invented PX Service Manual',fontsize=24);page.insert_text((80,170),'Workshop instructions for invented PX model. '*6);doc.save(original);doc.close()
   for n in range(160):os.link(original,root/f'file{n:03}.pdf')
   class Model:
    def __init__(self):self.calls=0
    def generate(self,path,messages,*args):
     self.calls+=1;name=re.search(r'Existing name: ([^\n]+)',messages[0]['content']).group(1)
     return json.dumps({'title':Path(name).stem,'category':'Manuals'}),{}
   model=Model();ledger={};batches=0
   while True:
    plan=files.preview(root,ledger,model,'',threading.Event(),lambda _:None,{'batch_size':15,'ocr':'off'});batches+=1;self.assertEqual(160,plan['pdf_found'])
    if not plan['remaining']:break
    self.assertLess(batches,20)
   self.assertEqual(160,model.calls);self.assertEqual(11,batches);self.assertEqual(160,len(ledger));self.assertEqual(160,len(list(root.glob('*.pdf'))))
if __name__=='__main__':unittest.main()

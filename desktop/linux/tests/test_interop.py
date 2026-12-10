import sys,tempfile,unittest,json,base64,zipfile,threading,hashlib,io
from pathlib import Path
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'src'))
from dataeater_builder import illustrated
from dataeater_linux import packs,creation,downloads,files
class Interop(unittest.TestCase):
 def test_all_shared_android_python_illustrated_vectors(self):
  cases=json.loads(Path(__file__).with_name('illustrated-vectors.json').read_text())['cases']
  with tempfile.TemporaryDirectory() as temp:
   for case in cases:
    source=Path(temp)/(case['name']+'.zip');out=source.with_suffix('.dataeater');source.write_bytes(base64.b64decode(case['zip']))
    if case['accepted']:
     illustrated.build(source,out);pack=packs.read(out,True);self.assertEqual(1,len(pack.chunks));self.assertTrue(pack.figures(['c']))
     self.assertEqual(pack.digest,packs.read(out,False).digest)
    else:
     with self.assertRaises(ValueError):illustrated.build(source,out)
     self.assertFalse(out.exists())
 def test_review_zip_contains_unchanged_original_and_fingerprints(self):
  with tempfile.TemporaryDirectory() as temp:
   temp=Path(temp);source=temp/'manual.txt';source.write_text('The invented PX pump fuse is F7 rated4amps.\n'*8);review=temp/'review.zip';out=temp/'checked.dataeater';creation.review_zip([source],review)
   with zipfile.ZipFile(review) as z:
    self.assertEqual(source.read_bytes(),z.read('source_files/manual.txt'));self.assertIn('LLM_PROMPT.txt',z.namelist());self.assertTrue(any(x.startswith('original/') for x in z.namelist()))
   creation.continue_review(review,out);self.assertTrue(packs.read(out).chunks)
   with zipfile.ZipFile(review,'a') as z:z.writestr('../outside',b'bad')
   with self.assertRaises(ValueError):creation.continue_review(review,temp/'bad.dataeater')
   self.assertFalse((temp/'bad.dataeater').exists())
 def test_review_original_tampering_is_rejected(self):
  with tempfile.TemporaryDirectory() as temp:
   temp=Path(temp);source=temp/'manual.txt';source.write_text('The invented PX pump fuse is F7 rated4amps.\n'*8);review=temp/'review.zip';creation.review_zip([source],review)
   with zipfile.ZipFile(review) as z:data={n:z.read(n) for n in z.namelist()}
   data['source_files/manual.txt']=b'modified original'
   with zipfile.ZipFile(review,'w') as z:
    for n,b in data.items():z.writestr(n,b)
   with self.assertRaises(ValueError):creation.continue_review(review,temp/'bad.dataeater')
 def test_download_checksum_header_and_cancellation_cleanup(self):
  with tempfile.TemporaryDirectory() as temp:
   target=Path(temp)/'model.litertlm';body=b'LITERTLM'+b'invented-model';item={'url':'https://huggingface.co/invented/file','size':len(body),'digest':'sha256:'+hashlib.sha256(body).hexdigest()}
   with patch('urllib.request.urlopen',return_value=io.BytesIO(body)):downloads.download(item,target,threading.Event())
   self.assertEqual(body,target.read_bytes());target.unlink()
   item['digest']='sha256:'+'0'*64
   with patch('urllib.request.urlopen',return_value=io.BytesIO(body)):
    with self.assertRaises(ValueError):downloads.download(item,target,threading.Event())
   self.assertFalse(target.exists());self.assertEqual([],list(Path(temp).glob('.download-*')))
   stop=threading.Event();stop.set()
   with patch('urllib.request.urlopen',return_value=io.BytesIO(body)):
    with self.assertRaises(InterruptedError):downloads.download(item,target,stop)
   self.assertFalse(target.exists())
 def test_existing_destination_disambiguated_in_review(self):
  with tempfile.TemporaryDirectory() as temp:
   root=Path(temp);(root/'one.txt').write_text('one');(root/'Sorted/Documents').mkdir(parents=True);(root/'Sorted/Documents/one.txt').write_text('keep')
   plan=files.preview(root,{},None,'',threading.Event(),lambda _:None,{'batch_size':15,'ocr':'off'});self.assertEqual('Sorted/Documents/one (2).txt',plan['rows'][0]['target']);result=files.execute(plan,{});self.assertEqual([],result['errors']);self.assertEqual('keep',(root/'Sorted/Documents/one.txt').read_text())
if __name__=='__main__':unittest.main()

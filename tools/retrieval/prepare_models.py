#!/usr/bin/env python3
"""Prepare two pinned optional local exports. Network access requires explicit --download."""
import argparse, hashlib, json, shutil, urllib.request
from pathlib import Path

MODELS = {
 'minilm': ('sentence-transformers/all-MiniLM-L6-v2','1110a243fdf4706b3f48f1d95db1a4f5529b4d41',384,384,256,True),
 'distiluse': ('sentence-transformers/distiluse-base-multilingual-cased-v2','bfe45d0732ca50787611c0fe107ba278c7f3f889',512,768,128,False),
}
def digest(path):
 h=hashlib.sha256()
 with path.open('rb') as f:
  for b in iter(lambda:f.read(65536),b''): h.update(b)
 return h.hexdigest()
def main():
 p=argparse.ArgumentParser();p.add_argument('--input',type=Path);p.add_argument('--output',type=Path,required=True)
 p.add_argument('--download',action='store_true');a=p.parse_args()
 if not a.input and not a.download:p.error('Supply local --input or explicitly request --download')
 import numpy as np
 from safetensors.numpy import load_file
 manifests={}
 for name,(repo,revision,dim,hidden,max_tokens,lowercase) in MODELS.items():
  out=a.output/name;out.mkdir(parents=True,exist_ok=True)
  mappings={'vocab.txt':'vocab.txt','onnx/model_qint8_arm64.onnx':'model.onnx'}
  if name=='distiluse':mappings['2_Dense/model.safetensors']='dense.safetensors'
  for source,destination in mappings.items():
   dest=out/destination
   if a.input: shutil.copyfile(a.input/name/source,dest)
   else: urllib.request.urlretrieve(f'https://huggingface.co/{repo}/resolve/{revision}/{source}',dest)
  if name=='distiluse':
   dense=load_file(out/'dense.safetensors')
   assert dense['linear.weight'].shape==(512,768) and dense['linear.bias'].shape==(512,)
   (out/'dense.bin').write_bytes(np.concatenate([dense['linear.weight'].ravel(),dense['linear.bias']]).astype('<f4').tobytes())
   (out/'dense.safetensors').unlink()
  files={f:digest(out/f) for f in ['model.onnx','vocab.txt']+(['dense.bin'] if name=='distiluse' else [])}
  # The lock is shipped with source; downloaded binaries must match it, not just self-report a hash.
  lock=Path(__file__).with_name('models.lock.json')
  if lock.exists():assert files==json.loads(lock.read_text())[name]['files'],'Model export hash mismatch'
  config=dict(repository=repo,revision=revision,files=files,dimensions=dim,hiddenSize=hidden,maxTokens=max_tokens,
              lowercase=lowercase,pooling='disjoint-full-token-windows-mean-including-specials-v1',representation='onnx-qint8-arm64-cpu-ort1.23.2')
  (out/'embedding.json').write_text(json.dumps(config,sort_keys=True,indent=2)+'\n')
  if lock.exists():assert digest(out/'embedding.json')==json.loads(lock.read_text())[name]['bundleSha256'],'Model recipe identity mismatch'
  manifests[name]=config
  print(name,files)
 print(json.dumps(manifests,sort_keys=True,indent=2))
if __name__=='__main__':main()

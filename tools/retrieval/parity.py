#!/usr/bin/env python3
"""Generate independent Python/tokenizers/ORT reference vectors for Kotlin parity tests."""
import argparse,json,hashlib
from pathlib import Path
import numpy as np
import onnxruntime as rt
from tokenizers import Tokenizer
TEXTS=['Fuel pump fuse F7, 10 A.','Какой предохранитель топливного насоса?',
       'Затяните болт моментом 45 Нм.','Café, naïve, résumé; Ångström.',
       '中文测试 English', 'A\u00a0B\tC\nD — pressure: 380 bar.', '👩‍🔧 repair',
       'water radiator', '', 'pump '*310]
def main():
 p=argparse.ArgumentParser();p.add_argument('--prepared',type=Path,required=True);p.add_argument('--original',type=Path,required=True);p.add_argument('--output',type=Path,required=True);a=p.parse_args()
 refs=[]
 for name in ['minilm','distiluse']:
  d=a.prepared/name;c=json.loads((d/'embedding.json').read_text());tok=Tokenizer.from_file(str(a.original/name/'tokenizer.json'));tok.no_truncation();tok.no_padding()
  opt=rt.SessionOptions();opt.intra_op_num_threads=2;opt.inter_op_num_threads=1
  session=rt.InferenceSession(str(d/'model.onnx'),sess_options=opt,providers=['CPUExecutionProvider'])
  dense=np.fromfile(d/'dense.bin',dtype='<f4') if (d/'dense.bin').exists() else None
  for text in TEXTS:
   ids=tok.encode(text,add_special_tokens=False).ids;windows=[ids[i:i+c['maxTokens']-2] for i in range(0,len(ids),c['maxTokens']-2)] or [[]]
   pooled=np.zeros(c['hiddenSize'],dtype=np.float64);total=0
   for w in windows:
    x=np.array([[tok.token_to_id('[CLS]')]+w+[tok.token_to_id('[SEP]')]],dtype=np.int64)
    feed={'input_ids':x,'attention_mask':np.ones_like(x)}
    if any(v.name=='token_type_ids' for v in session.get_inputs()):feed['token_type_ids']=np.zeros_like(x)
    hidden=session.run(None,feed)[0][0];pooled+=hidden.astype(np.float64).sum(axis=0);total+=len(x[0])
   v=pooled/total
   if dense is not None:v=np.tanh(dense[:c['dimensions']*c['hiddenSize']].reshape(c['dimensions'],c['hiddenSize']).astype(np.float64)@v+dense[-c['dimensions']:])
   v=v.astype(np.float32);v=(v/np.sqrt(np.sum(v.astype(np.float64)**2))).astype(np.float32)
   refs.append(dict(model=name,text=text,tokens=ids,vector=v.tolist()))
 a.output.write_text(json.dumps(refs,ensure_ascii=False,indent=2)+'\n')
 print(len(refs),'Python reference vectors')
if __name__=='__main__':main()

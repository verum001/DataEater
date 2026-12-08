#!/usr/bin/env python3
"""Score frozen reference passage IDs; no answer-text matching or model grading."""
import argparse,hashlib,json,math,statistics
from pathlib import Path

def percentile(values,p):
 values=sorted(values);return values[max(0,math.ceil(p*len(values))-1)]
def main():
 p=argparse.ArgumentParser();p.add_argument('--benchmark',type=Path,required=True);p.add_argument('--raw',type=Path,required=True);p.add_argument('--output',type=Path,required=True);a=p.parse_args()
 questions={q['id']:q for q in json.loads((a.benchmark/'questions.json').read_text())};raw=json.loads(a.raw.read_text())
 corpus=json.loads((a.benchmark/'corpus.json').read_text());ids={c['id'] for c in corpus}
 rows=raw['results'];models=sorted({r['model'] for r in rows});assert len(rows)==len(questions)*len(models)
 assert len({(r['model'],r['id']) for r in rows})==len(rows)
 for r in rows:
  assert r['id'] in questions
  for method in ['lexical','hybrid']:assert len(r[method])<=10 and len(set(r[method]))==len(r[method]) and set(r[method])<=ids
 for qid in questions:
  baseline=[r['lexical'] for r in rows if r['id']==qid];assert all(x==baseline[0] for x in baseline)
 aggregates=[]
 for model in models:
  for scope in ['en','ru','ru-en','supplement','negative']:
   part=[r for r in rows if r['model']==model and (questions[r['id']]['scope']==scope and not r['id'].startswith(('negative:','supplement:')) if scope in ['en','ru','ru-en'] else r['id'].startswith(scope+':'))]
   for method in ['lexical','hybrid']:
    rank=[];times=[];positive=0
    for r in part:
     q=questions[r['id']];expected=set(q['expected']);found=r[method];positive+=bool(found)
     rank.append(next((i+1 for i,c in enumerate(found) if c in expected),math.inf))
     times.append(statistics.median(r[method+'_ms']))
    n=len(part)
    aggregates.append(dict(model=model,scope=scope,method=method,n=n,
      recall1=sum(x<=1 for x in rank)/n,recall3=sum(x<=3 for x in rank)/n,recall10=sum(x<=10 for x in rank)/n,
      mrr10=sum(1/x if x<=10 else 0 for x in rank)/n,candidate_return_rate=positive/n,
      query_median_ms=statistics.median(times),query_p95_ms=percentile(times,.95)))
 out=dict(schema=1,raw_sha256=hashlib.sha256(a.raw.read_bytes()).hexdigest(),
          provenance=json.loads((a.benchmark/'provenance.json').read_text()),costs=raw['costs'],metrics=aggregates,
          recommendation='Keep lexical default; Android resource/energy validation and independent manual/no-answer review pending. Candidate ranks are not answer verification.')
 a.output.write_text(json.dumps(out,indent=2,ensure_ascii=False)+'\n')
 for x in aggregates: print(f"{x['model']:9} {x['scope']:10} {x['method']:7} n={x['n']:3} R@3={x['recall3']:.3f} MRR={x['mrr10']:.3f} p95={x['query_p95_ms']:.2f}ms returned={x['candidate_return_rate']:.3f}")
if __name__=='__main__':main()

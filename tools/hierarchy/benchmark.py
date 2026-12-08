from pathlib import Path
from dataclasses import dataclass
from functools import cached_property
import json,time,statistics,tracemalloc,zipfile,hashlib,copy
import hierarchy as h
from lexical_reference import Search
PROJECT=Path(__file__).resolve().parents[2]
import argparse,tempfile
parser=argparse.ArgumentParser(description='Frozen invented text-fixture benchmark, not an app pack reader.')
parser.add_argument('--output-dir',type=Path)
args=parser.parse_args()
scratch=tempfile.TemporaryDirectory(prefix='dataeater-hierarchy-benchmark-')
ROOT=args.output_dir or Path(scratch.name)
ROOT.mkdir(parents=True,exist_ok=True)
@dataclass
class Pack:
 path:Path
 manifest:dict
 data:dict
 digest:str
 sources:list
 chunks:list
 def figures(self,ids):return []
 @cached_property
 def structure(self):return h.Index(self.sources,self.chunks)
def read(path):
 with zipfile.ZipFile(path) as z:
  return Pack(path,json.loads(z.read('manifest.json')),{},'',json.loads(z.read('sources.json')),[json.loads(x) for x in z.read('chunks.jsonl').splitlines()])
src=PROJECT/'examples/hierarchy'
pack=read(src/'invented_hierarchy.dataeater');questions=json.loads((src/'questions.json').read_text());rows=[]
search=Search([pack])
for q in questions:
 primary=search.search(q['query'],3);expanded=search.with_parent_context(q['query'],3)
 old=[c['id'] for _,c in primary];new=[c['id'] for _,c in expanded]
 rows.append(dict(q,primary_results=old,expanded_results=new,primary_hit=q['primary'] in old if q['primary'] else not old,unchanged_primary=new[:len(old)]==old,parents_before=sum(x in old for x in q['parents']),parents_after=sum(x in new for x in q['parents']),added_chars=sum(len(c['text'])+len(c.get('section',''))+200 for _,c in expanded[len(primary):])))
# Measure warmed in-memory construction/search separately from archive IO and model inference.
def measure(make):
 samples=[];peaks=[]
 for _ in range(25):
  tracemalloc.start();start=time.perf_counter();obj=make();samples.append((time.perf_counter()-start)*1000);peaks.append(tracemalloc.get_traced_memory()[1]);tracemalloc.stop()
 return dict(median_ms=statistics.median(samples),median_python_peak_bytes=statistics.median(peaks))
base=Pack(pack.path,pack.manifest,pack.data,pack.digest,[{k:v for k,v in s.items() if k!='hierarchy'} for s in pack.sources],pack.chunks)
index_base=measure(lambda:Search([base]));index_new=measure(lambda:(Search([pack]),h.Index(pack.sources,pack.chunks)))
latency={}
for name,fn in [('lexical',search.search),('parent_context',search.with_parent_context)]:
 vals=[]
 for _ in range(25):
  for q in questions:
   t=time.perf_counter();fn(q['query'],3);vals.append((time.perf_counter()-t)*1000)
 latency[name]=dict(median_ms=statistics.median(vals),p95_ms=sorted(vals)[int(.95*(len(vals)-1))])
# Repack the identical archive with only optional hierarchy removed, recomputing sources fingerprint.
with zipfile.ZipFile(pack.path) as z:data={n:z.read(n) for n in z.namelist()}
plain=json.dumps(base.sources,ensure_ascii=False,indent=2).encode()+b'\n';m=json.loads(data['manifest.json']);m['files']['sources.json']['sha256']='sha256:'+hashlib.sha256(plain).hexdigest();data['sources.json']=plain;data['manifest.json']=(json.dumps(m,indent=2)+'\n').encode()
without=ROOT/'example-without-hierarchy.dataeater'
with zipfile.ZipFile(without,'w',zipfile.ZIP_DEFLATED) as z:
 for n,b in data.items():z.writestr(n,b)
report=dict(cases=rows,primary_hits=sum(r['primary_hit'] for r in rows),primary_unchanged=all(r['unchanged_primary'] for r in rows),parent_links_total=sum(len(r['parents']) for r in rows),parent_links_before=sum(r['parents_before'] for r in rows),parent_links_after=sum(r['parents_after'] for r in rows),pack_with_bytes=pack.path.stat().st_size,pack_without_bytes=without.stat().st_size,optional_uncompressed_bytes=len(json.dumps([s['hierarchy'] for s in pack.sources],ensure_ascii=False).encode()),index_without=index_base,index_with=index_new,search=latency,scope='Eight invented validation questions, not independently validated accuracy evidence. Python allocations exclude native/runtime memory. Host only; no phone/battery evidence.')
(ROOT/'measurements.json').write_text(json.dumps(report,ensure_ascii=False,indent=2));print(json.dumps({k:v for k,v in report.items() if k!='cases'},indent=2))

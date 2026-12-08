from pathlib import Path
import json,time,tracemalloc,statistics
import hierarchy as h
from lexical_reference import Search
class Pack:
 def __init__(self,*args):self.chunks=args[-1];self.data={}
 def figures(self,ids):return []
chunks=[]
for chapter in range(100):
 for section in range(5):
  for paragraph in range(10):
   i=len(chunks);chunks.append(dict(id=f'c{i}',source_id='s',page=chapter*5+section+1,section=f'{chapter}.{section} Inspection',search_context=f'{chapter} Service > {chapter}.{section} Inspection',text=f'Invented inspection paragraph {paragraph}, training group {chapter}, section {section}. Isolate the fixture before maintenance.'))
meta=h.from_chunks('s','Invented scale fixture',chunks,500,'bookmark');source={'id':'s','title':'Invented scale fixture','hierarchy':meta};pack=Pack(Path('scale.dataeater'),{}, {},'test',[source],chunks)
report={'passages':len(chunks),'nodes':len(meta['nodes']),'metadata_bytes':len(json.dumps(meta,ensure_ascii=False,separators=(',',':')).encode()),'scope':'Invented scalability mechanics; no retrieval quality inference.'}
for name,fn in [('lexical',lambda:Search([pack])),('hierarchy_only',lambda:h.Index([source],chunks))]:
 times=[];peaks=[]
 for _ in range(3):
  tracemalloc.start();t=time.perf_counter();obj=fn();times.append((time.perf_counter()-t)*1000);peaks.append(tracemalloc.get_traced_memory()[1]);tracemalloc.stop()
 report[name]={'median_ms':statistics.median(times),'median_python_peak_bytes':statistics.median(peaks)}
print(json.dumps(report,indent=2))

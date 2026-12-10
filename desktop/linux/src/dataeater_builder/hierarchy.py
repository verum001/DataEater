"""Source hierarchy v1 and opt-in v2 required evidence; original text is never rewritten."""
import json,re
from collections import defaultdict

MAX_BYTES=1024*1024
MAX_NODES=8192
MAX_LINKS=100000
MAX_DEPTH=12
MAX_REQUIRED=8
KINDS={'document','chapter','section','subsection','paragraph','table','figure','procedure'}
STATUSES={'publisher','reviewed','candidate'}
ORIGINS={'bookmark','manual','heading','numbering','typography','ocr','legacy'}
ID=re.compile(r'[A-Za-z0-9._:-]{1,128}\Z')


def need(condition,message):
    if not condition:raise ValueError('Invalid hierarchy: '+message)


def validate(value,source_id,chunks):
    """Linear, nonrecursive validation. Parents precede children; no cycles or cross-source links."""
    need(isinstance(value,dict),'fields')
    version=value.get('version')
    need(type(version) is int and version in (1,2),'version')
    fields={'version','source_id','total_pages','nodes'}
    need(set(value)==fields|({'required_context'} if version==2 else set()),'fields')
    need(value['source_id']==source_id,'source identity')
    total=value['total_pages'];need(type(total) is int and 1<=total<=100000,'page count')
    need(len(json.dumps(value,ensure_ascii=False,separators=(',',':')).encode())<=MAX_BYTES,'metadata too large')
    rows=value['nodes'];need(isinstance(rows,list) and 1<=len(rows)<=MAX_NODES,'node count')
    own={c['id']:c for c in chunks if c['source_id']==source_id}
    nodes={};owners={};depths={};links=0
    for n in rows:
        need(isinstance(n,dict) and set(n)<= {'id','parent_id','kind','title','page_start','page_end','status','origin','passage_ids','related_ids'} and {'id','parent_id','kind','title','page_start','page_end','status','origin','passage_ids'}<=set(n),'node fields')
        key=n['id'];need(isinstance(key,str) and ID.fullmatch(key) and key not in nodes,'duplicate/invalid node ID')
        need(isinstance(n['kind'],str) and isinstance(n['status'],str) and isinstance(n['origin'],str) and n['kind'] in KINDS and n['status'] in STATUSES and n['origin'] in ORIGINS,'type/evidence')
        need(n['status']!='publisher' or n['origin']=='bookmark','publisher status requires bookmark evidence')
        need(isinstance(n['title'],str) and 1<=len(n['title'])<=240,'title')
        start,end=n['page_start'],n['page_end'];need(type(start) is int and type(end) is int and 1<=start<=end<=total,'page range')
        parent=n['parent_id']
        if not nodes:
            need(parent is None and n['kind']=='document' and start==1 and end==total,'document root')
            depths[key]=1
        else:
            need(isinstance(parent,str) and parent in nodes and n['kind']!='document','parent/order/cycle')
            ancestor=nodes[parent];need(ancestor['page_start']<=start<=end<=ancestor['page_end'],'parent range')
            depths[key]=depths[parent]+1;need(depths[key]<=MAX_DEPTH,'depth')
        refs=n['passage_ids'];related=n.get('related_ids',[])
        need(isinstance(refs,list) and isinstance(related,list) and len(related)<=8,'links')
        links+=len(refs)+len(related);need(links<=MAX_LINKS,'too many links')
        need(all(isinstance(x,str) for x in refs+related),'link identifiers')
        need(len(set(refs))==len(refs) and len(set(related))==len(related),'duplicate links')
        for cid in refs:
            need(cid in own and cid not in owners,'missing/cross-source/duplicate passage')
            c=own[cid];last=c.get('page_end',c['page']);need(type(c['page']) is int and type(last) is int and start<=c['page']<=last<=end,'passage range')
            owners[cid]=key
        nodes[key]=n
    for key,n in nodes.items():
        need(all(x in nodes and x!=key for x in n.get('related_ids',[])),'related section')
    if version==2:
        required=value['required_context']
        need(isinstance(required,dict) and 1<=len(required)<=MAX_LINKS,'required context map')
        for cid,refs in required.items():
            need(isinstance(cid,str) and cid in owners,'required passage/source')
            need(isinstance(refs,list) and 1<=len(refs)<=MAX_REQUIRED,'required context count')
            need(all(isinstance(x,str) and x in owners for x in refs),'required context/source')
            need(len(set(refs))==len(refs) and cid not in refs,'required context duplicate/self')
            # One explicit layer only: no cycles, hidden recursive expansion or inferred links.
            need(not any(x in required for x in refs),'nested required context')
            need(all(nodes[owners[x]]['status'] in ('reviewed','publisher') for x in [cid]+refs),'unreviewed required context')
            links+=len(refs);need(links<=MAX_LINKS,'too many links')
    return nodes,owners


def from_chunks(source_id,title,chunks,total_pages,origin='legacy'):
    """Use existing ancestry only. Plain heading guesses are explicitly flat candidates.

    Repeated paths in nonadjacent runs get distinct nodes. No missing heading level
    is synthesized from a numbering pattern. Paragraphs remain the original chunks.
    """
    rows=[dict(id='n0',parent_id=None,kind='document',title=(title or source_id)[:240],page_start=1,page_end=total_pages,status='candidate',origin='legacy',passage_ids=[])]
    active=[];previous=[]
    for c in chunks:
        if c['source_id']!=source_id:continue
        path=[x.strip() for x in c.get('search_context','').split(' > ') if x.strip()]
        if not path and c.get('section'):path=[c['section']]
        need(len(path)<MAX_DEPTH,'source ancestry too deep')
        common=0
        while common<min(len(path),len(previous)) and path[common]==previous[common]:common+=1
        active=active[:common]
        need(len(rows)+len(path)-common<=MAX_NODES,'node count')
        for level,heading in enumerate(path[common:],common):
            key='n'+str(len(rows));parent=active[-1]['id'] if active else 'n0'
            node=dict(id=key,parent_id=parent,kind=('chapter' if level==0 else 'section' if level==1 else 'subsection'),title=heading[:240],page_start=c['page'],page_end=c.get('page_end',c['page']),status='publisher' if origin=='bookmark' and c.get('search_context') else 'candidate',origin='bookmark' if origin=='bookmark' and c.get('search_context') else 'heading',passage_ids=[])
            rows.append(node);active.append(node)
        for node in active:node['page_end']=max(node['page_end'],c.get('page_end',c['page']))
        (active[-1] if active else rows[0])['passage_ids'].append(c['id']);previous=path
    result=dict(version=1,source_id=source_id,total_pages=total_pages,nodes=rows)
    validate(result,source_id,chunks)
    return result


def records(chunks):
    return [dict(id=c.chunk_id,source_id=c.source_id,page=c.page_start,page_end=c.page_end,section=c.section,search_context=c.search_context,text=c.text) for c in chunks]


def attach(build):
    """After final IDs settle, add optional navigation without changing factual text."""
    build.finalise();rows=records(build.chunks);groups=defaultdict(list)
    for c in rows:groups[c['source_id']].append(c)
    metadata_bytes=0
    for source in build.sources:
        own=groups[source.source_id]
        total=source.preparation_quality.get('total_pages') or max((c['page_end'] for c in own),default=1)
        automatic=not source.hierarchy
        if automatic:
            try:source.hierarchy=from_chunks(source.source_id,source.title,own,total,source.hierarchy_origin)
            except ValueError as problem:
                # Optional inferred navigation must not prevent a valid text pack.
                if str(problem) not in {'Invalid hierarchy: source ancestry too deep','Invalid hierarchy: node count','Invalid hierarchy: metadata too large','Invalid hierarchy: too many links'}:raise
                source.preparation_quality['hierarchy_review']={'status':'omitted','reason':str(problem)}
                continue
        validate(source.hierarchy,source.source_id,own)
        cost=len(json.dumps(source.hierarchy,ensure_ascii=False,separators=(',',':')).encode())
        if metadata_bytes+cost>4*MAX_BYTES and automatic:
            source.hierarchy={};source.preparation_quality['hierarchy_review']={'status':'omitted','reason':'pack metadata limit'};continue
        metadata_bytes+=cost;need(metadata_bytes<=4*MAX_BYTES,'pack metadata too large')


class Index:
    """Source-local parent/sibling/related navigation; no recursive subtree expansion."""
    def __init__(self,sources,chunks):
        self.sources={};self.chunks={c['id']:c for c in chunks};self.bytes=0;self.requirements={}
        groups=defaultdict(list)
        for c in chunks:groups[c['source_id']].append(c)
        for source in sources:
            if 'hierarchy' not in source:continue
            self.bytes+=len(json.dumps(source['hierarchy'],ensure_ascii=False,separators=(',',':')).encode());need(self.bytes<=4*MAX_BYTES,'pack metadata too large')
            self.sources[source['id']]=validate(source['hierarchy'],source['id'],groups[source['id']])
            self.requirements[source['id']]=source['hierarchy'].get('required_context',{})

    def required(self,chunk):
        """Explicit source-local evidence, not primary code identity or optional ancestry."""
        return [self.chunks[cid] for cid in self.requirements.get(chunk['source_id'],{}).get(chunk['id'],[])]

    def neighbours(self,source_id,node_id):
        nodes,_=self.sources[source_id];n=nodes[node_id]
        return {'parent':n['parent_id'],'siblings':[k for k,v in nodes.items() if k!=node_id and v['parent_id']==n['parent_id']], 'related':n.get('related_ids',[])}

    def parents(self,chunk):
        entry=self.sources.get(chunk['source_id'])
        if not entry:return
        nodes,owners=entry;key=owners.get(chunk['id'])
        while key:
            n=nodes[key]
            # Unreviewed guesses never acquire trusted ancestry through a parent.
            if n['status'] not in ('publisher','reviewed'):break
            key=n['parent_id']
            if key:
                parent=nodes[key]
                if parent['status'] not in ('publisher','reviewed'):break
                for cid in parent['passage_ids']:yield self.chunks[cid]

    def expand(self,primary,question,code_pattern=None,max_passages=2,max_chars=2000):
        """Append complete parent passages; preserve primary order and exact-code checks."""
        need(type(max_passages) is int and 0<=max_passages<=2 and type(max_chars) is int and 0<=max_chars<=2000,'context budget')
        result=list(primary);seen={c['id'] for c in primary};remaining=max_chars;added=0
        for c in primary:
            for parent in self.parents(c):
                if added>=max_passages:return result
                if parent['id'] in seen:continue
                cost=len(parent['text'])+len(parent.get('section',''))+200
                if cost>remaining:continue
                if code_pattern and not (code_pattern.search(parent['text']) or code_pattern.search(parent.get('section',''))):continue
                result.append(parent);seen.add(parent['id']);remaining-=cost;added+=1
        return result

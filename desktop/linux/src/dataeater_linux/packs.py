from pathlib import Path
from dataclasses import dataclass
import json,zipfile,hashlib,re,math,base64,datetime
from functools import cached_property
from collections import Counter,defaultdict
from dataeater_builder import packaging as p
from .retrieval import explicit_code_pattern

@dataclass
class Pack:
    path:Path
    manifest:dict
    data:dict
    digest:str
    sources:list
    chunks:list
    definition:dict|None=None
    @property
    def name(self):return self.manifest.get('name',self.path.stem)
    @property
    def locked(self):return self.manifest.get('encryption','none')!='none' and not self.chunks
    @cached_property
    def figure_links(self):
        links=defaultdict(list)
        if 'figures.json' in self.data:
            for f in p._json_loads(self.data['figures.json'].decode())['figures']:
                for cid in f['passage_ids']:links[cid].append(f)
        return links
    def figures(self,ids):
        found={}
        for cid in ids:
            for figure in self.figure_links.get(cid,[]):found[figure['id']]=figure
        return list(found.values())
    @cached_property
    def structure(self):
        from dataeater_builder.hierarchy import Index
        return Index(self.sources,self.chunks)

TOOLS={'files.list','files.read_metadata','files.create_directory','files.rename','files.move'}
COMMANDS={'/help','/folder','/change-folder','/default-folder','/scan','/plan','/names','/check','/cancel'}
def definition(value):
    if not isinstance(value,dict) or value.get('format') not in ('dataeater-pack','dataeater-module'):raise ValueError('Unsupported pack definition.')
    if type(value.get('format_version')) is not int or value['format_version']!=1:raise ValueError('Unsupported pack version.')
    if not isinstance(value.get('id'),str) or not re.fullmatch(r'[A-Za-z0-9._-]{1,160}',value['id']):raise ValueError('Invalid pack identity.')
    a=value.get('action_pack',{})
    if not isinstance(a,dict) or not set(a.get('allowed_tools',[]))<=TOOLS:raise ValueError('Unsupported native tools.')
    ui=value.get('chat_ui',{})
    if ui.get('version')!=1 or not isinstance(ui.get('start'),dict):raise ValueError('Pack has no supported chat interface.')
    start=ui['start'];buttons=start.get('buttons',[])
    if not 1<=len(buttons)<=6 or any(b.get('command') not in COMMANDS or not isinstance(b.get('label'),str) or len(b['label'])>80 for b in buttons):raise ValueError('Invalid chat buttons.')
    for key in ('title','text'):
        if not isinstance(start.get(key),str) or len(start[key])>4000:raise ValueError('Invalid chat card.')
    w=ui.get('workflow')
    if w:
        if set(w)-{'tool','default_source','batch_size','ocr'} or w.get('tool')!='files.review' or w.get('default_source') not in ('downloads','selected') or type(w.get('batch_size')) is not int or not 1<=w['batch_size']<=15 or w.get('ocr') not in ('auto','off'):raise ValueError('Unsupported file-review workflow.')
        if not TOOLS<=set(a.get('allowed_tools',[])) or 'folder.organise' not in a.get('requested_permissions',[]):raise ValueError('Missing file-review capabilities.')
    return value

def payload(manifest,data):
    sources=p._json_loads(data['sources.json'].decode('utf-8'));chunks=[p._json_loads(x) for x in data['chunks.jsonl'].decode('utf-8').splitlines() if x.strip()]
    if not isinstance(sources,list) or len(sources)>10000 or len(chunks)>100000:raise ValueError('Invalid pack counts.')
    for records in (sources,chunks):
        ids=[r.get('id') for r in records]
        if any(not isinstance(i,str) or not i or len(i)>256 for i in ids) or len(set(ids))!=len(ids):raise ValueError('Invalid or duplicate identifiers.')
    known={s['id']:s for s in sources}
    for c in chunks:
        if c.get('source_id') not in known or not isinstance(c.get('text'),str) or len(c['text'])>65536:raise ValueError('Invalid passage/source.')
        if type(c.get('page')) is not int or c['page']<1:raise ValueError('Invalid source page.')
    if manifest.get('counts')!={'documents':len(sources),'chunks':len(chunks)}:raise ValueError('Manifest counts do not match.')
    from dataeater_builder.hierarchy import Index
    Index(sources,chunks)
    return sources,chunks

def read(path,beta=False):
    path=Path(path)
    if path.stat().st_size>p.MAX_PACKAGE_BYTES:raise ValueError('Pack is too large.')
    digest=hashlib.sha256(path.read_bytes()).hexdigest()
    with zipfile.ZipFile(path) as z:
        names=z.namelist();p.check_entry_count(names,str(path))
        if not names or names[0]!='manifest.json':raise ValueError('Manifest must be first.')
        raw=p.read_entry_capped(z,'manifest.json',str(path));m=p._json_loads(raw.decode('utf-8'))
        if m.get('pack_type')=='action' or 'pack.json' in names:
            if names!=['manifest.json','pack.json'] or path.stat().st_size>128*1024 or len(raw)>32768 or m.get('format')!='dataeater' or m.get('format_version')!=1 or m.get('encryption')!='none':raise ValueError('Invalid action container.')
            rawpack=p.read_entry_capped(z,'pack.json',str(path))
            if len(rawpack)>32768 or m.get('files',{}).get('pack.json',{}).get('sha256')!='sha256:'+hashlib.sha256(rawpack).hexdigest():raise ValueError('Pack integrity failed.')
            d=definition(p._json_loads(rawpack.decode()))
            if m.get('pack_id')!=d['id'] or m.get('name')!=d['name']:raise ValueError('Pack identities differ.')
            return Pack(path,m,{'pack.json':rawpack},digest,[],[],d)
    m,data=p.read_package(path)
    if m.get('encryption','none')!='none':return Pack(path,m,data,digest,[],[])
    sources,chunks=payload(m,data)
    return Pack(path,m,data,digest,sources,chunks)

class DeviceVault:
    def __init__(self,store):self.store=store;self.key=None;self.licences={}
    def open(self,password):
        from cryptography.hazmat.primitives import serialization
        path=self.store.root/'vault/device.pem'
        if not password or len(password)<10:raise ValueError('Use a vault password of at least10characters.')
        if path.exists():self.key=serialization.load_pem_private_key(path.read_bytes(),password.encode())
        else:
            from .storage import atomic
            self.key=p.generate_device_keypair()
            atomic(path,self.key.private_bytes(serialization.Encoding.PEM,serialization.PrivateFormat.PKCS8,serialization.BestAvailableEncryption(password.encode())))
        return p.make_request_code(self.key.public_key())
    def unlock(self,pack,code):
        if self.key is None:raise ValueError('Open the device vault first.')
        licence=p.decode_licence(code)
        if licence.get('format')!=p.LICENCE_FORMAT or type(licence.get('version')) is not int or licence['version']!=p.LICENCE_VERSION:raise ValueError('Unsupported licence.')
        public=p.read_creator_public_key(pack.manifest.get('creator_public_key',''))
        if not p.verify_licence(licence,public):raise ValueError('Licence signature is invalid.')
        if p.require_database_id(licence.get('database_id'))!=pack.manifest['database_id']:raise ValueError('Licence is for another database.')
        if 'database_fingerprint' in licence and licence['database_fingerprint']!=p.database_fingerprint(pack.manifest):raise ValueError('Licence is for another encrypted file.')
        expiry=licence.get('expiry')
        if expiry is not None and (not isinstance(expiry,str) or expiry and datetime.date.today()>datetime.date.fromisoformat(expiry)):raise ValueError('Licence expired.')
        key=p.unwrap_content_key(licence['wrap'],self.key)
        decrypted=p.decrypt_payload(p.EncryptedPayload(p._decode64(pack.manifest['payload_nonce']),pack.data['payload.enc']),key)
        data=dict(pack.data,**{'sources.json':decrypted['sources'].encode(),'chunks.jsonl':decrypted['chunks'].encode()})
        sources,chunks=payload(pack.manifest,data)
        self.licences[pack.digest]=code
        return Pack(pack.path,pack.manifest,data,pack.digest,sources,chunks)
    def recheck(self,pack,beta=False):
        current=read(pack.path,beta)
        if current.digest!=pack.digest:raise ValueError('Selected pack changed. Import or select it again.')
        if current.locked:
            code=self.licences.get(pack.digest)
            if not code:raise ValueError('Unlock this pack first.')
            return self.unlock(current,code)
        return current

STOP=set('the a an it its they them their we us you your i he she his her is are was were be been being am of to in on at by for with from as and or but if so than then that this these those there here into about after before over under up down out off what which when where how why who whose does do did can will would should could have has had not no yes get got make use using used one two may must shall all any some more most such also just very many much'.split())
STOP.update('что кто где когда как почему зачем сколько какой какая какое какие какого какую каком каким каких каков какова каково каковы чего чему чем кого кому кем'.split())
def tokenize(text):
    words=[w for w in re.findall(r'[^\W_]+',text.lower()) if len(w)>=2 and w not in STOP]
    return [w[:-1] if len(w)>=5 and w.endswith('s') and not w.endswith(('ss','us','is')) and w.isascii() and w.isalpha() else w for w in words]

class ContextResults(list):
    """List-compatible context with primary provenance separate from optional parents."""
    def __init__(self,rows,primary):
        super().__init__(rows)
        self.primary_keys={(id(p),c['id']) for p,c in primary}

class Search:
    def __init__(self,packs):
        self.rows=[];self.postings=defaultdict(set)
        for pack in packs:
            page_index={ (p['source_id'],p['page']):p for p in json.loads(pack.data.get('pages.json',b'{"pages":[]}'))['pages'] }
            for c in pack.chunks:
                if len(re.findall(r'[.·…]{3,}\s*\d+(?:-\d+)?\s*(?:\n|$)',c['text']))>=2:continue
                terms=Counter(tokenize(c['text']));heads=set(tokenize(c.get('section','')+' '+c.get('search_context','')))
                page=page_index.get((c['source_id'],c['page']),{})
                heads.update(tokenize(' '.join(page.get('section_path',[]))+' '+page.get('description','')))
                for f in pack.figures([c['id']]):heads.update(tokenize(f.get('caption','')+' '+f.get('description','')))
                i=len(self.rows);self.rows.append((pack,c,terms,heads,sum(terms.values())))
                for w in terms.keys()|heads:self.postings[w].add(i)
        self.average=sum(r[4] for r in self.rows)/max(1,len(self.rows)) or 1
    def search(self,question,limit=6):
        terms=list(dict.fromkeys(tokenize(question)));scores=defaultdict(float);matched=defaultdict(set)
        required_code=explicit_code_pattern(question)
        for term in terms:
            words=[term] if term in self.postings else [w for w in self.postings if len(term)>=4 and term.isalpha() and w.startswith(term)]
            ids=set().union(*(self.postings[w] for w in words)) if words else set()
            rarity=math.log(1+(len(self.rows)-len(ids)+.5)/(len(ids)+.5))
            for i in sorted(ids):
                _,_,freq,heads,length=self.rows[i];f=sum(freq[w] for w in words)
                scores[i]+=rarity*(f*2.2/(f+1.2*(.25+.75*length/self.average))+.65*any(w in heads for w in words));matched[i].add(term)
        # Descriptive page/figure metadata may aid ranking, but cannot supply code identity.
        eligible=(i for i in scores if required_code is None or required_code.search(self.rows[i][1]['text']) or required_code.search(self.rows[i][1].get('section','')))
        ranked=sorted(eligible,key=lambda i:(-scores[i]*(.5+len(matched[i])/max(1,len(terms)))*(1.25 if len(terms)>1 and question.strip().lower() in self.rows[i][1]['text'].lower() else 1),i))[:limit]
        return [(self.rows[i][0],self.rows[i][1]) for i in ranked]

    def with_parent_context(self,question,limit=6):
        primary=self.search(question,limit);result=list(primary);remaining=2000;added=0
        # A global primary search always runs first; hierarchy cannot hide another branch.
        for pack in dict.fromkeys(id(p) for p,_ in primary):
            selected=[(p,c) for p,c in primary if id(p)==pack];p=selected[0][0]
            expanded=p.structure.expand([c for _,c in selected],question,explicit_code_pattern(question),2-added,remaining)
            for c in expanded[len(selected):]:
                result.append((p,c));remaining-=len(c['text'])+len(c.get('section',''))+200;added+=1
        return ContextResults(result,primary)

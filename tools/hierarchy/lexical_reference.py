"""Frozen Linux Beta lexical validation reference,8December2026; not an alternate app backend."""
import re,math,json
from collections import Counter,defaultdict
from retrieval_reference import explicit_code_pattern
STOP=set('the a an it its they them their we us you your i he she his her is are was were be been being am of to in on at by for with from as and or but if so than then that this these those there here into about after before over under up down out off what which when where how why who whose does do did can will would should could have has had not no yes get got make use using used one two may must shall all any some more most such also just very many much'.split())
STOP.update('что кто где когда как почему зачем сколько какой какая какое какие какого какую каком каким каких каков какова каково каковы чего чему чем кого кому кем'.split())
def tokenize(text):
    words=[w for w in re.findall(r'[^\W_]+',text.lower()) if len(w)>=2 and w not in STOP]
    return [w[:-1] if len(w)>=5 and w.endswith('s') and not w.endswith(('ss','us','is')) and w.isascii() and w.isalpha() else w for w in words]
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
        return result

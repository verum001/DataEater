"""Bounded whole-evidence planning. Links never establish primary search identity."""
from dataclasses import dataclass


def key(entry):
    pack,chunk=entry
    return id(pack),chunk['id']


@dataclass
class Group:
    head:tuple
    required:list
    primary:bool


class Plan:
    def __init__(self,found,max_chars=12500):
        self.groups=[]
        primary=getattr(found,'primary_keys',{key(row) for row in found})
        for pack,chunk in found:
            head=(pack,chunk)
            if key(head) not in primary and key(head) in {key(x) for x in self.entries()}:
                continue
            group=Group(head,[(pack,c) for c in pack.structure.required(chunk)],key(head) in primary)
            self.groups.append(group)
            # Dependencies are never partially accepted to fill the character envelope.
            if sum(len(c['text'])+len(c.get('section',''))+200 for _,c in self.entries())>max_chars:
                self.groups.pop()

    def entries(self):
        rows=[];seen=set()
        for row in [g.head for g in self.groups]+[r for g in self.groups for r in g.required]:
            identity=key(row)
            if identity not in seen:seen.add(identity);rows.append(row)
        return rows

    def trim(self):
        """Remove a whole tail group; refuse rather than split the final evidence unit."""
        if len(self.groups)<=1:return False
        self.groups.pop();return True

    def context(self):
        entries=self.entries();numbers={key(row):i+1 for i,row in enumerate(entries)}
        required_by={}
        for group in self.groups:
            for row in group.required:
                required_by.setdefault(key(row),[]).append(numbers[key(group.head)])
        parts=[]
        for i,(pack,c) in enumerate(entries):
            owners=required_by.get(key((pack,c)),[])
            relation=(' · Required source context for '+', '.join('['+str(n)+']' for n in owners)) if owners else ''
            parts.append(f'[{i+1}] {pack.name}, source {c["source_id"]}, PDF page {c["page"]}, {c.get("section","")}{relation}\n{c["text"]}')
        return '\n\n'.join(parts)

    def diagrams(self):
        # Main means highest-ranked retained primary with a linked figure, not certified relevance.
        main=set()
        for group in self.groups:
            if group.primary:
                pack,c=group.head;figures=pack.figures([c['id']])
                if figures:
                    main={(id(pack),f['id']) for f in figures};break
        found={}
        for pack,c in self.entries():
            for f in pack.figures([c['id']]):
                identity=(id(pack),f['id'])
                found[identity]={'file':pack.path.name,'sha256':pack.digest,'figure':f,
                                 'role':'primary' if identity in main else 'support'}
        return sorted(found.values(),key=lambda d:d['role']!='primary')

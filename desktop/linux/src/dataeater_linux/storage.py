from pathlib import Path
import json,os,tempfile,uuid,time

def atomic(path,data):
    path=Path(path);path.parent.mkdir(parents=True,exist_ok=True,mode=0o700)
    fd,name=tempfile.mkstemp(prefix='.pending-',dir=path.parent)
    try:
        with os.fdopen(fd,'wb') as f:
            f.write(data);f.flush();os.fsync(f.fileno())
        os.replace(name,path)
    finally:
        if os.path.exists(name):os.unlink(name)

def json_write(path,value):atomic(path,(json.dumps(value,ensure_ascii=False,indent=2)+'\n').encode())
def json_read(path,default):
    p=Path(path)
    if not p.exists():return default
    if p.stat().st_size>16*1024*1024:raise ValueError('Saved data is too large.')
    return json.loads(p.read_text())

class Store:
    def __init__(self,channel,root=None):
        if channel not in ('stable','beta'):raise ValueError('Unknown app channel.')
        self.channel=channel
        self.root=Path(root) if root else Path(os.environ.get('XDG_DATA_HOME',Path.home()/'.local/share'))/('DataEater' if channel=='stable' else 'DataEater_beta')
        self.root.mkdir(parents=True,exist_ok=True,mode=0o700)
        for name in ('sessions','packs','models','benchmark','vault','cache'): (self.root/name).mkdir(exist_ok=True,mode=0o700)
        self.settings=json_read(self.root/'settings.json',{'backend':'CPU','strict':True,'reply':'Short','text_size':'Default','models':[]})
    def save_settings(self):json_write(self.root/'settings.json',self.settings)
    def sessions(self):
        values=[json_read(p,{}) for p in (self.root/'sessions').glob('*.json')]
        return sorted(values,key=lambda s:(not s.get('pinned',False),-s.get('updated',0)))
    def save(self,s):
        uuid.UUID(s['id']);copy=dict(s,updated=time.time());json_write(self.root/'sessions'/f"{s['id']}.json",copy);s.update(copy)
    def new(self):
        s={'id':str(uuid.uuid4()),'name':'New chat','messages':[],'packs':[],'model':'','progress':{},'pinned':False};self.save(s);return s
    def delete(self,s):
        uuid.UUID(s['id']);(self.root/'sessions'/f"{s['id']}.json").unlink()
    def unique(self,folder,name):
        name=Path(name).name
        for i in range(10000):
            p=self.root/folder/(name if i==0 else f'{Path(name).stem}-{i}{Path(name).suffix}')
            if not p.exists():return p
        raise ValueError('Choose another name.')

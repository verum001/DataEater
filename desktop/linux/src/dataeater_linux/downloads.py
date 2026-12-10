import json,urllib.request,hashlib,os,tempfile,shutil
from pathlib import Path

def fetch(url,cap=4*1024*1024):
    if not url.startswith('https://'):raise ValueError('HTTPS is required.')
    with urllib.request.urlopen(urllib.request.Request(url,headers={'User-Agent':'DataEater-Linux'}),timeout=30) as r:
        value=r.read(cap+1)
    if len(value)>cap:raise ValueError('Catalogue is too large.')
    return json.loads(value)

def packs_catalogue():
    releases=fetch('https://api.github.com/repos/verum001/DataEater-Packs/releases?per_page=30');items=[]
    for release in releases:
        if release.get('draft'):continue
        for a in release.get('assets',[]):
            if a['name'].endswith('.dataeater'):items.append({'name':a['name'],'url':a['browser_download_url'],'size':a['size'],'digest':a.get('digest'),'description':release.get('body',''),'version':release['tag_name']})
    return items

def models_catalogue(query='litert'):
    # List actual .litertlm siblings, not model IDs assumed to contain that format.
    from urllib.parse import quote
    models=fetch('https://huggingface.co/api/models?search='+quote(query)+'&sort=lastModified&direction=-1&limit=35&full=true&cardData=true');items=[]
    for m in models:
        for f in m.get('siblings',[]):
            if f['rfilename'].endswith('.litertlm'):
                from urllib.parse import quote
                items.append({'name':m['id']+'/'+f['rfilename'],'url':'https://huggingface.co/'+m['id']+'/resolve/'+m['sha']+'/'+quote(f['rfilename']), 'description':json.dumps(m.get('cardData',{}),ensure_ascii=False,indent=2) or m.get('pipeline_tag',''), 'size':f.get('size',0),'digest':None})
    return items

def download(item,output,stop,progress=lambda _:None):
    output=Path(output)
    if output.exists():raise ValueError('File already exists.')
    url=item['url']
    if not url.startswith(('https://github.com/','https://huggingface.co/')):raise ValueError('Unsupported download origin.')
    cap=8*1024**3 if output.suffix=='.litertlm' else 128*1024**2
    if item.get('size',0)>cap:raise ValueError('Download exceeds the supported size.')
    expected=item.get('size',0)
    if expected and shutil.disk_usage(output.parent).free<expected+128*1024**2:raise ValueError('Not enough free space.')
    fd,tmp=tempfile.mkstemp(prefix='.download-',dir=output.parent);count=0;h=hashlib.sha256()
    try:
        with os.fdopen(fd,'wb') as f,urllib.request.urlopen(urllib.request.Request(url,headers={'User-Agent':'DataEater-Linux'}),timeout=30) as r:
            while block:=r.read(1024*1024):
                if stop.is_set():raise InterruptedError('Download stopped.')
                count+=len(block)
                if count>cap:raise ValueError('Download exceeds the supported size.')
                f.write(block);h.update(block);progress(f'{count//1024//1024} MiB downloaded')
            f.flush();os.fsync(f.fileno())
        if expected and count!=expected:raise ValueError('Download size does not match.')
        if item.get('digest') and item['digest']!='sha256:'+h.hexdigest():raise ValueError('Download checksum does not match.')
        if not count:raise ValueError('Download is empty.')
        if output.suffix=='.litertlm':
            with open(tmp,'rb') as f:
                if f.read(8)!=b'LITERTLM':raise ValueError('Downloaded file is not a LiteRT-LM model.')
        if output.suffix=='.dataeater':
            from .packs import read
            read(tmp,beta=True)
        os.link(tmp,output)
    finally:Path(tmp).unlink(missing_ok=True)
    return str(output)

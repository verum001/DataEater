import json,urllib.request,hashlib,os,tempfile,shutil
from pathlib import Path
from .model_files import MODEL_LIMIT,validate_model
import re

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

def models_catalogue(query='litert',model_format='litertlm'):
    # List actual files at a pinned repository revision, not inferred file names.
    if model_format not in ('litertlm','gguf'):raise ValueError('Unsupported model format.')
    from urllib.parse import quote
    models=fetch('https://huggingface.co/api/models?search='+quote(query)+'&sort=lastModified&direction=-1&limit=35&full=true&cardData=true&blobs=true');items=[]
    for m in models:
        for f in m.get('siblings',[]):
            name=f['rfilename']
            if name.lower().endswith('.'+model_format) and not re.search(r'-\d{5}-of-\d{5}\.gguf$',name,re.I) and not Path(name).name.lower().startswith('mmproj'):
                from urllib.parse import quote
                digest=f.get('lfs',{}).get('sha256')
                items.append({'name':m['id']+'/'+name,'url':'https://huggingface.co/'+m['id']+'/resolve/'+m['sha']+'/'+quote(name), 'description':json.dumps(m.get('cardData',{}),ensure_ascii=False,indent=2) or m.get('pipeline_tag',''), 'size':f.get('size',0),'digest':'sha256:'+digest if digest else None,'repository':m['id'],'revision':m['sha'],'filename':name})
    return items

def model_details(item):
    # HF search omits blob details even with blobs=true. Resolve only the chosen
    # repository/revision, not every search result, before downloading weights.
    from urllib.parse import quote
    data=fetch('https://huggingface.co/api/models/'+quote(item['repository'],safe='/')+'/revision/'+quote(item['revision'],safe='')+'?blobs=true')
    if data.get('sha')!=item['revision']:raise ValueError('Model repository revision changed.')
    files=[f for f in data.get('siblings',[]) if f['rfilename']==item['filename']]
    if len(files)!=1 or not isinstance(files[0].get('size'),int) or files[0]['size']<=0:raise ValueError('Model file size could not be verified.')
    file=files[0];digest=file.get('lfs',{}).get('sha256')
    if digest and not re.fullmatch('[a-fA-F0-9]{64}',digest):raise ValueError('Invalid model checksum metadata.')
    return dict(item,size=file['size'],digest='sha256:'+digest.lower() if digest else None)

def download(item,output,stop,progress=lambda _:None):
    output=Path(output)
    if output.exists():raise ValueError('File already exists.')
    if stop.is_set():raise InterruptedError('Download stopped.')
    if all(k in item for k in ('repository','revision','filename')):item=model_details(item)
    if stop.is_set():raise InterruptedError('Download stopped.')
    url=item['url']
    if not url.startswith(('https://github.com/','https://huggingface.co/')):raise ValueError('Unsupported download origin.')
    cap=MODEL_LIMIT if output.suffix.lower() in ('.litertlm','.gguf') else 128*1024**2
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
        if output.suffix.lower() in ('.litertlm','.gguf'):
            if re.search(r'-\d{5}-of-\d{5}\.gguf$',output.name,re.I):raise ValueError('Split GGUF models are not supported.')
            validate_model(tmp,output.suffix)
        if output.suffix=='.dataeater':
            from .packs import read
            read(tmp,beta=True)
        if stop.is_set():raise InterruptedError('Download stopped.')
        os.link(tmp,output)
    finally:Path(tmp).unlink(missing_ok=True)
    return str(output)

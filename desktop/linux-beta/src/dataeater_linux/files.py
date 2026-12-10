"""Compiled local file-review tool. Pack prose and model output never execute code."""
from pathlib import Path
import hashlib,os,json,re,ctypes,errno,time
from .packs import tokenize

CATEGORIES={'Documents','Manuals','Images','Archives','Installers','Other'}
def downloads_folder():
    p=Path.home()/'.config/user-dirs.dirs'
    if p.exists():
        match=re.search(r'^XDG_DOWNLOAD_DIR="([^"]+)"',p.read_text(),re.M)
        if match:return Path(match[1].replace('$HOME',str(Path.home())))
    return Path.home()/'Downloads'
def fingerprint(file):
    h=hashlib.sha256()
    with open(file,'rb') as f:
        while block:=f.read(1024*1024):h.update(block)
    return h.hexdigest()
def inventory(root):
    root=Path(root)
    if root.is_symlink() or not root.is_dir():raise ValueError('Choose an existing real source folder.')
    root=root.resolve();in_place=any(p.casefold()=='sorted' for p in root.parts);items=[];dirs=0
    for folder,children,files in os.walk(root,followlinks=False):
        dirs+=1
        if dirs>256 or len(Path(folder).relative_to(root).parts)>16:raise ValueError('Folder exceeds256directories or16levels. Choose a smaller source folder.')
        children[:]=sorted(n for n in children if not (Path(folder)/n).is_symlink()) if in_place else []
        for name in sorted(files):
            file=Path(folder)/name
            if file.is_symlink() or not file.is_file():continue
            stat=file.stat();items.append({'relative':str(file.relative_to(root)),'size':stat.st_size,'mtime':stat.st_mtime_ns,'pdf':file.suffix.lower()=='.pdf'})
            if len(items)>2000:raise ValueError('Choose a folder with at most2000files.')
    return items,in_place

def preview(root,ledger,engine,model,stop,progress,workflow):
    root=Path(root).resolve();items,in_place=inventory(root);rows=[];reserved=set();reviewed=0;uncertain=0;processed=0;pdf_count=sum(i['pdf'] for i in items)
    for item in items:
        if stop.is_set():raise InterruptedError('Stopped.')
        relative=item['relative'];identity=f'{relative}:{item["size"]}:{item["mtime"]}'
        if identity in ledger:reviewed+=1;continue
        file=root/relative
        if processed>=workflow.get('batch_size',15):break
        processed+=1
        if item['size']>64*1024*1024:
            ledger[identity]='too_large';reviewed+=1;uncertain+=1;continue
        digest=fingerprint(file);title=file.stem;category='Documents';confidence=False
        if item['pdf']:
            import pymupdf as fitz
            progress('Reading '+file.name)
            with fitz.open(file) as pdf:
                evidence=[];heads=[]
                for page_number in range(min(3,len(pdf))):
                    page=pdf[page_number]
                    if stop.is_set():raise InterruptedError('Stopped.')
                    text=page.get_text()
                    if len(text.strip())<100 and workflow.get('ocr')=='auto':
                        from .ocr import textpage
                        tp=textpage(page);text=page.get_text(textpage=tp)
                    evidence.append(text[:4500])
                    for block in page.get_text('dict')['blocks']:
                        for line in block.get('lines',[]):
                            spans=line.get('spans',[]);line_text=' '.join(s['text'] for s in spans).strip()
                            if 5<=len(line_text)<=180:
                                score=max((s['size'] for s in spans),default=0)+(4 if any(s['flags']&16 for s in spans) else 0)
                                heads.append((score,line_text))
                text='\n'.join(evidence);headings='\n'.join(h[1] for h in sorted(heads,reverse=True)[:12])
            prompt='Name this PDF from the source evidence only. Keep the existing name when it already identifies the document clearly. Do not invent make, year or model. Return only JSON: {"title":"readable name without .pdf", "category":"Manuals or Documents"}.\nExisting name: '+file.name+'\nProminent headings (font size/bold):\n'+headings[:900]+'\nFirst pages (excerpt):\n'+text[:2500]
            response,_=engine.generate(model,[{'role':'user','content':prompt}],stop,lambda s:progress('Analysing '+file.name),256)
            try:
                raw=re.sub(r'^```(?:json)?\s*|\s*```$','',response.strip());proposed=json.loads(raw);new=proposed['title'].strip()
                if not 3<=len(new)<=150 or any(c in new for c in '/\\\x00') or not set(tokenize(new))<=set(tokenize(text+' '+headings+' '+file.stem)):raise ValueError('Unsupported title')
                title=new;category=proposed.get('category','Documents');confidence=True
            except (ValueError,TypeError,KeyError):
                uncertain+=1;ledger[identity]='uncertain';reviewed+=1;continue
        else:
            ext=file.suffix.lower();category='Images' if ext in ('.jpg','.jpeg','.png','.webp','.gif') else 'Archives' if ext in ('.zip','.7z','.tar','.gz') else 'Installers' if ext in ('.apk','.deb','.exe','.appimage') else 'Documents' if ext in ('.txt','.docx','.odt','.md') else 'Other'
        if category not in CATEGORIES:category='Documents'
        title=re.sub(r'[\x00-\x1f<>:"|?*]',' ',title).strip(' .')[:150] or file.stem
        destination=(file.parent if in_place else root/'Sorted'/category)/(title+file.suffix)
        if destination==file:ledger[identity]='kept';reviewed+=1;continue
        original=destination;number=2
        while destination.exists() or str(destination) in reserved:
            destination=original.with_name(original.stem+f' ({number})'+original.suffix);number+=1
            if number>10000:raise ValueError('Too many conflicting names.')
        reserved.add(str(destination))
        rows.append(dict(item,identity=identity,digest=digest,target=str(destination.relative_to(root)),selected=True))
    remaining=sum(f'{i["relative"]}:{i["size"]}:{i["mtime"]}' not in ledger for i in items)
    return {'root':str(root),'rows':rows,'total':len(items),'pdf_found':pdf_count,'reviewed':reviewed,'remaining':remaining,'uncertain':uncertain,'created':time.time(),'used':False}

def _directory(root_fd,parts,create=False):
    fd=os.dup(root_fd)
    try:
        for part in parts:
            if not part or part in ('.','..') or '/' in part:raise ValueError('Unsafe folder path.')
            if create:
                try:os.mkdir(part,mode=0o700,dir_fd=fd)
                except FileExistsError:pass
            next_fd=os.open(part,os.O_RDONLY|os.O_DIRECTORY|os.O_NOFOLLOW,dir_fd=fd);os.close(fd);fd=next_fd
        return fd
    except BaseException:os.close(fd);raise

def execute(plan,ledger):
    if plan['used'] or time.time()-plan['created']>600:raise ValueError('Scan again; this confirmation has expired.')
    plan['used']=True;root=Path(plan['root']);moved=0;errors=[]
    flags=os.O_RDONLY|os.O_DIRECTORY|os.O_NOFOLLOW;root_fd=os.open(root,flags)
    try:
        rename=ctypes.CDLL(None,use_errno=True).renameat2;rename.argtypes=[ctypes.c_int,ctypes.c_char_p,ctypes.c_int,ctypes.c_char_p,ctypes.c_uint]
        for row in plan['rows']:
            if not row['selected']:ledger[row['identity']]='kept';continue
            source=Path(row['relative']);dest=Path(row['target'])
            if source.is_absolute() or dest.is_absolute() or '..' in source.parts or '..' in dest.parts:raise ValueError('Unsafe plan path.')
            sf=_directory(root_fd,source.parts[:-1]);df=None;file_fd=None
            try:
                file_fd=os.open(source.name,os.O_RDONLY|os.O_NOFOLLOW,dir_fd=sf);st=os.fstat(file_fd)
                if st.st_size!=row['size'] or st.st_mtime_ns!=row['mtime']:raise ValueError('Source file changed.')
                h=hashlib.sha256()
                while block:=os.read(file_fd,1024*1024):h.update(block)
                if h.hexdigest()!=row['digest']:raise ValueError('Source content changed.')
                current=os.stat(source.name,dir_fd=sf,follow_symlinks=False)
                if (current.st_dev,current.st_ino)!=(st.st_dev,st.st_ino):raise ValueError('Source was replaced.')
                df=_directory(root_fd,dest.parts[:-1],True)
                if rename(sf,os.fsencode(source.name),df,os.fsencode(dest.name),1)!=0:raise OSError(ctypes.get_errno(),os.strerror(ctypes.get_errno()))
                new=os.stat(dest.name,dir_fd=df,follow_symlinks=False)
                if (new.st_dev,new.st_ino)!=(st.st_dev,st.st_ino):raise ValueError('Moved file identity changed; inspect the source and destination.')
                os.lseek(file_fd,0,os.SEEK_SET);verified=hashlib.sha256()
                while block:=os.read(file_fd,1024*1024):verified.update(block)
                if verified.hexdigest()!=row['digest']:raise ValueError('Moved file changed concurrently; inspect the destination.')
                ledger[row['identity']]='changed'
                ledger[f'{dest}:{new.st_size}:{new.st_mtime_ns}']='result';moved+=1
            except (OSError,ValueError) as e:errors.append(source.name+': '+str(e))
            finally:
                if file_fd is not None:os.close(file_fd)
                os.close(sf)
                if df is not None:os.close(df)
    finally:os.close(root_fd)
    return {'moved':moved,'errors':errors}

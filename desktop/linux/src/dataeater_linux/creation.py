from pathlib import Path
import tempfile,hashlib,shutil,uuid,os
from dataeater_builder import packaging as p,extractors,quality,review
from dataeater_builder.chunker import chunk_pages,merge_short_chunks,Page

def extract_document(file,ocr=False,stop=None):
    file=Path(file)
    if file.stat().st_size>64*1024*1024:raise ValueError('Split source files larger than64MiB.')
    if file.suffix.lower()=='.pdf':
        import pymupdf as fitz
        with fitz.open(file) as pdf:
            if len(pdf)>10000:raise ValueError('Split PDFs larger than10000pages.')
    doc=extractors.extract(str(file))
    if ocr and file.suffix.lower()=='.pdf':
        import pymupdf as fitz
        existing={page.number:page for page in doc.pages}
        with fitz.open(file) as pdf:
            for n,page in enumerate(pdf):
                if stop and stop.is_set():raise InterruptedError('Stopped.')
                if len(page.get_text().strip())<100:
                    from .ocr import textpage
                    tp=textpage(page)
                    existing[n+1]=Page(n+1,page.get_text(textpage=tp))
            doc.pages=[existing[n] for n in sorted(existing)]
    if ocr and doc.pages:doc.needs_ocr=not any(p.text.strip() for p in doc.pages)
    return doc

def create(files,name,output,ocr=False,stop=None,progress=lambda _:None):
    files=list(files)
    if not files or len(files)>100 or sum(Path(f).stat().st_size for f in files)>128*1024*1024:raise ValueError('Use at most100source files and128MiB per preparation.')
    build=p.DatabaseBuild(database_id='pack-'+str(uuid.uuid4()),name=name);page_total=0
    for i,file in enumerate(map(Path,files),1):
        if stop and stop.is_set():raise InterruptedError('Stopped.')
        if file.stat().st_size>64*1024*1024:raise ValueError('Split source files larger than64MiB.')
        progress('Reading '+file.name)
        if file.suffix.lower()=='.pdf':
            import pymupdf as fitz
            with fitz.open(file) as pdf:
                if len(pdf)>10000:raise ValueError('Split PDFs larger than10000pages.')
                page_total+=len(pdf)
        else:page_total+=1
        if page_total>20000:raise ValueError('Split preparations larger than20000pages.')
        doc=extract_document(file,ocr,stop)
        if not doc.pages:raise ValueError(file.name+': no usable text. Enable offline OCR for scanned PDFs.')
        sid='s'+str(i);chunks=merge_short_chunks(chunk_pages(doc.pages,source_id=sid,start_number=len(build.chunks)+1))
        report=quality.source_report(sid,hashlib.sha256(file.read_bytes()).hexdigest(),doc.pages,doc.total_pages or len(doc.pages),str(file),doc.page_metrics,chunks=chunks)
        origin='bookmark' if file.suffix.lower()=='.pdf' and any(page.section_paths or page.default_section_path for page in doc.pages) else 'legacy'
        build.sources.append(p.SourceRecord(sid,doc.title,original_path=str(file),preparation_quality=report,hierarchy_origin=origin));build.chunks+=chunks
    if not build.chunks:raise ValueError('No passages were extracted.')
    output=Path(output)
    if output.exists():raise ValueError('Choose a new output file.')
    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        stage=Path(tmp)/'created.dataeater';p.write_database(build,str(stage))
        errors=p.verify_database(stage)
        if errors:raise ValueError('\n'.join(errors))
        if stop and stop.is_set():raise InterruptedError('Stopped.')
        # Atomic publication without replacing a concurrently created destination.
        os.link(stage,output)
    return str(output)

def review_zip(files,output,ocr=False,stop=None):
    import zipfile
    files=list(files)
    if not files or len(files)>100 or sum(Path(f).stat().st_size for f in files)>128*1024*1024:raise ValueError('Split large source collections.')
    with tempfile.TemporaryDirectory() as tmp:
        source=Path(tmp)/'sources';source.mkdir()
        for file in map(Path,files):
            target=source/file.name
            if target.exists():raise ValueError('Source filenames must be unique.')
            shutil.copyfile(file,target)
        prepared=Path(tmp)/'review';review.export_review(str(source),str(prepared),extract_document=lambda path:extract_document(path,ocr,stop))
        with tempfile.NamedTemporaryFile(dir=Path(output).parent,delete=False) as f:stage=Path(f.name)
        try:
            with zipfile.ZipFile(stage,'w',zipfile.ZIP_DEFLATED) as z:
                for file in prepared.rglob('*'):
                    if file.is_file():z.write(file,file.relative_to(prepared))
                for file in source.iterdir():z.write(file,'source_files/'+file.name)
            os.link(stage,output)
        finally:stage.unlink(missing_ok=True)
    return str(output)

def continue_review(source,output,encrypted=False):
    import zipfile,stat,argparse
    from .packs import read
    source=Path(source);output=Path(output)
    if output.exists():raise ValueError('Choose a new pack filename.')
    if source.is_file():
        if source.stat().st_size>128*1024*1024:raise ValueError('Preparation ZIP is too large.')
        from dataeater_builder import illustrated
        # Detection only; load/build below applies strict fingerprints, member and image bounds.
        with zipfile.ZipFile(source) as archive:
            names=archive.namelist()
            is_illustrated=bool(names and names[0]=='preparation.json')
        if is_illustrated:
            if encrypted:raise ValueError('Illustrated encryption is not supported. Turn off Encrypt to continue.')
            with tempfile.TemporaryDirectory(dir=output.parent) as temp:
                stage=Path(temp)/'illustrated.dataeater';illustrated.build(source,stage)
                read(stage,True);os.link(stage,output)
            return str(output)

    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        temp=Path(temp);folder=source
        if source.is_file():
            if source.stat().st_size>128*1024*1024:raise ValueError('Preparation ZIP is too large.')
            folder=temp/'review';folder.mkdir();total=0
            with zipfile.ZipFile(source) as z:
                names=z.namelist()
                if len(names)>1024 or len(names)!=len(set(names)):raise ValueError('Invalid review entries.')
                for entry in z.infolist():
                    name=Path(entry.filename)
                    if name.is_absolute() or '..' in name.parts or '\\' in entry.filename or stat.S_ISLNK(entry.external_attr>>16):raise ValueError('Unsafe review path.')
                    dest=folder/name
                    if entry.is_dir():dest.mkdir(parents=True,exist_ok=True);continue
                    dest.parent.mkdir(parents=True,exist_ok=True)
                    with z.open(entry) as stream,open(dest,'xb') as f:
                        count=0
                        while block:=stream.read(65536):
                            count+=len(block);total+=len(block)
                            if count>64*1024*1024 or total>128*1024*1024:raise ValueError('Review expands beyond the supported size.')
                            f.write(block)
        manifest=p._json_loads((folder/'review.json').read_text())
        if (folder/'source_files').exists():
            for doc in manifest['documents']:
                file=folder/'source_files'/Path(doc['filename']).name
                if not file.is_file() or hashlib.sha256(file.read_bytes()).hexdigest()!=doc['source_sha256']:raise ValueError('Original source file changed in review ZIP.')
        stage=temp/'reviewed.dataeater'
        args=argparse.Namespace(input=str(folder),output=str(stage),name='Reviewed pack',description='',publisher='',language='en',license='unknown',target_chars=700)
        review.command_build_reviewed(args);read(stage);os.link(stage,output)
    return str(output)

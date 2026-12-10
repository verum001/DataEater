"""Bound the page bitmap before calling local Tesseract."""
import math,os
from pathlib import Path

def textpage(page):
    area=page.rect.width*page.rect.height
    if not math.isfinite(area) or area<=0 or area>12_000_000:raise ValueError('This scanned page is too large for safe OCR.')
    dpi=min(180,max(72,int(math.sqrt(12_000_000/area)*72)))
    data=os.environ.get('TESSDATA_PREFIX','/usr/share/tesseract-ocr/5/tessdata')
    if not (Path(data)/'eng.traineddata').is_file():raise ValueError('Install the English Tesseract language data for offline OCR.')
    return page.get_textpage_ocr(language='eng',dpi=dpi,full=True,tessdata=data)

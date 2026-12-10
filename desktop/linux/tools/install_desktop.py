#!/usr/bin/env python3
"""Install user-level launchers for an already set up local checkout."""
from pathlib import Path
import os,subprocess
root=Path(__file__).resolve().parents[1]
channel='stable'
identity='com.dataeater.linux'+('.beta' if channel=='beta' else '')
name='DataEater Beta (Linux)' if channel=='beta' else 'DataEater (Linux)'
icon=root/'assets'/('dataeater-beta.svg' if channel=='beta' else 'dataeater.svg')
base=Path(os.environ.get('XDG_DATA_HOME',Path.home()/'.local/share'));apps=base/'applications';apps.mkdir(parents=True,exist_ok=True)
entry=apps/(identity+'.desktop')
if entry.exists() and str(root/'run.sh') not in entry.read_text():raise SystemExit('Existing launcher belongs to another checkout; preserve it.')
text=f'''[Desktop Entry]
Type=Application
Name={name}
Comment=Local AI chat and DataEater packs
Exec="{root}/run.sh" %F
Icon={icon}
Terminal=false
Categories=Utility;
StartupNotify=true
MimeType=application/x-dataeater;
'''
entry.write_text(text);entry.chmod(0o644)
subprocess.run(['desktop-file-validate',str(entry)],check=True)
mime=base/'mime/packages';mime.mkdir(parents=True,exist_ok=True);target=mime/'dataeater.xml'
xml='''<?xml version="1.0" encoding="UTF-8"?>
<mime-info xmlns="http://www.freedesktop.org/standards/shared-mime-info"><mime-type type="application/x-dataeater"><comment>DataEater pack</comment><glob pattern="*.dataeater"/></mime-type></mime-info>
'''
if target.exists() and target.read_text()!=xml:raise SystemExit('Existing MIME definition differs; preserve it.')
target.write_text(xml)
subprocess.run(['update-desktop-database',str(apps)],check=True)
subprocess.run(['update-mime-database',str(base/'mime')],check=True)
print(entry)

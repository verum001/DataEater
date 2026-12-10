from pathlib import Path
import sys,os,uuid,json,shutil,hashlib,time,platform,datetime,copy,subprocess,tempfile
from PySide6.QtCore import Qt,QTimer,QUrl
from PySide6.QtGui import QFont,QPixmap,QIcon,QDesktopServices,QAction,QKeySequence,QShortcut
from PySide6.QtWidgets import *
from .storage import Store,atomic,json_write
from .packs import read,Search,DeviceVault
from .inference import Engine,answer
from .jobs import Jobs
from . import files,downloads,creation

STYLE='''
QWidget { background:#212326; color:#eceef0; font-size:14px; font-family:"Noto Sans","DejaVu Sans"; }
QMainWindow { background:#212326; } QFrame#sidebar {background:#191b1e; border:0;} QFrame#sidebar * {background:transparent;}
QPushButton {background:#303338; border:1px solid #44484d; border-radius:9px; padding:9px 16px; min-height:20px;}
QPushButton:hover {background:#3a3f44;} QPushButton:disabled {color:#70757a;border-color:#34373b;}
QPushButton#primary {background:#a5ddc2;color:#13271e;border:0;font-weight:600;} QPushButton#primary:hover {background:#bfebd6;}
QPushButton#flat {border:0;background:transparent;text-align:left;}
QLineEdit,QPlainTextEdit,QTextEdit {background:#2b2e32;border:1px solid #42464c;border-radius:10px;padding:10px;selection-background-color:#477d67;}
QListWidget {background:transparent;border:0;outline:0;} QListWidget::item {padding:11px 8px;border-radius:8px;} QListWidget::item:selected {background:#34383e;}
QComboBox {background:#2b2e32;border:1px solid #44484d;border-radius:8px;padding:8px;min-width:120px;} QComboBox QAbstractItemView {background:#292c30;selection-background-color:#476557;}
QScrollArea {border:0;background:transparent;} QScrollArea > QWidget > QWidget {background:transparent;}
QFrame#card {background:#292c30;border:1px solid #41454a;border-radius:14px;} QFrame#card QLabel {background:transparent;}
QLabel#muted {color:#9aa3ab;font-size:12px;} QLabel#heading {font-size:23px;font-weight:600;} QLabel#brand {font-size:19px;font-weight:600;}
QCheckBox {spacing:10px;padding:5px;} QCheckBox::indicator {width:18px;height:18px;}
QScrollBar:vertical {background:transparent;width:9px;} QScrollBar::handle:vertical {background:#51565d;border-radius:4px;min-height:35px;} QScrollBar::add-line:vertical,QScrollBar::sub-line:vertical {height:0;}
QGroupBox {border:1px solid #42464c;border-radius:10px;margin-top:12px;padding:14px;} QGroupBox::title {subcontrol-origin:margin;left:15px;}
'''
def label(text,muted=False):
    w=QLabel(text);w.setWordWrap(True);w.setTextFormat(Qt.TextFormat.PlainText);w.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
    if muted:w.setObjectName('muted')
    return w
def button(text,callback,primary=False):
    b=QPushButton(text)
    def invoke():
        try:callback()
        except Exception as e:QMessageBox.warning(b.window(),'DataEater',str(e) or type(e).__name__)
    b.clicked.connect(invoke)
    if primary:b.setObjectName('primary')
    return b
def clear(layout):
    while layout.count():
        item=layout.takeAt(0)
        if item.widget():item.widget().hide();item.widget().deleteLater()
def card(title='',text=''):
    frame=QFrame();frame.setObjectName('card');frame.setSizePolicy(QSizePolicy.Policy.Expanding,QSizePolicy.Policy.Minimum);v=QVBoxLayout(frame);v.setSizeConstraint(QLayout.SizeConstraint.SetMinimumSize);v.setContentsMargins(20,18,20,18);v.setSpacing(12)
    if title:
        t=label(title);t.setStyleSheet('font-size:16px;font-weight:600');v.addWidget(t)
    if text:v.addWidget(label(text))
    return frame,v

def hardware():
    cpu=platform.processor()
    try:
        for l in Path('/proc/cpuinfo').read_text().splitlines():
            if l.startswith('model name'):cpu=l.split(':',1)[1].strip();break
    except OSError:pass
    return {'system':platform.platform(),'machine':platform.machine(),'cpu':cpu,'logical_cpus':os.cpu_count(),'ram_bytes':os.sysconf('SC_PAGE_SIZE')*os.sysconf('SC_PHYS_PAGES')}

class Composer(QPlainTextEdit):
    def __init__(self,send):super().__init__();self.send=send
    def keyPressEvent(self,event):
        if event.key() in (Qt.Key.Key_Return,Qt.Key.Key_Enter) and not event.modifiers()&Qt.KeyboardModifier.ShiftModifier:self.send();return
        super().keyPressEvent(event)

class Window(QMainWindow):
    def __init__(self,channel='stable',data_root=None):
        super().__init__();self.store=Store(channel,data_root);self.beta=channel=='beta';self.active_packs=[];self.catalogue=[];self.publisher=None;self.online=None;self.plan=None;self.chat_stream=False;self.stream_label=None
        bundled=Path(__file__).resolve().parents[2]/'assets/file_sorter.dataeater'
        if bundled.is_file() and not (self.store.root/'packs/file_sorter.dataeater').exists():
            read(bundled,self.beta);atomic(self.store.root/'packs/file_sorter.dataeater',bundled.read_bytes())
        self.device=DeviceVault(self.store);self.engine=Engine(self.store.root/'cache');self.jobs=Jobs();self.jobs.completed.connect(self.completed);self.jobs.updated.connect(self.progress)
        self.setWindowTitle('DataEater Beta' if self.beta else 'DataEater');self.setWindowIcon(QIcon(str(Path(__file__).resolve().parents[2]/'assets'/('dataeater-beta.svg' if self.beta else 'dataeater.svg'))));self.resize(1240,840);self.setMinimumSize(780,600)
        self.setStyleSheet(STYLE)
        sessions=self.store.sessions();self.session=sessions[0] if sessions else self.store.new()
        root=QWidget();self.setCentralWidget(root);horizontal=QHBoxLayout(root);horizontal.setContentsMargins(0,0,0,0);horizontal.setSpacing(0)
        self.sidebar=QFrame();self.sidebar.setObjectName('sidebar');self.sidebar.setFixedWidth(250);sv=QVBoxLayout(self.sidebar);sv.setContentsMargins(16,24,16,16);sv.setSpacing(18)
        brand=label('DataEater'+(' Beta' if self.beta else ''));brand.setObjectName('brand');sv.addWidget(brand);sv.addWidget(button('＋  New chat',self.new_chat))
        self.filter=QLineEdit();self.filter.setPlaceholderText('Search chats');self.filter.textChanged.connect(self.refresh_sessions);sv.addWidget(self.filter)
        self.session_list=QListWidget();self.session_list.setHorizontalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff);self.session_list.setTextElideMode(Qt.TextElideMode.ElideRight);self.session_list.itemClicked.connect(self.choose_session);self.session_list.setContextMenuPolicy(Qt.ContextMenuPolicy.CustomContextMenu);self.session_list.customContextMenuRequested.connect(self.session_menu);sv.addWidget(self.session_list,1)
        sv.addWidget(button('⚙  Settings',self.settings));sv.addWidget(label('Local AI · Your files stay on this computer',True));horizontal.addWidget(self.sidebar)
        body=QWidget();bv=QVBoxLayout(body);bv.setContentsMargins(28,16,28,20);bv.setSpacing(12);horizontal.addWidget(body,1)
        top=QHBoxLayout();self.title=label('');self.title.setStyleSheet('font-size:18px;font-weight:600');top.addWidget(self.title,1);self.settings_button=button('Settings',self.settings);top.addWidget(self.settings_button);bv.addLayout(top)
        self.scroll=QScrollArea();self.scroll.setWidgetResizable(True);self.feed=QWidget();self.feed_layout=QVBoxLayout(self.feed);self.feed_layout.setSizeConstraint(QLayout.SizeConstraint.SetMinAndMaxSize);self.feed_layout.setContentsMargins(14,22,14,20);self.feed_layout.setSpacing(20);self.scroll.setWidget(self.feed);bv.addWidget(self.scroll,1)
        self.status=label('',True);bv.addWidget(self.status)
        compose=QHBoxLayout();self.composer=Composer(self.send);self.composer.setPlaceholderText('Message DataEater');self.composer.setFixedHeight(86);compose.addWidget(self.composer,1);self.send_button=button('↑',self.send,True);self.send_button.setFixedWidth(55);compose.addWidget(self.send_button);self.stop_button=button('Stop',self.stop_operation);self.stop_button.hide();compose.addWidget(self.stop_button);bv.addLayout(compose)
        bottom=QHBoxLayout();self.model_combo=QComboBox();self.model_combo.currentIndexChanged.connect(self.select_model);self.pack_combo=QComboBox();self.model_combo.setMinimumContentsLength(12);self.pack_combo.setMinimumContentsLength(12);self.model_combo.setSizeAdjustPolicy(QComboBox.SizeAdjustPolicy.AdjustToMinimumContentsLengthWithIcon);self.pack_combo.setSizeAdjustPolicy(QComboBox.SizeAdjustPolicy.AdjustToMinimumContentsLengthWithIcon);self.pack_combo.currentIndexChanged.connect(self.select_pack);bottom.addWidget(self.model_combo,1);bottom.addWidget(self.pack_combo,1);bv.addLayout(bottom)
        self.active_session_id=None;self.refresh_models();self.refresh_packs();self.restore_selection();self.refresh_sessions();self.render()
        QShortcut(QKeySequence('Ctrl+N'),self,activated=self.new_chat)
        QShortcut(QKeySequence('Ctrl+,'),self,activated=self.settings)
    def error(self,e):QMessageBox.warning(self,'DataEater',str(e) or type(e).__name__)
    def idle(self):
        if self.jobs.busy:self.error(ValueError('Wait for the current operation or press Stop.'));return False
        return True
    def run(self,work,done):
        if not self.idle():return
        self.send_button.setEnabled(False);self.stop_button.show();self.model_combo.setEnabled(False);self.pack_combo.setEnabled(False);self.session_list.setEnabled(False)
        self.jobs.run(work,done)
    def completed(self,done,result):
        self.jobs.busy=False;self.send_button.setEnabled(True);self.stop_button.hide();self.model_combo.setEnabled(True);self.pack_combo.setEnabled(True);self.session_list.setEnabled(True);self.status.setText('')
        self.chat_stream=False;self.stream_label=None
        ok,value=result
        if not ok:
            try:self.store.save(self.session)
            except Exception as e:self.error(e)
            if isinstance(value,InterruptedError):self.append({'role':'assistant','text':'Stopped.'})
            else:self.error(value)
            self.render();return
        try:done(value)
        except Exception as e:self.error(e)
    def stop_operation(self):
        self.jobs.stop.set()
        if hasattr(self.engine,'cancel'):self.engine.cancel()
    def progress(self,text):
        if self.chat_stream and self.stream_label is not None:self.stream_label.setText(text)
        else:self.status.setText(text[-250:] if len(text)>300 else text)
    def append(self,message):
        saved=copy.deepcopy(self.session);saved['messages'].append(dict(message,id=str(uuid.uuid4())))
        if saved['name']=='New chat' and message.get('role')=='user':saved['name']=message['text'][:50]
        self.store.save(saved);self.session=saved;self.refresh_sessions()
    def refresh_sessions(self):
        term=self.filter.text().casefold();self.session_list.clear()
        for s in self.store.sessions():
            if term and term not in (s['name']+' '+' '.join(m.get('text','') for m in s['messages'])).casefold():continue
            item=QListWidgetItem(('◆  ' if s.get('pinned') else '')+s['name']);item.setData(Qt.ItemDataRole.UserRole,s);self.session_list.addItem(item)
            if s['id']==self.session['id']:item.setSelected(True)
    def new_chat(self):
        if not self.idle():return
        self.session=self.store.new();self.active_packs=[];self.plan=None;self.restore_selection();self.refresh_sessions();self.render()
    def choose_session(self,item):
        if not self.idle():return
        self.session=item.data(Qt.ItemDataRole.UserRole);self.plan=None;self.restore_selection();self.render()
    def session_menu(self,position):
        item=self.session_list.itemAt(position)
        if not item or not self.idle():return
        s=item.data(Qt.ItemDataRole.UserRole);menu=QMenu(self);pin=menu.addAction('Unpin' if s.get('pinned') else 'Pin');rename=menu.addAction('Rename');export=menu.addAction('Export chat');delete=menu.addAction('Remove');chosen=menu.exec(self.session_list.mapToGlobal(position))
        try:
            if chosen==pin:s['pinned']=not s.get('pinned');self.store.save(s)
            elif chosen==rename:
                name,ok=QInputDialog.getText(self,'Rename chat','Name:',text=s['name'])
                if ok and name.strip():s['name']=name.strip()[:160];self.store.save(s)
            elif chosen==export:
                path,_=QFileDialog.getSaveFileName(self,'Export chat',s['name']+'.json','JSON (*.json)')
                if path:atomic(path,json.dumps(s,ensure_ascii=False,indent=2).encode())
            elif chosen==delete and QMessageBox.question(self,'Remove chat','Remove this saved chat?')==QMessageBox.StandardButton.Yes:
                self.store.delete(s)
                if s['id']==self.session['id']:self.session=self.store.new();self.restore_selection();self.render()
            if s['id']==self.session['id'] and chosen in (pin,rename):self.session=s;self.render()
            self.refresh_sessions()
        except Exception as e:self.error(e)
    def refresh_models(self):
        self.model_combo.blockSignals(True);self.model_combo.clear();self.model_combo.addItem('No model','')
        for path in self.store.settings.get('models',[]):
            if Path(path).is_file():self.model_combo.addItem(Path(path).stem,path)
        self.model_combo.addItem('Manage models…','manage');self.model_combo.blockSignals(False)
    def refresh_packs(self):
        self.catalogue=[]
        for path in sorted((self.store.root/'packs').glob('*.dataeater')):
            try:
                pack=read(path,self.beta)
                if pack.locked and pack.digest in self.device.licences:
                    try:pack=self.device.unlock(pack,self.device.licences[pack.digest])
                    except Exception:pass
                self.catalogue.append(pack)
            except Exception:continue
        self.pack_combo.blockSignals(True);self.pack_combo.clear();self.pack_combo.addItem('None','')
        for pack in self.catalogue:
            if pack.path.name not in self.store.settings.get('hidden_packs',[]):self.pack_combo.addItem(pack.name,pack.path.name)
        self.pack_combo.addItem('Search in several packs…','multiple');self.pack_combo.addItem('Manage packs…','manage');self.pack_combo.blockSignals(False)
    def restore_selection(self):
        self.model_combo.blockSignals(True);self.model_combo.setCurrentIndex(max(0,self.model_combo.findData(self.session.get('model',''))));self.model_combo.blockSignals(False)
        names=self.session.get('packs',[]);self.active_packs=[p for p in self.catalogue if p.path.name in names];self.pack_combo.blockSignals(True)
        self.pack_combo.setCurrentIndex(max(0,self.pack_combo.findData(names[0] if len(names)==1 else 'multiple' if names else '')));self.pack_combo.blockSignals(False)
    def select_model(self,index):
        value=self.model_combo.currentData()
        if value=='manage':self.settings('Models');self.restore_selection();return
        if value is not None:
            try:
                saved=copy.deepcopy(self.session);saved['model']=value;self.store.save(saved);self.session=saved
            except Exception as e:self.error(e);self.restore_selection()
    def select_pack(self,index):
        value=self.pack_combo.currentData()
        if value=='manage':self.settings('Packs');self.restore_selection();return
        if value=='multiple':
            dialog=QDialog(self);dialog.setWindowTitle('Search in several packs');v=QVBoxLayout(dialog);checks=[]
            for p in self.catalogue:
                if p.definition:continue
                check=QCheckBox(p.name);check.setChecked(p.path.name in self.session.get('packs',[]));v.addWidget(check);checks.append((check,p))
            v.addWidget(button('Use selected packs',dialog.accept,True))
            if dialog.exec()!=QDialog.DialogCode.Accepted:self.restore_selection();return
            selected=[p for c,p in checks if c.isChecked()]
        else:selected=[p for p in self.catalogue if p.path.name==value]
        try:
            selected=[self.unlock(p) if p.locked else p for p in selected]
            saved=copy.deepcopy(self.session);saved['packs']=[p.path.name for p in selected];self.store.save(saved);self.session=saved;self.active_packs=selected;self.plan=None
            if len(selected)==1 and selected[0].definition:
                p=selected[0];self.append({'role':'assistant','kind':'pack_start','file':p.path.name,'sha256':p.digest,'text':p.definition['chat_ui']['start']['text']})
            self.render()
        except Exception as e:self.error(e);self.restore_selection()
    def unlock(self,pack):
        password,ok=QInputDialog.getText(self,'Device vault','Vault password (at least10characters):',QLineEdit.EchoMode.Password)
        if not ok:raise ValueError('Unlock cancelled.')
        request=self.device.open(password);dialog=QDialog(self);dialog.setWindowTitle('Unlock '+pack.name);v=QVBoxLayout(dialog)
        v.addWidget(label('This Linux installation needs its own licence. Send this public request code to the pack creator:'))
        req=QPlainTextEdit(request);req.setReadOnly(True);v.addWidget(req);code=QPlainTextEdit();code.setPlaceholderText('Paste the Unlock Code');v.addWidget(code);v.addWidget(button('Unlock',dialog.accept,True))
        if dialog.exec()!=QDialog.DialogCode.Accepted:raise ValueError('Unlock cancelled.')
        opened=self.device.unlock(pack,code.toPlainText());self.catalogue=[opened if p.path==pack.path else p for p in self.catalogue];return opened
    def render(self,follow=True):
        old=self.scroll.verticalScrollBar().value();clear(self.feed_layout);self.title.setText(self.session['name'])
        if not self.session['messages']:
            welcome=label('What would you like to work on?');welcome.setAlignment(Qt.AlignmentFlag.AlignCenter);welcome.setObjectName('heading');self.feed_layout.addStretch();self.feed_layout.addWidget(welcome);self.feed_layout.addStretch()
        latest=next((m['id'] for m in reversed(self.session['messages']) if m.get('kind')=='pack_start'),None)
        for m in self.session['messages']:
            if m.get('kind')=='pack_start':
                pack=next((p for p in self.active_packs if p.path.name==m['file'] and p.digest==m['sha256']),None)
                if pack and pack.definition and m['id']==latest:
                    start=pack.definition['chat_ui']['start'];frame,v=card(start['title'],start['text'])
                    for b in start['buttons']:v.addWidget(button(b['label'],lambda checked=False,c=b['command'],p=pack:self.command(p,c),b['command']=='/folder'))
                    self.feed_layout.addWidget(frame);continue
            frame,v=card('You' if m['role']=='user' else 'DataEater',m.get('text',''));self.feed_layout.addWidget(frame)
            for source in m.get('sources',[]):v.addWidget(label(f'[{source["number"]}] {source["pack"]} · PDF {source["page"]} · {source["section"]}',True))
            self.render_diagrams(v,m.get('diagrams',[]))
            if m.get('benchmark') is not None:
                stars=QComboBox();stars.addItems(['Rate answer','★','★★','★★★','★★★★','★★★★★']);stars.setCurrentIndex(m.get('rating',0));stars.currentIndexChanged.connect(lambda rating,m=m:self.rate(m,rating));v.addWidget(stars);v.addWidget(label('Give feedback',True))
            if m.get('scan_next'):v.addWidget(button('Scan next',lambda:self.command(self.action_pack(),'/folder'),True))
            if m.get('progress'):v.addWidget(label(m['progress'],True))
        if self.plan and not self.plan['used']:self.render_plan()
        self.feed_layout.addStretch()
        QTimer.singleShot(0,lambda:self.scroll.verticalScrollBar().setValue(self.scroll.verticalScrollBar().maximum() if follow else old))

    def render_diagrams(self,layout,refs):
        def draw(ref,target):
            try:
                pack=read(self.store.root/'packs'/Path(ref['file']).name,self.beta)
                if pack.digest!=ref['sha256']:raise ValueError('Source pack changed.')
                f=next(f for figures in pack.figure_links.values() for f in figures if f['id']==ref['figure']['id'])
                image=QPixmap();image.loadFromData(pack.data[f['asset']])
                target.addWidget(button('Open diagram · '+f.get('caption',''),lambda p=pack,f=f:self.image_view(p,f)))
                preview=QLabel();preview.setPixmap(image.scaled(620,300,Qt.AspectRatioMode.KeepAspectRatio,Qt.TransformationMode.SmoothTransformation));preview.setAlignment(Qt.AlignmentFlag.AlignLeft);target.addWidget(preview)
            except Exception:target.addWidget(label('Original diagram unavailable: pack missing or changed.',True))
        supporting=[]
        for ref in refs:
            if ref.get('role')=='support':supporting.append(ref)
            else:draw(ref,layout)  # Saved pre-extension chats preserve their original presentation.
        if supporting:
            toggle=QPushButton(f'Supporting pages ({len(supporting)})');toggle.setCheckable(True);layout.addWidget(toggle)
            content=QWidget();body=QVBoxLayout(content);body.setContentsMargins(0,0,0,0);layout.addWidget(content);content.hide();loaded=False
            def expand(checked):
                nonlocal loaded
                if checked and not loaded:
                    for ref in supporting:draw(ref,body)
                    loaded=True
                content.setVisible(checked)
            toggle.toggled.connect(expand)
    def image_view(self,pack,f):
        dialog=QDialog(self);dialog.setWindowTitle(f.get('caption','Diagram'));dialog.resize(1000,780);v=QVBoxLayout(dialog);v.addWidget(label(f'{f.get("printed_page","")} · PDF {f["page"]} · {f.get("applicability","")}'))
        image=QLabel();image.setAlignment(Qt.AlignmentFlag.AlignCenter);scroll=QScrollArea();scroll.setWidget(image);scroll.setWidgetResizable(False);v.addWidget(scroll,1)
        current=[f['asset']];scale=[1.0]
        def show():
            pix=QPixmap();pix.loadFromData(pack.data[current[0]]);image.setPixmap(pix.scaledToWidth(max(100,int(pix.width()*scale[0])),Qt.TransformationMode.SmoothTransformation));image.adjustSize()
        row=QHBoxLayout()
        def change(mult):scale[0]=min(4,max(.1,scale[0]*mult));show()
        def full():current[0]=f['full_page_asset'];scale[0]=1;show()
        row.addWidget(button('−',lambda:change(.8)));row.addWidget(button('+',lambda:change(1.25)));row.addWidget(button('Full page',full));row.addWidget(button('Details',lambda:QMessageBox.information(dialog,'Diagram details',f.get('description',''))));row.addWidget(button('Close',dialog.accept));v.addLayout(row);show();dialog.exec()
    def send(self):
        if not self.idle():return
        question=self.composer.toPlainText().strip()
        if not question:return
        if len(question)>12000:self.error(ValueError('Message is too long.'));return
        if self.action_pack():
            pack=self.action_pack()
            if question not in ('/folder','/scan','/plan','/names','/check','/cancel','/help','/change-folder','/default-folder'):
                self.error(ValueError('Use this pack’s Start and review controls.'));return
            self.composer.clear();self.append({'role':'user','text':question});self.command(pack,question);return
        model=self.session.get('model','')
        if not model and not self.online:self.error(ValueError('Choose a local model in Manage models.'));return
        if any(p.locked for p in self.active_packs):self.error(ValueError('Unlock the selected pack first.'));return
        if self.online and self.active_packs and QMessageBox.question(self,'Share reference excerpts?','Send selected pack excerpts and recent chat to OpenRouter for this answer?')!=QMessageBox.StandardButton.Yes:return
        try:self.active_packs=[self.device.recheck(p,self.beta) for p in self.active_packs]
        except Exception as e:self.error(e);return
        history=copy.deepcopy(self.session['messages']);self.append({'role':'user','text':question});self.composer.clear();self.render()
        frame,v=card('DataEater');self.stream_label=label('Loading model…');v.addWidget(self.stream_label);self.feed_layout.insertWidget(max(0,self.feed_layout.count()-1),frame);self.chat_stream=True
        self.run(lambda:answer(self.engine,model,question,history,self.active_packs,self.store.settings,self.jobs.stop,self.jobs.updated.emit,self.online),lambda result:(self.append(dict(result,role='assistant')),self.render()))
    def action_pack(self):return next((p for p in self.active_packs if p.definition),None)
    def command(self,pack,command):
        if not pack or not any(p.digest==pack.digest and p.path==pack.path for p in self.active_packs) or not self.idle():return
        if command=='/cancel':self.jobs.stop.set();self.plan=None;self.render();return
        if command=='/help':self.append({'role':'assistant','text':pack.definition.get('description','')});self.render();return
        source_key='source:'+pack.digest
        if command in ('/change-folder',):
            chosen=QFileDialog.getExistingDirectory(self,'Choose source folder',self.session.get(source_key,str(files.downloads_folder())))
            if chosen:self.session[source_key]=chosen;self.store.save(self.session);self.plan=None;self.render(False)
            return
        if command=='/default-folder':self.session.pop(source_key,None);self.store.save(self.session);self.plan=None;self.render(False);return
        workflow=pack.definition['chat_ui'].get('workflow')
        if not workflow:self.error(ValueError('This pack does not declare the supported files.review tool.'));return
        if self.online:self.error(ValueError('File review uses a local model. Select On device in Model settings.'));return
        model=self.session.get('model','')
        if not model:self.error(ValueError('Select a local model first.'));return
        root=Path(self.session.get(source_key,str(files.downloads_folder())))
        if not root.is_dir():self.command(pack,'/change-folder');return
        ledger=self.session['progress'].setdefault(str(root.resolve()),{})
        self.status.setText('Analysing files…')
        def ready(plan):
            self.plan=plan;self.store.save(self.session)
            if not plan['rows']:
                self.append({'role':'assistant','text':'Done.','scan_next':plan['remaining']>0,'progress':f'{plan["reviewed"]} reviewed · {plan["remaining"]} remaining'})
            self.render()
        self.run(lambda:files.preview(root,ledger,self.engine,model,self.jobs.stop,self.jobs.updated.emit,workflow),ready)
    def render_plan(self):
        plan=self.plan;frame,v=card('Suggested changes',f'{plan["pdf_found"]} PDFs found · {plan["reviewed"]} already reviewed · {plan["remaining"]} remaining');checks=[];all_box=QCheckBox('Select all');all_box.setChecked(True);v.addWidget(all_box)
        for row in plan['rows']:
            check=QCheckBox(row['relative']+'\n→ '+row['target']);check.setChecked(row['selected']);check.toggled.connect(lambda value,row=row:row.update(selected=value));v.addWidget(check);checks.append(check)
        all_box.toggled.connect(lambda value:[c.setChecked(value) for c in checks])
        def confirm():
            if not self.idle():return
            if self.plan is not plan or self.action_pack() is None:raise ValueError('This preview is no longer active. Scan again.')
            ledger=self.session['progress'][plan['root']]
            def done(result):
                self.store.save(self.session);self.plan=None
                text='Done.' if not result['errors'] else 'Some file changes need attention:\n'+'\n'.join(result['errors'])
                current,_=files.inventory(plan['root']);remaining=sum(f'{i["relative"]}:{i["size"]}:{i["mtime"]}' not in ledger for i in current);reviewed=sum(v in ('changed','kept','uncertain','too_large') for v in ledger.values());changed=sum(v=='changed' for v in ledger.values())
                self.append({'role':'assistant','text':text,'scan_next':True,'progress':f'{reviewed} reviewed · {changed} changed · {remaining} remaining'});self.render()
            self.run(lambda:files.execute(plan,ledger),done)
        v.addWidget(button('Confirm',confirm,True));v.addWidget(button('Cancel',lambda:(setattr(self,'plan',None),self.render())))
        self.feed_layout.addWidget(frame)
    def settings(self,page=None):
        if not self.idle():return
        dialog=QDialog(self);dialog.setWindowTitle('Settings');dialog.resize(930,700);h=QHBoxLayout(dialog);nav=QListWidget();nav.setFixedWidth(180);nav.addItems(['Models','Packs','Create pack','Benchmark','Appearance','Help']);stack=QStackedWidget();h.addWidget(nav);h.addWidget(stack,1)
        for name in ['Models','Packs','Create pack','Benchmark','Appearance','Help']:
            area=QScrollArea();area.setWidgetResizable(True);w=QWidget();v=QVBoxLayout(w);v.setSpacing(14);v.addWidget(label(name));area.setWidget(w);stack.addWidget(area)
            getattr(self,'settings_'+name.lower().replace(' ','_'))(v,dialog)
            v.addStretch()
        nav.currentRowChanged.connect(stack.setCurrentIndex);nav.setCurrentRow(['Models','Packs','Create pack','Benchmark','Appearance','Help'].index(page) if isinstance(page,str) else 0);dialog.exec();self.refresh_models();self.refresh_packs();self.restore_selection();self.render(False)
    def settings_models(self,v,dialog):
        v.addWidget(button('Download models',lambda:self.catalogue_dialog('models')))
        for path in self.store.settings.get('models',[]):
            frame,row=card(Path(path).name,str(path));profile=QComboBox();profile.addItem('Automatic prompt format','auto');profile.addItem('Embedded template','embedded');profile.addItem('Legacy ChatML','chatml');profile.setCurrentIndex(max(0,profile.findData(self.store.settings.get('model_profiles',{}).get(path,'auto'))));profile.currentIndexChanged.connect(lambda index,p=path,c=profile:(self.store.settings.setdefault('model_profiles',{}).update({p:c.currentData()}),self.store.save_settings()));row.addWidget(profile);row.addWidget(button('Remove from list',lambda checked=False,p=path:self.remove_model(p,dialog)));v.addWidget(frame)
        def add():
            path,_=QFileDialog.getOpenFileName(dialog,'Choose local model','','Local models (*.litertlm *.gguf)')
            if path:
                from .model_files import validate_model
                try:validate_model(path)
                except ValueError as e:self.error(e);return
            if path and path not in self.store.settings['models']:self.store.settings['models'].append(path);self.store.save_settings();dialog.accept()
        v.addWidget(button('Add local model',add));backend=QComboBox();backend.addItems(['CPU','GPU']);backend.setCurrentText(self.store.settings.get('backend','CPU'));backend.currentTextChanged.connect(lambda s:self.setting('backend',s));v.addWidget(label('LiteRT-LM backend · GGUF uses CPU'));v.addWidget(backend)
        strict=QCheckBox('Strict reference answers');strict.setChecked(self.store.settings.get('strict',True));strict.toggled.connect(lambda b:self.setting('strict',b));v.addWidget(strict)
        reply=QComboBox();reply.addItems(['Short','Detailed']);reply.setCurrentText(self.store.settings.get('reply','Short'));reply.currentTextChanged.connect(lambda s:self.setting('reply',s));v.addWidget(label('Reply length'));v.addWidget(reply)
        v.addWidget(label('AI connection'));local=button('✓ On device' if not self.online else 'On device',lambda:(setattr(self,'online',None),dialog.accept()),not self.online);v.addWidget(local)
        def connect():
            model,ok=QInputDialog.getText(dialog,'OpenRouter','Model ID:')
            if not ok or not model:return
            key,ok=QInputDialog.getText(dialog,'OpenRouter','API key (kept in memory only):',QLineEdit.EchoMode.Password)
            if ok and key and QMessageBox.question(dialog,'Connect online AI?','Your messages and recent conversation will be sent to OpenRouter. Pack excerpts require separate confirmation.')==QMessageBox.StandardButton.Yes:self.online=(model,key);dialog.accept()
        v.addWidget(button('Connect OpenRouter',connect))
    def setting(self,key,value):self.store.settings[key]=value;self.store.save_settings()
    def remove_model(self,path,dialog):self.store.settings['models'].remove(path);self.store.save_settings();dialog.accept()
    def settings_packs(self,v,dialog):
        v.addWidget(button('Download packs',lambda:self.catalogue_dialog('packs')));v.addWidget(button('Import pack',lambda:self.import_pack(dialog)))
        for pack in self.catalogue:
            frame,row=card(pack.name);visible=QCheckBox('Show in pack selector');visible.setChecked(pack.path.name not in self.store.settings.get('hidden_packs',[]))
            def visibility(value,p=pack):
                hidden=set(self.store.settings.get('hidden_packs',[]));hidden.discard(p.path.name) if value else hidden.add(p.path.name);self.setting('hidden_packs',sorted(hidden))
            visible.toggled.connect(visibility);row.addWidget(visible);details=QGroupBox('Description');details.setCheckable(True);details.setChecked(False);dv=QVBoxLayout(details);description=label(pack.manifest.get('description',''));dv.addWidget(description);description.hide();details.toggled.connect(description.setVisible);row.addWidget(details)
            def remove(checked=False,p=pack):
                if QMessageBox.question(dialog,'Remove pack','Remove this app’s copy of '+p.name+'?')==QMessageBox.StandardButton.Yes:p.path.unlink();dialog.accept()
            row.addWidget(button('Remove',remove))
            if pack.sources:row.addWidget(button('Quality report',lambda checked=False,p=pack:self.quality_report(p)))
            v.addWidget(frame)
    def quality_report(self,pack):
        d=QDialog(self);d.setWindowTitle('Preparation quality');d.resize(800,650);v=QVBoxLayout(d);text=QPlainTextEdit();text.setReadOnly(True);text.setPlainText(json.dumps([{'source':source.get('title',''),'quality':source.get('preparation_quality','No report in this pack.')} for source in pack.sources],ensure_ascii=False,indent=2));v.addWidget(text);v.addWidget(button('Close',d.accept));d.exec()
    def import_pack(self,dialog=None,path=None):
        if not path:path,_=QFileDialog.getOpenFileName(self,'Import pack','','DataEater (*.dataeater)')
        if not path:return
        try:
            pack=read(path,self.beta);dest=self.store.unique('packs',Path(path).name);atomic(dest,Path(path).read_bytes());self.refresh_packs()
            if dialog:dialog.accept()
            self.status.setText(pack.name+' imported')
        except Exception as e:self.error(e)
    def settings_create_pack(self,v,dialog):
        name=QLineEdit();name.setPlaceholderText('Pack name');v.addWidget(name);selected=[];listing=label('');v.addWidget(listing)
        def choose():
            paths,_=QFileDialog.getOpenFileNames(dialog,'Choose files','','Documents (*.pdf *.txt *.md *.markdown)')
            if paths:selected[:]=paths;listing.setText('\n'.join(Path(p).name for p in paths))
        v.addWidget(button('Choose files',choose));ocr=QCheckBox('Offline OCR for scanned pages (English)');v.addWidget(ocr);encrypt=QCheckBox('Encrypt');v.addWidget(encrypt)
        def build():
            if not name.text().strip() or not selected:self.error(ValueError('Enter a name and choose files.'));return
            pack_name=name.text().strip();ocr_enabled=ocr.isChecked();inputs=list(selected)
            output=self.store.unique('packs',pack_name.replace('/','-')+'.dataeater');vault=None
            if encrypt.isChecked():
                vault=self.open_publisher()
                if not vault:return
            dialog.accept()
            def work():
                if vault:
                    with tempfile.TemporaryDirectory(dir=self.store.root/'cache') as tmp:
                        plain=Path(tmp)/'plain.dataeater';creation.create(inputs,pack_name,plain,ocr_enabled,self.jobs.stop,self.jobs.updated.emit);vault.encrypt(plain,output)
                    return str(output)
                return creation.create(inputs,pack_name,output,ocr_enabled,self.jobs.stop,self.jobs.updated.emit)
            self.run(work,lambda p:(self.refresh_packs(),self.append({'role':'assistant','text':'Created '+Path(p).name}),self.render()))
        v.addWidget(button('Create',build,True))
        def export_review():
            if not selected:self.error(ValueError('Choose source files first.'));return
            path,_=QFileDialog.getSaveFileName(dialog,'Save optimisation ZIP','optimisation.zip','ZIP (*.zip)')
            if path:
                if Path(path).exists():self.error(ValueError('Choose a new ZIP filename.'));return
                use_ocr=ocr.isChecked();inputs=list(selected);dialog.accept();self.run(lambda:creation.review_zip(inputs,path,use_ocr,self.jobs.stop),lambda p:QMessageBox.information(self,'Prepared ZIP',p))
        v.addWidget(button('Prepare LLM optimisation ZIP',export_review))
        def continued():
            path,_=QFileDialog.getOpenFileName(dialog,'Choose reviewed optimisation ZIP','','ZIP (*.zip)')
            if not path:return
            target=self.store.unique('packs','reviewed.dataeater');encrypted=encrypt.isChecked();dialog.accept()
            self.run(lambda:creation.continue_review(path,str(target),encrypted),lambda p:(self.refresh_packs(),self.render()))
        v.addWidget(button('Continue after optimisation',continued))
        if self.beta:
            def prepare_ai():
                path,_=QFileDialog.getOpenFileName(dialog,'Choose original PDF','','PDF (*.pdf)')
                if not path:return
                pages,ok=QInputDialog.getText(dialog,'Prepare AI pack','Physical PDF pages (example: 209-210,242-243)')
                if not ok or not pages.strip():return
                parent=QFileDialog.getExistingDirectory(dialog,'Choose parent folder for a new AI workspace')
                if not parent:return
                import uuid
                target=Path(parent)/('ai-pack-'+uuid.uuid4().hex[:8]);pack_name=name.text().strip() or Path(path).stem
                dialog.accept()
                from dataeater_builder.ai_authoring import prepare
                self.run(lambda:prepare(path,target,pages,pack_name,stop=self.jobs.stop),lambda result:QMessageBox.information(self,'AI workspace ready',str(target)))
            v.addWidget(button('Prepare AI pack',prepare_ai))
            def illustrated():
                path,_=QFileDialog.getOpenFileName(dialog,'Choose checked illustrated preparation','','Preparation (*.zip *.json)')
                if not path:return
                if Path(path).suffix=='.json':path=str(Path(path).parent)
                target=self.store.unique('packs','illustrated.dataeater');dialog.accept()
                from dataeater_builder.illustrated import build
                self.run(lambda:build(path,target),lambda result:(self.refresh_packs(),QMessageBox.information(self,'Created illustrated pack',str(target))))
            v.addWidget(button('Create illustrated pack',illustrated))
        v.addWidget(button('Secret key vault',lambda:self.vault_dialog()))
    def open_publisher(self):
        if self.publisher:return self.publisher
        from .vault import PublisherVault
        password,ok=QInputDialog.getText(self,'Secret key vault','Vault password (at least10characters):',QLineEdit.EchoMode.Password)
        if not ok:return None
        try:self.publisher=PublisherVault(self.store,password);return self.publisher
        except Exception as e:self.error(e);return None
    def vault_dialog(self):
        vault=self.open_publisher()
        if not vault:return
        d=QDialog(self);d.setWindowTitle('Secret key vault');v=QVBoxLayout(d)
        for name in list(vault.records):
            def licence(checked=False,name=name):
                try:
                    pack=read(self.store.root/'packs'/name,self.beta);request,ok=QInputDialog.getMultiLineText(d,'Generate licence','Customer request code:')
                    if not ok:return
                    expiry,ok=QInputDialog.getText(d,'Licence expiration','Never,30d,orYYYY-MM-DD:',text='never')
                    if not ok:return
                    code=vault.licence(name,pack,request,expiry);path,_=QFileDialog.getSaveFileName(d,'Save licence',name+'.lic','Licence (*.lic)')
                    if path:atomic(path,code.encode())
                except Exception as e:self.error(e)
            v.addWidget(button(name,licence))
            def remove(checked=False,name=name):
                if QMessageBox.question(d,'Remove key','Remove the saved publisher keys for '+name+'?')==QMessageBox.StandardButton.Yes:del vault.records[name];vault.save();d.accept()
            v.addWidget(button('Remove saved key',remove))
        if not vault.records:v.addWidget(label('No private pack keys stored.'))
        def backup():
            if not vault.path.exists():return
            path,_=QFileDialog.getSaveFileName(d,'Save encrypted vault backup','publishers.enc','Encrypted vault (*.enc)')
            if path:atomic(path,vault.path.read_bytes())
        def restore():
            path,_=QFileDialog.getOpenFileName(d,'Restore encrypted vault','','Encrypted vault (*.enc)')
            if not path:return
            if Path(path).stat().st_size>1024*1024:raise ValueError('Vault backup is too large.')
            password,ok=QInputDialog.getText(d,'Backup password','Password used for this backup:',QLineEdit.EchoMode.Password)
            if ok:vault.restore(Path(path).read_bytes(),password);d.accept()
        v.addWidget(button('Save encrypted backup',backup));v.addWidget(button('Restore encrypted backup',restore));v.addWidget(button('Close',d.accept));d.exec()
    def catalogue_dialog(self,kind):
        d=QDialog(self);d.setWindowTitle('Download '+kind);d.resize(760,580);v=QVBoxLayout(d);search=QLineEdit();search.setPlaceholderText('Filter available files');v.addWidget(search);items=QListWidget();v.addWidget(items,1);description_box=QGroupBox('Description');description_box.setCheckable(True);description_box.setChecked(False);description_layout=QVBoxLayout(description_box);description=label('');description_layout.addWidget(description);description.hide();description_box.toggled.connect(description.setVisible);v.addWidget(description_box);entries=[]
        recommended=QCheckBox('Recommended only')
        model_format=QComboBox();model_format.addItem('LiteRT-LM','litertlm');model_format.addItem('GGUF · CPU','gguf')
        if kind=='models':v.addWidget(model_format);v.addWidget(recommended)
        def refresh_filter():
            items.clear()
            for entry in entries:
                if kind=='models' and not entry['name'].lower().endswith('.'+model_format.currentData()):continue
                if search.text().casefold() not in entry['name'].casefold():continue
                if kind=='models' and recommended.isChecked():continue
                item=QListWidgetItem(entry['name']);item.setData(Qt.ItemDataRole.UserRole,entry);items.addItem(item)
            if kind=='models' and recommended.isChecked():description.setText('No Linux model recommendations have been validated yet. Switch to All to browse.')
        search.textChanged.connect(refresh_filter);recommended.toggled.connect(refresh_filter)
        items.currentItemChanged.connect(lambda item,_:description.setText((item.data(Qt.ItemDataRole.UserRole).get('description','') or '')[:2000]) if item else None)
        def loaded(values):entries[:]=values;refresh_filter()
        def refresh():
            query=search.text().strip() or ('gguf' if model_format.currentData()=='gguf' else 'litert');fmt=model_format.currentData()
            self.run((lambda:downloads.models_catalogue(query,fmt)) if kind=='models' else downloads.packs_catalogue,lambda values:loaded(values) if kind!='models' or model_format.currentData()==fmt else None)
        def change_format():entries.clear();items.clear();description.clear()
        model_format.currentIndexChanged.connect(change_format)
        def get():
            item=items.currentItem()
            if not item:return
            entry=item.data(Qt.ItemDataRole.UserRole);target=self.store.unique('models' if kind=='models' else 'packs',Path(entry['name']).name);d.accept()
            def done(path):
                if kind=='models':self.store.settings['models'].append(path);self.store.save_settings();self.refresh_models()
                else:self.refresh_packs()
                QMessageBox.information(self,'Download complete',Path(path).name)
            self.run(lambda:downloads.download(entry,target,self.jobs.stop,self.jobs.updated.emit),done)
        v.addWidget(button('Search' if kind=='models' else 'Refresh',refresh));v.addWidget(button('Download',get,True));v.addWidget(button('Close',d.accept));QTimer.singleShot(0,refresh);d.exec()
    def settings_benchmark(self,v,dialog):
        questions=QPlainTextEdit();questions.setPlaceholderText('One question per line');v.addWidget(questions);models=[];packs=[]
        for path in self.store.settings.get('models',[]):
            check=QCheckBox(Path(path).name);v.addWidget(check);models.append((check,path))
        use=QCheckBox('Use packs');use.setChecked(True);v.addWidget(use)
        for pack in self.catalogue:
            if pack.chunks:
                check=QCheckBox(pack.name);check.setChecked(pack in self.active_packs);v.addWidget(check);packs.append((check,pack))
        human=QCheckBox('Human rating');v.addWidget(human)
        def start():
            selected=[path for check,path in models if check.isChecked()];q=[q.strip() for q in questions.toPlainText().splitlines() if q.strip()];chosen=[p for c,p in packs if c.isChecked()] if use.isChecked() else []
            if not selected or not q:self.error(ValueError('Choose models and enter questions.'));return
            if len(q)*len(selected)>100:self.error(ValueError('Use at most100question/model pairs per run.'));return
            if self.online:self.error(ValueError('Benchmark uses local models. Select On device first.'));return
            rating=human.isChecked();dialog.accept();output=self.store.root/'benchmark'/('benchmark-'+datetime.datetime.now().strftime('%Y%m%d-%H%M%S')+'-'+uuid.uuid4().hex[:6]+'.json')
            def work():
                report={'format':'dataeater-benchmark','version':1,'date':datetime.datetime.now().astimezone().isoformat(),'hardware':hardware(),'backend':self.store.settings.get('backend','CPU'),'reply_length':self.store.settings.get('reply','Short'),'packs':[p.name for p in chosen],'rows':[]}
                for model in selected:
                    for question in q:
                        if self.jobs.stop.is_set():raise InterruptedError('Stopped.')
                        current_packs=[self.device.recheck(p,self.beta) for p in chosen]
                        result=answer(self.engine,model,question,[],current_packs,self.store.settings,self.jobs.stop,self.jobs.updated.emit)
                        report['rows'].append({'model':Path(model).name,'question':question,'answer':result['text'],**result['timing'],'rating':None});json_write(output,report)
                return report
            def done(report):
                for i,row in enumerate(report['rows']):self.append({'role':'assistant','text':row['model']+'\n'+row['question']+'\n\n'+row['answer'],**({'benchmark':{'file':output.name,'row':i}} if rating else {})})
                self.benchmark_table(output,report);self.render()
            self.run(work,done)
        v.addWidget(button('Run benchmark',start,True));v.addWidget(label('Results'));results=QListWidget();results.setSelectionMode(QAbstractItemView.SelectionMode.ExtendedSelection)
        for p in sorted((self.store.root/'benchmark').glob('*.json')):results.addItem(p.name)
        v.addWidget(results)
        def export():
            folder=files.downloads_folder();folder.mkdir(exist_ok=True)
            for item in results.selectedItems():
                p=self.store.root/'benchmark'/item.text();dest=folder/p.name
                if dest.exists():raise ValueError('Download already exists: '+dest.name)
                with dest.open('xb') as f:f.write(p.read_bytes())
        def delete():
            if QMessageBox.question(dialog,'Delete results','Remove selected benchmark reports?')==QMessageBox.StandardButton.Yes:
                for item in results.selectedItems():p=self.store.root/'benchmark'/item.text();p.unlink();p.with_suffix('.md').unlink(missing_ok=True);results.takeItem(results.row(item))
        def share():
            selected=results.selectedItems()
            if selected:subprocess.Popen(['xdg-email','--attach',str(self.store.root/'benchmark'/selected[0].text())],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        v.addWidget(button('Download selected',lambda:self.guard(export)));v.addWidget(button('Share email draft',lambda:self.guard(share)));v.addWidget(button('Delete selected',delete))
    def guard(self,call):
        try:return call()
        except Exception as e:self.error(e)
    def benchmark_table(self,path,report):
        text='# DataEater benchmark\n\n'+report['date']+'\n\n'+json.dumps(report['hardware'],ensure_ascii=False)+'\n\nModel | Runtime | Backend | Load(s) | Answer(s) | Human rating\n---|---|---|---:|---:|---:\n'
        for row in report['rows']:text+=f'{row["model"]} | {row.get("runtime", "")} | {row.get("backend", "")} | {row.get("load_seconds",0)} | {row.get("answer_seconds",0)} | {row.get("rating") or ""}\n'
        for row in report['rows']:text+='\nQuestion: '+row['question']+'\n\n'+row['answer']+'\n'
        atomic(Path(path).with_suffix('.md'),text.encode())
    def rate(self,message,rating):
        ref=message['benchmark'];path=self.store.root/'benchmark'/Path(ref['file']).name
        try:
            report=json.loads(path.read_text());report['rows'][ref['row']]['rating']=rating or None;json_write(path,report);self.benchmark_table(path,report)
            message['rating']=rating;self.store.save(self.session)
        except Exception as e:self.error(e)
    def settings_appearance(self,v,dialog):
        sizes=QComboBox();sizes.addItems(['Small','Default','Large']);sizes.setCurrentText(self.store.settings.get('text_size','Default'))
        def change(value):self.setting('text_size',value);self.apply_size()
        sizes.currentTextChanged.connect(change);v.addWidget(label('Text size'));v.addWidget(sizes)
    def apply_size(self):self.setStyleSheet(STYLE+f'QWidget {{font-size:{dict(Small=12,Default=14,Large=18)[self.store.settings.get("text_size","Default")]}px;}}')
    def settings_help(self,v,dialog):
        v.addWidget(label('Add a local .litertlm or .gguf text model and import a .dataeater pack. Choose both below the message box. None disables pack search.\n\nFile sorter uses a local model and reviewed changes. Start reads the first PDF pages, using English offline OCR when needed. Confirm applies only checked suggestions. New chats start fresh progress.\n\nRight-click a chat to pin, rename, export or remove it. Enter sends; Shift+Enter adds a line. Ctrl+N starts a chat.\n\nPrivate packs use a separate Linux device identity and a password-encrypted vault. Phone licences cannot be reused. Offline expiration depends on the system clock. Hashes do not authenticate a publisher.\n\nOnline AI is optional. Its key is kept only in memory. Confirm sharing pack excerpts separately.'))
        v.addStretch();v.addWidget(label('Version\n0.2.0.2 · '+('Beta' if self.beta else 'Stable channel')+'\nKnowledge packs: text, illustrated and required source context\n\nSupport development:\nUQAqSy48X0txj_-5qCU0HLP_N-hail6_bLUfgSbt44xWElr8\n(send GRAM on TON blockchain)',True))
    def closeEvent(self,event):
        if self.jobs.busy:
            self.stop_operation();self.error(ValueError('Stopping the current operation. Close again after it finishes.'));event.ignore();return
        self.jobs.close();self.engine.close();self.device.key=None;self.publisher=None;self.online=None;event.accept()

def main():
    import argparse
    parser=argparse.ArgumentParser();parser.add_argument('--channel',choices=['stable','beta'],default='beta');parser.add_argument('--data-dir');parser.add_argument('packs',nargs='*');args=parser.parse_args()
    app=QApplication(sys.argv);app.setApplicationName('DataEater Beta' if args.channel=='beta' else 'DataEater');app.setOrganizationName('DataEater');app.setDesktopFileName('com.dataeater.linux.beta' if args.channel=='beta' else 'com.dataeater.linux')
    from .instance import acquire
    profile=Store(args.channel,args.data_dir)
    try:instance_lock=acquire(profile.root)
    except BlockingIOError:
        QMessageBox.information(None,'DataEater','This app is already open. Use Import pack in its existing window.');return
    try:window=Window(args.channel,args.data_dir)
    except Exception as e:
        QMessageBox.critical(None,'Could not open DataEater',str(e));os.close(instance_lock);return
    window.apply_size();window.show()
    for path in args.packs:QTimer.singleShot(0,lambda path=path:window.import_pack(path=path))
    sys.exit(app.exec())

"""Password-encrypted publisher records; never stored in chat or preparation ZIPs."""
import os,json,base64,tempfile,copy
from pathlib import Path
from cryptography.hazmat.primitives.kdf.scrypt import Scrypt
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives import serialization
from dataeater_builder import packaging as p
from .storage import atomic
class PublisherVault:
    def __init__(self,store,password):
        if len(password)<10:raise ValueError('Use at least10characters for the vault password.')
        self.path=store.root/'vault/publishers.enc';self.password=password;self.records={}
        if self.path.exists():
            raw=self.path.read_bytes()
            if len(raw)>1024*1024 or len(raw)<60:raise ValueError('Invalid vault.')
            self.records=json.loads(AESGCM(self.derive(raw[:16])).decrypt(raw[16:28],raw[28:],b'DataEater-publisher-v1'))
    def derive(self,salt):return Scrypt(salt=salt,length=32,n=2**15,r=8,p=1).derive(self.password.encode())
    def save(self):
        salt=os.urandom(16);nonce=os.urandom(12)
        atomic(self.path,salt+nonce+AESGCM(self.derive(salt)).encrypt(nonce,json.dumps(self.records).encode(),b'DataEater-publisher-v1'))
    def encrypt(self,plain,output):
        private,public=p.create_creator_keypair();public=base64.b64encode(public.public_bytes(serialization.Encoding.DER,serialization.PublicFormat.SubjectPublicKeyInfo)).decode()
        output=Path(output);old_records=copy.deepcopy(self.records);old_vault=self.path.read_bytes() if self.path.exists() else None
        if output.exists():raise ValueError('Output already exists.')
        with tempfile.TemporaryDirectory(dir=output.parent) as temp:
            stage=Path(temp)/'locked.dataeater';key,_=p.encrypt_database_file(str(plain),str(stage),creator_public_key=public)
            self.records[output.name]={'key':base64.b64encode(key).decode(),'private':base64.b64encode(private.private_bytes(serialization.Encoding.DER,serialization.PrivateFormat.PKCS8,serialization.NoEncryption())).decode()}
            try:
                self.save();os.link(stage,output)
            except BaseException:
                self.records=old_records
                if old_vault is None:self.path.unlink(missing_ok=True)
                else:atomic(self.path,old_vault)
                raise
    def licence(self,name,pack,request,expiry):
        record=self.records[name];private=serialization.load_der_private_key(base64.b64decode(record['private']),None)
        result=p.build_licence(base64.b64decode(record['key']),p.read_request_code(request),p.parse_expiry(expiry),pack.manifest['database_id'],database_fingerprint=p.database_fingerprint(pack.manifest))
        return p.encode_licence(p.sign_licence(result,private))
    def restore(self,raw,password):
        if len(raw)<60 or len(raw)>1024*1024:raise ValueError('Invalid encrypted vault backup.')
        derived=Scrypt(salt=raw[:16],length=32,n=2**15,r=8,p=1).derive(password.encode())
        from cryptography.exceptions import InvalidTag
        try:records=p._json_loads(AESGCM(derived).decrypt(raw[16:28],raw[28:],b'DataEater-publisher-v1').decode())
        except InvalidTag:raise ValueError('Incorrect password or damaged vault backup.') from None
        if not isinstance(records,dict) or len(records)>1000:raise ValueError('Invalid backup records.')
        for name,value in records.items():
            if not isinstance(name,str) or Path(name).name!=name or len(name)>256 or not isinstance(value,dict) or set(value)!={'key','private'}:raise ValueError('Invalid backup key record.')
            key=base64.b64decode(value['key'],validate=True)
            if len(key)!=32:raise ValueError('Invalid content key.')
            private=serialization.load_der_private_key(base64.b64decode(value['private'],validate=True),None)
            from cryptography.hazmat.primitives.asymmetric import ec
            if not isinstance(private,ec.EllipticCurvePrivateKey) or not isinstance(private.curve,ec.SECP256R1):raise ValueError('Invalid publisher key.')
            if name in self.records and self.records[name]!=value:raise ValueError('A different key already uses this database name. Restore into an empty vault.')
        old=copy.deepcopy(self.records)
        try:self.records.update(records);self.save()
        except BaseException:self.records=old;raise

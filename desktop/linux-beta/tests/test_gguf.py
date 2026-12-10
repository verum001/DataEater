"""Synthetic backend/format checks; no network or model weights needed."""
import io
import json
from pathlib import Path
import struct
import sys
import tempfile
import threading
import unittest
from unittest.mock import patch
from jinja2.exceptions import SecurityError

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'src'))
from dataeater_linux.inference import Engine, ContextBudget, answer
from dataeater_linux.model_files import validate_model
from dataeater_linux.gguf import GGUF
from dataeater_linux import downloads
from test_retrieval import pack

HEADER = b'GGUF' + struct.pack('<IQQ', 3, 10, 10)
TEMPLATE = "{% for m in messages %}{{ m.role }}:{{ m.content }}\n{% endfor %}assistant:"


class Native:
    instances = []
    def __init__(self, **kwargs):
        self.kwargs = kwargs
        self.metadata = {'tokenizer.chat_template': TEMPLATE}
        self.closed = False
        self.calls = []
        self.resets = 0
        self.instances.append(self)
    def tokenize(self, text, **kwargs):
        self.tokenize_kwargs = kwargs
        return list(text)
    def detokenize(self, tokens, **kwargs): return b''
    def token_bos(self): return -1
    def token_eos(self): return -1
    def close(self): self.closed = True
    def reset(self): self.resets += 1
    def create_completion(self, **kwargs):
        self.calls.append(kwargs)
        yield {'choices': [{'text': 'Test '}]}
        yield {'choices': [{'text': 'answer [1].'}]}


class GGUFTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.path = self.root / 'invented.gguf'
        self.path.write_bytes(HEADER)
        self.engine = Engine(self.root / 'cache')
        self.mock = patch('llama_cpp.Llama', Native)
        self.mock.start()
        Native.instances.clear()
        self.messages = [{'role': 'user', 'content': 'Question'}]
    def tearDown(self):
        self.engine.close()
        self.mock.stop()
        self.temp.cleanup()
    def test_format_checks(self):
        self.assertEqual('.gguf', validate_model(self.path))
        for body in (b'GGUF', b'LITERTLM'+b'x'*20, b'GGUF'+struct.pack('<IQQ',4,10,10),
                     b'GGUF'+struct.pack('<IQQ',3,0,10)):
            self.path.write_bytes(body)
            with self.assertRaises(ValueError): validate_model(self.path)
        self.path.write_bytes(HEADER)
        split = self.root / 'model-00001-of-00002.gguf'
        split.write_bytes(HEADER)
        with self.assertRaisesRegex(ValueError, 'Split'): validate_model(split)
    def test_stream_and_reuse_cpu_even_if_litert_gpu_selected(self):
        parts = []
        text, timing = self.engine.generate(self.path, self.messages, progress=parts.append, backend='GPU', tokens=42)
        native = self.engine.engine.model
        self.assertEqual('Test answer [1].', text)
        self.assertEqual('CPU', timing['backend'])
        self.assertEqual('llama.cpp', timing['runtime'])
        self.assertIn('Test ', parts)
        self.assertEqual('Test answer [1].', parts[-1])
        self.assertEqual(0, native.kwargs['n_gpu_layers'])
        self.assertEqual(2048, native.kwargs['n_ctx'])
        self.assertEqual(42, native.calls[0]['max_tokens'])
        self.assertEqual({'add_bos': False, 'special': True}, native.tokenize_kwargs)
        _, second = self.engine.generate(self.path, self.messages)
        self.assertEqual(1, len(Native.instances))
        self.assertEqual(0, second['load_seconds'])
    def test_exact_formatted_budget_never_silently_truncates(self):
        with self.assertRaises(ContextBudget):
            self.engine.generate(self.path, [{'role':'user','content':'x'*1800}], tokens=384)
        self.assertEqual([], self.engine.engine.model.calls)
    def test_missing_template_rejected_without_llama2_fallback(self):
        gguf = GGUF(self.path)
        try:
            gguf.model.metadata = {}
            with self.assertRaisesRegex(ValueError, 'no embedded'): gguf.prepare(self.messages, 'auto')
            self.assertTrue(gguf.prepare(self.messages, 'chatml')[0])
            gguf.model.metadata = {'tokenizer.chat_template':'x'*65537}
            with self.assertRaisesRegex(ValueError, 'size'): gguf.prepare(self.messages, 'embedded')
        finally: gguf.close()
    def test_cancel_during_stream_cleans_up_and_next_call_works(self):
        def progress(text):
            if text == 'Test ': self.engine.cancel()
        with self.assertRaises(InterruptedError):
            self.engine.generate(self.path, self.messages, progress=progress)
        self.assertIsNone(self.engine.active)
        self.assertEqual(1, self.engine.engine.model.resets)
        self.assertEqual('Test answer [1].', self.engine.generate(self.path, self.messages)[0])
    def test_already_cancelled_never_loads(self):
        stop = threading.Event(); stop.set()
        with self.assertRaises(InterruptedError): self.engine.generate(self.path, self.messages, stop)
        self.assertEqual([], Native.instances)
    def test_switch_models_releases_previous_context(self):
        self.engine.generate(self.path, self.messages)
        old = self.engine.engine.model
        second = self.root / 'another.gguf'; second.write_bytes(HEADER)
        self.engine.generate(second, self.messages)
        self.assertTrue(old.closed)
        current = self.engine.engine.model
        lite = self.root / 'model.litertlm'; lite.write_bytes(b'LITERTLM')
        with patch('litert_lm.Engine', side_effect=ValueError('invented load failure')):
            with self.assertRaisesRegex(ValueError, 'invented load'): self.engine.generate(lite, self.messages)
        self.assertTrue(current.closed)
        self.assertIsNone(self.engine.path)
    def test_whole_passage_replan_rebuilds_only_retained_references(self):
        manual = pack('Pump fuse F12. '+('invented context '*65), 'Pump fuse F12. '+('other context '*65))
        result = answer(self.engine, self.path, 'fuse F12?', [], [manual],
                        {'strict':True,'reply':'Short'}, threading.Event(), lambda _:None)
        self.assertEqual(1, len(result['sources']))
        native = self.engine.engine.model
        prompt = bytes(native.calls[0]['prompt']).decode()
        self.assertIn(manual.chunks[0]['text'], prompt)
        self.assertNotIn(manual.chunks[1]['text'], prompt)
        self.assertEqual(1, result['sources'][0]['page'])
    def test_gguf_download_validates_header_checksum_and_leaves_no_partial(self):
        import hashlib
        item = {'url':'https://huggingface.co/invented/model.gguf','size':len(HEADER),
                'digest':'sha256:'+hashlib.sha256(HEADER).hexdigest()}
        target = self.root / 'download.gguf'
        with patch('urllib.request.urlopen', return_value=io.BytesIO(HEADER)):
            downloads.download(item, target, threading.Event())
        self.assertEqual(HEADER, target.read_bytes())
        target.unlink();item['digest']='sha256:'+'0'*64
        with patch('urllib.request.urlopen', return_value=io.BytesIO(HEADER)):
            with self.assertRaisesRegex(ValueError, 'checksum'): downloads.download(item,target,threading.Event())
        self.assertFalse(target.exists())
        self.assertEqual([], list(self.root.glob('.download-*')))
    def test_catalogue_formats_pin_revisions_and_skip_projectors_and_shards(self):
        siblings = [{'rfilename':n} for n in ('chat.gguf','chat.litertlm','mmproj.gguf','chat-00001-of-00002.gguf')]
        siblings[0].update(size=100, lfs={'sha256':'a'*64})
        values = [{'id':'invented/model','sha':'pinned','siblings':siblings}]
        with patch('dataeater_linux.downloads.fetch', return_value=values):
            gguf = downloads.models_catalogue('invented', 'gguf')
            self.assertEqual(['invented/model/chat.gguf'], [x['name'] for x in gguf])
            self.assertIn('/resolve/pinned/', gguf[0]['url'])
            self.assertEqual('sha256:'+'a'*64, gguf[0]['digest'])
            self.assertEqual('invented/model/chat.litertlm', downloads.models_catalogue('invented')[0]['name'])
    def test_selected_model_details_require_matching_revision_and_file(self):
        item = {'repository':'invented/model', 'revision':'pinned', 'filename':'chat.gguf'}
        data = {'sha':'pinned','siblings':[{'rfilename':'chat.gguf','size':100,'lfs':{'sha256':'a'*64}}]}
        with patch('dataeater_linux.downloads.fetch', return_value=data):
            self.assertEqual('sha256:'+'a'*64, downloads.model_details(item)['digest'])
            data['sha']='changed'
            with self.assertRaisesRegex(ValueError, 'revision'): downloads.model_details(item)
            data['sha']='pinned';data['siblings']=[]
            with self.assertRaisesRegex(ValueError, 'size'): downloads.model_details(item)
    def test_gguf_download_aborts_before_linking_when_cancelled_or_invalid(self):
        target = self.root/'download.gguf';item = {'url':'https://huggingface.co/invented/model.gguf'}
        stop = threading.Event();stop.set()
        with patch('urllib.request.urlopen', side_effect=AssertionError('No download after Stop')):
            with self.assertRaises(InterruptedError): downloads.download(item,target,stop)
        with patch('urllib.request.urlopen', return_value=io.BytesIO(b'not a model')):
            with self.assertRaisesRegex(ValueError, 'GGUF'): downloads.download(item,target,threading.Event())
        self.assertFalse(target.exists());self.assertEqual([], list(self.root.glob('.download-*')))
    def test_stop_after_last_download_block_still_prevents_publication(self):
        target=self.root/'download.gguf';stop=threading.Event()
        class CancelAtEOF(io.BytesIO):
            def read(self, size=-1):
                value=super().read(size)
                if not value:stop.set()
                return value
        with patch('urllib.request.urlopen', return_value=CancelAtEOF(HEADER)):
            with self.assertRaises(InterruptedError):
                downloads.download({'url':'https://huggingface.co/invented/file'},target,stop)
        self.assertFalse(target.exists());self.assertEqual([], list(self.root.glob('.download-*')))
    def test_embedded_template_disables_thinking_and_cannot_access_python(self):
        gguf = GGUF(self.path)
        try:
            gguf.model.metadata['tokenizer.chat_template'] = "{{ enable_thinking }}"
            self.assertEqual('False', bytes(gguf.prepare(self.messages, 'auto')[0]).decode())
            gguf.model.metadata['tokenizer.chat_template'] = "{{ ''.__class__.__mro__ }}"
            with self.assertRaises(SecurityError): gguf.prepare(self.messages, 'auto')
        finally: gguf.close()


if __name__ == '__main__': unittest.main()

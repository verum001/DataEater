"""Invented regression fixtures; these are not general accuracy evidence."""
import sys, threading, unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'src'))
from dataeater_linux.packs import Pack, Search, tokenize
from dataeater_linux.retrieval import explicit_code_pattern
from dataeater_linux.inference import answer


def pack(*texts, section='', data=None):
    chunks = [dict(id=str(i), source_id='invented', page=i+1, section=section, text=text)
              for i, text in enumerate(texts)]
    return Pack(Path('invented.dataeater'), {'name': 'Invented manual'}, data or {},
                'invented-digest', [{'id': 'invented'}], chunks)


class Retrieval(unittest.TestCase):
    def test_explicit_code_in_english_and_russian(self):
        manual = pack('Fuel pump fuse F12, 4 A.', 'Fuel pump fuse F120, 8 A.')
        for question in ('Where is fuse F12?', 'F12 fuse location?', 'Где предохранитель F12?',
                         'Где находится код ошибки F12?', 'fault code: F12', 'DTC F12'):
            with self.subTest(question=question):
                self.assertEqual(['0'], [c['id'] for _, c in Search([manual]).search(question)])

    def test_nearby_unknown_code_returns_no_reference(self):
        manual = pack('Fuel pump fuse F12, 4 A.', 'Fault code P0462: invented low voltage.')
        for question in ('Where is fuse F13?', 'What is error code P0463?', 'Где предохранитель F13?'):
            self.assertEqual([], Search([manual]).search(question))
        self.assertEqual('1', Search([manual]).search('fault code P0462')[0][1]['id'])

    def test_exact_identity_preserves_zeros_scripts_and_hyphens(self):
        pattern = explicit_code_pattern('fuse F012')
        self.assertTrue(pattern.search('F012.'))
        for text in ('F12', 'F0120', 'xF012', 'F012_x', 'Ф012'):
            self.assertIsNone(pattern.search(text))
        pattern = explicit_code_pattern('error code GT‑3400')
        for text in ('GT-3400', 'gt‑3400', 'GT–3400'):
            self.assertTrue(pattern.search(text))
        for text in ('GT3400', 'GT-3401'):
            self.assertIsNone(pattern.search(text))

    def test_ambiguous_or_unlabelled_queries_keep_ordinary_search(self):
        for question in ('F12 location', 'compare fuses F12 and F13', 'fuses F12–14',
                         'fuses F12/14', 'JCB3 fuse F12', 'model GT3400'):
            self.assertIsNone(explicit_code_pattern(question), question)
        self.assertTrue(Search([pack('Compare fuses F12 and F13.')]).search('compare fuses F12 and F13'))

    def test_descriptive_metadata_cannot_supply_identity(self):
        data = {'pages.json': b'{"pages":[{"source_id":"invented","page":1,"section_path":["F13"],"description":"Fuse F13"}]}'}
        manual = pack('Fuel pump fuse F12.', data=data)
        manual.chunks[0]['search_context'] = 'Fuse F13'
        self.assertEqual([], Search([manual]).search('fuse F13'))
        manual.chunks[0]['section'] = 'Fuse F13 location'
        self.assertTrue(Search([manual]).search('fuse F13'))

    def test_identity_filter_applies_before_result_limit(self):
        manual = pack(*(['Fuel pump fuse fuel pump location.'] * 60), 'Fuel pump fuse F12.')
        result = Search([manual]).search('fuel pump fuse F12 location', 1)
        self.assertEqual(1, len(result))
        self.assertIs(manual.chunks[-1], result[0][1])

    def test_russian_question_words_do_not_supply_evidence(self):
        self.assertEqual([], tokenize('Где какой почему сколько?'))
        self.assertEqual([], Search([pack('Где какой почему сколько?')]).search('Где насос?'))
        for word in ('не', 'нет', 'без', 'нельзя', 'до', 'после', 'бар'):
            self.assertIn(word, tokenize(word))

    def test_strict_missing_code_skips_local_and_online_generation(self):
        class Never:
            def generate(self, *args):
                raise AssertionError('Local model must not be called')
        with patch('dataeater_linux.inference.urllib.request.urlopen', side_effect=AssertionError('Network called')):
            for online in (None, ('invented-model', 'invented-key')):
                result = answer(Never(), '', 'fuse F13?', [], [pack('Fuel pump fuse F12.')],
                                {'strict': True}, threading.Event(), lambda _: None, online)
                self.assertEqual([], result['sources'])
                self.assertEqual([], result['diagrams'])
                self.assertIn('No matching', result['text'])

    def test_supported_code_keeps_whole_passage_and_exact_source(self):
        manual = pack('Fuel pump fuse F12. Disconnect power before inspection.')
        class Model:
            def generate(self, path, messages, *args):
                self.messages = messages
                return 'F12 [1]', {}
        model = Model()
        result = answer(model, '', 'fuse F12?', [], [manual], {'strict': True},
                        threading.Event(), lambda _: None)
        self.assertIn(manual.chunks[0]['text'], model.messages[0]['content'])
        self.assertEqual([{'number': 1, 'pack': 'Invented manual', 'file': 'invented.dataeater',
                          'sha256': manual.digest, 'source': 'invented', 'page': 1, 'section': ''}], result['sources'])

    def test_flexible_missing_code_marks_outside_knowledge(self):
        class Model:
            def generate(self, *args):
                return 'Evidence is unavailable.', {}
        result = answer(Model(), '', 'fuse F13?', [], [pack('Fuel pump fuse F12.')],
                        {'strict': False}, threading.Event(), lambda _: None)
        self.assertEqual([], result['sources'])
        self.assertTrue(result['outside_knowledge'])


if __name__ == '__main__':
    unittest.main()

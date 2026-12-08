#!/usr/bin/env python3
"""Offline deterministic extraction from a pinned, separately acquired XQuAD snapshot."""
import argparse, hashlib, json
from pathlib import Path

TITLES = {'Nikola_Tesla', 'Computational_complexity_theory', 'Steam_engine', 'Oxygen',
          'Apollo_program', 'Packet_switching', 'Prime_number', 'Force'}

def sha(data): return hashlib.sha256(data).hexdigest()
def save(path, value): path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + '\n')

def main():
    p = argparse.ArgumentParser(); p.add_argument('--upstream', type=Path, required=True)
    p.add_argument('--revision', required=True); p.add_argument('--output', type=Path, required=True); a = p.parse_args()
    a.output.mkdir(parents=True, exist_ok=True)
    corpus, questions, reference = [], [], {}
    for language in ['en', 'ru']:
        raw = (a.upstream / f'xquad.{language}.json').read_bytes()
        for article in json.loads(raw)['data']:
            title = article['title']
            for i, paragraph in enumerate(article['paragraphs']):
                chunk_id = f'{language}:{title}:{i + 1}'
                corpus.append(dict(id=chunk_id, source_id=f'{language}:{title}', section=f'Paragraph {i + 1}',
                                   page=0, text=paragraph['context'], language=language,
                                   source_url=f'https://github.com/google-deepmind/xquad/blob/{a.revision}/xquad.{language}.json',
                                   source_paragraph=i, title=title, text_sha256=sha(paragraph['context'].encode())))
                if title not in TITLES: continue
                for q in paragraph['qas']:
                    assert q['answers'] and all(paragraph['context'][v['answer_start']:v['answer_start'] + len(v['text'])] == v['text'] for v in q['answers'])
                    reference[(language, q['id'])] = (chunk_id, q)
        print(language, 'sha256', sha(raw))
    for qid in sorted(q for lang, q in reference if lang == 'en'):
        for scope, query_language, corpus_language in [('en', 'en', 'en'), ('ru', 'ru', 'ru'), ('ru-en', 'ru', 'en')]:
            target, annotation = reference[(corpus_language, qid)]
            query = reference[(query_language, qid)][1]['question']
            questions.append(dict(id=f'{scope}:{qid}', group=qid, scope=scope, query=query,
                                  expected=[target], answers=annotation['answers'],
                                  tags=['technical', 'human-annotated', 'cross-language' if scope == 'ru-en' else 'native-language'] +
                                  (['numerical'] if any(c.isdigit() for c in annotation['answers'][0]['text']) else []),
                                  review='upstream human annotations; offsets verified, no new independent manual audit'))
    # Deliberately invented equipment. These supplementary fixtures are NOT real service guidance.
    fixtures = [
        ('motor', 'Electrical protection', 1, 'Fictional Kestrel-24 training motor. Fuse table:\nF7 | fuel pump | 10 A\nF8 | cabin fan | 15 A\nF9 | work lamp | 5 A.'),
        ('motor', 'Fuel test', 2, 'Fictional Kestrel-24: idle fuel rail pressure is 380 bar at 850 rpm. Test with the engine warm. The return-line pressure must not exceed 2 bar.'),
        ('motor', 'Fuel filter replacement', 3, 'Fictional Kestrel-24 filter procedure: 1. Stop the motor. 2. Isolate the battery. 3. Release fuel pressure. 4. Replace the filter. 5. Restore power. 6. Check for leaks. Never release a fuel connection while the motor is running.'),
        ('motor', 'Fastener table', 4, 'Fictional Kestrel-24 tightening table:\nInjector hold-down bolt | 45 Nm\nFilter cover screw | 8 Nm\nDrain plug | 22 Nm. Do not apply injector torque to the filter cover.'),
        ('sensor', 'Sensor supply', 1, 'Fictional Lumen-18 laboratory sensor. Supply voltage: 24 V DC. Maximum supply current: 200 mA. The signal output is 4–20 mA. Do not connect the signal terminal directly to the supply.'),
        ('sensor', 'Calibration sequence', 2, 'Fictional Lumen-18 calibration: 1. Disconnect the sample. 2. Flush with reference gas. 3. Wait 60 seconds. 4. Press ZERO. 5. Reconnect the sample. Calibration must precede span adjustment.'),
        ('sensor', 'Connector pinout', 3, 'Fictional Lumen-18 connector table:\nPin 1 | +24 V\nPin 2 | ground\nPin 3 | analogue output\nPin 4 | alarm relay.'),
        ('sensor', 'Operating limits', 4, 'Fictional Lumen-18 operating limits: ambient temperature −10 to +50 °C; storage −20 to +70 °C; ingress rating IP54. Keep the enclosure closed during operation.'),
    ]
    for source, heading, page, text in fixtures:
        corpus.append(dict(id=f'fixture:{source}:{page}', source_id=f'fixture:{source}', section=heading, page=page,
                           text=text, language='en', title=f'Fictional {source} technical test manual',
                           source_url='Original Apache-2.0 synthetic test fixture', text_sha256=sha(text.encode())))
    extras = [
        ('motor',1,'Which fuse protects the fuel pump?', 'exact', 'F7'),
        ('motor',1,'What protects the petrol feed unit?', 'paraphrase', 'F7'),
        ('motor',1,'Какой предохранитель топливного насоса?', 'cross-language', 'F7'),
        ('motor',1,'What is the cabin fan fuse rating?', 'table', '15 A'),
        ('motor',2,'What rail pressure is required at idle?', 'numerical', '380 bar'),
        ('motor',2,'What is the permitted return-line pressure ceiling?', 'paraphrase', '2 bar'),
        ('motor',3,'What is the complete filter replacement sequence?', 'procedure', '1. Stop the motor.'),
        ('motor',3,'What happens immediately before replacing the filter?', 'procedure', '3. Release fuel pressure.'),
        ('motor',4,'How tightly is the filter cover screw fastened?', 'table', '8 Nm'),
        ('motor',4,'Момент затяжки болта крепления форсунки?', 'cross-language', '45 Nm'),
        ('sensor',1,'What DC voltage powers the sensor?', 'numerical', '24 V DC'),
        ('sensor',1,'What is the analogue signal current range?', 'exact', '4–20 mA'),
        ('sensor',2,'Give all calibration steps in order.', 'procedure', '1. Disconnect the sample.'),
        ('sensor',2,'How long must reference gas settle before ZERO?', 'numerical', '60 seconds'),
        ('sensor',3,'Which pin carries the analogue output?', 'heading-table', 'Pin 3'),
        ('sensor',4,'Какова рабочая температура датчика?', 'cross-language', '−10 to +50 °C'),
    ]
    for i, (source, page, query, tag, answer) in enumerate(extras):
        target = f'fixture:{source}:{page}'; text = next(c['text'] for c in corpus if c['id'] == target)
        questions.append(dict(id=f'supplement:{i:02}', group=f'supplement:{i:02}', scope='en', query=query,
                              expected=[target], answers=[dict(text=answer, answer_start=text.index(answer))], tags=[tag,'synthetic'],
                              review='source checked by fixture author; independent review pending'))
    negatives = ['What is the torque of the Kestrel-24 wheel nuts?', 'Which Kestrel-24 fuse is F99?',
                 'What is the Lumen-18 Bluetooth pairing PIN?', 'What is the Lumen-18 battery replacement interval?',
                 'What is the Kestrel-24 hydraulic tank capacity?', 'What is the sensor firmware update password?',
                 'Какой пароль Wi-Fi датчика Lumen-18?', 'Какой объём гидробака Kestrel-24?']
    for i, query in enumerate(negatives):
        questions.append(dict(id=f'negative:{i:02}', group=f'negative:{i:02}', scope='en', query=query, expected=[], answers=[],
                              tags=['no-answer','synthetic'], review='invented device specification absent from complete two-fixture manuals; independent review pending'))
    save(a.output/'corpus.json', corpus); save(a.output/'questions.json', questions)
    save(a.output/'provenance.json', dict(dataset='XQuAD technical-article retrieval adaptation, not official XQuAD scoring',
        revision=a.revision, upstream='https://github.com/google-deepmind/xquad', license='CC-BY-SA-4.0 for XQuAD derivatives; Apache-2.0 for synthetic supplements',
        original_questions=len(reference)//2, corpus_passages=len(corpus), cases=len(questions),
        upstream_files={f'xquad.{lang}.json':sha((a.upstream/f'xquad.{lang}.json').read_bytes()) for lang in ['en','ru']},
        files={name:sha((a.output/name).read_bytes()) for name in ['corpus.json','questions.json']},
        notes=['Translations share question groups, not independent samples.', 'Original paragraphs unchanged; page 0 means unpaginated.',
               'Human annotations are independently supplied by the upstream dataset, not a new reviewer audit of this adaptation.',
               'All 240 paragraphs in each language retained as distractors; technical questions selected by a fixed title list before evaluation.',
               'No answer keys, questions or expected facts enter embedding/index construction.']))
    (a.output/'CC-BY-SA4.0.txt').write_bytes((a.upstream/'CC-BY-SA4.0.txt').read_bytes())
    print(len(corpus),len(questions),'cases;',len(reference)//2,'original independently annotated questions')
if __name__ == '__main__': main()

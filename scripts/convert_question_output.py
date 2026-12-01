"""Convert saved ExamBase pages without executing JavaScript or requesting the network."""
import json
import re
from collections import Counter
from html import escape
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import urljoin

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'output'
BASE = 'https://www.az-104.com'


class Node:
    def __init__(self, tag='', attrs=(), parent=None):
        self.tag, self.attrs, self.parent, self.children = tag, dict(attrs), parent, []

    def find(self, test):
        return [n for c in self.children if isinstance(c, Node)
                for n in ([c] if test(c) else []) + c.find(test)]

    def has(self, cls):
        return cls in self.attrs.get('class', '').split()

    def text(self):
        return ''.join(c.text() if isinstance(c, Node) else c for c in self.children).strip()

    def html(self):
        attrs = ''.join(f' {k}="{escape(urljoin(BASE, v) if k in ("src", "href") else v, quote=True)}"'
                        for k, v in self.attrs.items() if v is not None)
        return f'<{self.tag}{attrs}>' + self.inner() + ('' if self.tag in VOID else f'</{self.tag}>')

    def inner(self):
        return ''.join(c.html() if isinstance(c, Node) else escape(c) for c in self.children)


VOID = {'area', 'base', 'br', 'col', 'embed', 'hr', 'img', 'input', 'link', 'meta', 'param', 'source', 'track', 'wbr'}


class Tree(HTMLParser):
    def __init__(self, html):
        super().__init__(convert_charrefs=True)
        self.root = self.current = Node()
        self.feed(html)

    def handle_starttag(self, tag, attrs):
        n = Node(tag, attrs, self.current)
        self.current.children.append(n)
        if tag not in VOID:
            self.current = n

    def handle_startendtag(self, tag, attrs):
        self.handle_starttag(tag, attrs)
        if tag not in VOID:
            self.handle_endtag(tag)

    def handle_endtag(self, tag):
        n = self.current
        while n.parent:
            if n.tag == tag:
                self.current = n.parent
                break
            n = n.parent

    def handle_data(self, data):
        self.current.children.append(data)


def embedded(html):
    m = re.search(r'\bdata: (\[\{type:"data".*?),\s*form: null', html, re.S)
    if not m:
        return {}
    # Only quote literal object keys and normalize undefined; never eval saved code.
    literal = re.sub(r'"(?:\\.|[^"\\])*"|\bvoid 0\b|\b[A-Za-z_$][\w$]*(?=\s*:)',
                     lambda m: m[0] if m[0].startswith('"') else 'null' if m[0] == 'void 0' else json.dumps(m[0]), m[1])
    return json.loads(literal)[1]['data']['result']


def rich(html):
    return Tree(html or '').root.inner()


def markdown(html):
    def render(n):
        if isinstance(n, str):
            return n
        content = ''.join(render(c) for c in n.children)
        if n.tag == 'img':
            return f'\n![{n.attrs.get("alt") or "Image"}]({urljoin(BASE, n.attrs["src"])})\n'
        if n.tag == 'a':
            return f'[{content}]({urljoin(BASE, n.attrs.get("href", ""))})'
        if n.tag == 'br':
            return '\n\n'
        if n.tag in ('strong', 'b'):
            return f'**{content}**'
        if n.tag in ('em', 'i'):
            return f'*{content}*'
        if n.tag == 'li':
            return '\n- ' + content.strip() + '\n'
        if n.tag == 'table':
            rows = [[render(c).strip().replace('\n', ' ').replace('|', '\\|')
                     for c in row.children if isinstance(c, Node) and c.tag in ('th', 'td')]
                    for row in n.find(lambda x: x.tag == 'tr')]
            rows = [r for r in rows if r]
            if rows:
                width = max(map(len, rows))
                rows = [r + [''] * (width - len(r)) for r in rows]
                rows.insert(1, ['---'] * width)
                return '\n\n' + '\n'.join('| ' + ' | '.join(r) + ' |' for r in rows) + '\n\n'
        if n.tag in ('p', 'div', 'section') or re.fullmatch('h[1-6]', n.tag):
            return '\n\n' + content.strip() + '\n\n'
        return content
    return re.sub(r'\n{3,}', '\n\n', render(Tree(html or '').root)).strip()


def write(name, data):
    (OUT / name).write_text(json.dumps(data, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')


def main():
    questions, scenarios, pages, media = [], {}, [], {}
    overrides = json.loads((ROOT / 'scripts/az104.answer-overrides.json').read_text(encoding='utf-8'))
    types = {'Single Answer': 'single_choice', 'Multiple Answers': 'multiple_choice',
             'Hotspot': 'hotspot', 'Drag and Drop': 'drag_drop', 'Drag & Drop': 'drag_drop'}
    for folder in sorted(OUT.glob('page_*')):
        html = (folder / 'page.html').read_text(encoding='utf-8')
        meta = json.loads((folder / 'metadata.json').read_text(encoding='utf-8'))
        tree, data = Tree(html).root, embedded(html)
        raw = {q['id']: q for q in data.get('items', [])}
        for img in meta.get('downloaded_images', []):
            path = folder / img['local_path']
            media.setdefault(img['url'], {'url': img['url'], 'localPath': path.relative_to(OUT).as_posix(), 'exists': path.is_file()})
        for n in tree.find(lambda n: n.tag == 'details' and (n.has('exambase-series') or n.has('exambase-case-study'))):
            key = n.attrs['id']
            body = n.find(lambda n: n.has('card-body'))[0]
            value = {'key': key, 'kind': 'series' if n.has('exambase-series') else 'case_study',
                     'title': n.find(lambda n: n.tag == 'summary')[0].text(), 'html': body.inner()}
            if key in scenarios:
                assert scenarios[key]['html'] == value['html'], f'Conflicting scenario: {key}'
            scenarios[key] = value
        headers = tree.find(lambda n: n.tag == 'h4' and re.fullmatch(r'Question \d+', n.text()))
        pages.append({'page': meta['page_number'], 'url': meta['url'], 'questionCount': len(headers), 'embeddedDataKind': data.get('kind')})
        for h in headers:
            number = int(h.text().split()[-1])
            card = h.parent
            while not card.has('card'):
                card = card.parent
            stem = card.find(lambda n: n.has('exambase-question__rich-text') and n.has('mb-3'))[0]
            label = card.find(lambda n: n.has('badge'))[0].text()
            assert label in types, label
            options = []
            for li in card.find(lambda n: n.tag == 'li' and n.has('list-group-item')):
                texts = li.find(lambda n: n.has('exambase-question__rich-text'))
                if texts:
                    options.append({'id': li.find(lambda n: n.tag == 'span')[0].text(), 'html': texts[0].inner(), 'isCorrect': None})
            source = raw.get(number)
            explanation, answer_image, answer = None, None, None
            if source:
                assert rich(source['question_text']), number
                by_letter = {c['letter']: c for c in source['choices']}
                assert set(by_letter) == {o['id'] for o in options}, number
                for o in options:
                    o['isCorrect'] = by_letter[o['id']]['is_correct']
                if options:
                    answer = [o['id'] for o in options if o['isCorrect']]
                explanation = rich(source['solution_text']) or None
                answer_image = urljoin(BASE, source['answer_image_url']) if source.get('answer_image_url') else None
            else:
                for panel in card.find(lambda n: n.has('card')):
                    if panel.has('border-info-subtle'):
                        bodies = panel.find(lambda n: n.has('exambase-question__rich-text'))
                        explanation = bodies[0].inner() if bodies else None
                    if panel.has('border-success-subtle'):
                        imgs = panel.find(lambda n: n.tag == 'img')
                        answer_image = urljoin(BASE, imgs[0].attrs['src']) if imgs else None
            links = card.find(lambda n: n.tag == 'a' and n.attrs.get('href', '').startswith(('#series-', '#case-study-')))
            scenario_keys = list(dict.fromkeys(n.attrs['href'][1:] for n in links))
            subtitle = card.find(lambda n: n.has('card-subtitle'))
            topic = subtitle[0].find(lambda n: n.tag == 'span')[0].text() if subtitle else None
            answer_provenance = 'embedded_choices' if answer else None
            # Reviewed against the saved explanation, not an invented source flag.
            if number == 12 and not answer and explanation:
                assert 'Set-AzMarketplaceTerms' in explanation
                selected = [o['id'] for o in options if 'Set-AzMarketplaceTerms' in o['html']]
                assert selected == ['C']
                answer = selected
                answer_provenance = 'reviewed_source_explanation'
                for o in options:
                    o['isCorrect'] = o['id'] in answer
            supplement = overrides.get(str(number))
            if supplement:
                assert not answer, f'Override would replace an existing answer: {number}'
                answer = supplement['optionIds']
                assert set(answer) <= {o['id'] for o in options}, number
                answer_provenance = supplement['provenance']
                for o in options:
                    o['isCorrect'] = o['id'] in answer
            imgs = list(dict.fromkeys(urljoin(BASE, n.attrs['src']) for n in card.find(lambda n: n.tag == 'img')))
            if answer_image and answer_image not in imgs:
                imgs.append(answer_image)
            questions.append({'id': f'AZ104-{number:04}', 'number': number, 'type': types[label], 'language': 'en',
                              'topic': topic, 'stemHtml': stem.inner(), 'options': options, 'correctOptionIds': answer,
                              'explanationHtml': explanation, 'answerImageUrl': answer_image,
                              'answerStatus': 'structured' if answer else 'image_only' if answer_image else 'explanation_only' if explanation else 'missing',
                              'answerProvenance': answer_provenance,
                              'answerSupplement': supplement,
                              'scenarioKeys': scenario_keys, 'imageUrls': imgs,
                              'source': {'url': meta['url'], 'page': meta['page_number'], 'htmlPath': f'{folder.name}/page.html'},
                              'rawSource': source})
    questions.sort(key=lambda q: q['number'])
    assert [q['number'] for q in questions] == list(range(1, 610)), 'Missing/duplicate question numbers'
    for q in questions:
        assert q['stemHtml'] and all(k in scenarios for k in q['scenarioKeys'])
        if q['correctOptionIds'] is not None:
            assert q['correctOptionIds'] and (q['type'] != 'single_choice' or len(q['correctOptionIds']) == 1)
    used_urls = {u for q in questions for u in q['imageUrls']}
    for s in scenarios.values():
        used_urls.update(urljoin(BASE, n.attrs['src']) for n in Tree(s['html']).root.find(lambda n: n.tag == 'img'))
    manifest = [media.get(u, {'url': u, 'localPath': None, 'exists': False}) for u in sorted(used_urls)]
    report = {'totalQuestions': len(questions), 'types': dict(Counter(q['type'] for q in questions)),
              'answers': dict(Counter(q['answerStatus'] for q in questions)), 'scenarios': len(scenarios),
              'images': len(manifest), 'missingLocalImages': [m['url'] for m in manifest if not m['exists']],
              'missingAnswerQuestions': [q['number'] for q in questions if q['answerStatus'] == 'missing'],
              'explanationOnlyQuestions': [q['number'] for q in questions if q['answerStatus'] == 'explanation_only'],
              'answerProvenance': dict(Counter(q['answerProvenance'] or 'answer_image' for q in questions)),
              'needsReviewQuestions': [q['number'] for q in questions if (q['answerSupplement'] or {}).get('needsReview')],
              'imageAnswerQuestions': [q['number'] for q in questions if q['answerStatus'] == 'image_only'], 'pages': pages}
    write('az104.questions.json', {'schemaVersion': 1, 'certificationCode': 'AZ-104', 'questions': questions, 'scenarios': list(scenarios.values())})
    write('az104.media.json', manifest)
    write('az104.analysis.json', report)
    write('az104.answer-audit.json', {
        'scope': 'All 609 questions; explanations and solution images are inspected independently of embedded data.',
        'statusDefinitions': {
            'structured': 'Correct option IDs available; see answerProvenance for their origin.',
            'image_only': 'Answer image available; not encoded for automatic grading.',
            'explanation_only': 'Source explanation available; correct option IDs not yet mapped.',
            'missing': 'Question and choices exist, but no answer key, solution image or explanation was found in the saved question card.'},
        'questions': [{'number': q['number'], 'answerStatus': q['answerStatus'],
                       'answerProvenance': q['answerProvenance'], 'correctOptionIds': q['correctOptionIds'],
                       'answerSupplement': q['answerSupplement'],
                       'hasQuestionImage': bool(q['imageUrls']), 'optionCount': len(q['options']),
                       'explanationHtml': q['explanationHtml'], 'source': q['source']}
                      for q in questions]})
    # Only questions with a machine-readable answer can pass the app's choice validator.
    imported = []
    scenario_positions = Counter()
    for q in questions:
        if q['answerStatus'] != 'structured':
            continue
        assert len(q['scenarioKeys']) <= 1, f"Multiple scenarios: {q['id']}"
        supplement = q['answerSupplement'] or {}
        explanation_text = markdown(q['explanationHtml'])
        if supplement.get('rationale'):
            explanation_text += '\n\nAnswer provenance: ' + q['answerProvenance'] + '.\n\n' + supplement['rationale']
        if supplement.get('reviewNote'):
            explanation_text += '\n\nReview note: ' + supplement['reviewNote']
        if supplement.get('references'):
            explanation_text += '\n\n' + '\n'.join(f'- [Reference {i+1}]({url})' for i, url in enumerate(supplement['references']))
        scenario_key = q['scenarioKeys'][0] if q['scenarioKeys'] else None
        position = None
        if scenario_key:
            position = scenario_positions[scenario_key]
            scenario_positions[scenario_key] += 1
        imported.append({'externalId': q['id'], 'type': q['type'], 'language': 'en',
                         'scenarioKey': scenario_key, 'position': position,
                         'content': {'stem': {'format': 'markdown', 'text': markdown(q['stemHtml'])},
                                     'explanation': {'format': 'markdown', 'text': explanation_text.strip()},
                                     'interaction': {'options': [{'id': o['id'], 'content': {'format': 'markdown', 'text': markdown(o['html'])}} for o in q['options']]},
                                     'answer': {'optionIds': q['correctOptionIds']}},
                         'source': {**q['source'], 'name': 'ExamBase AZ-104', 'uri': q['source']['url'],
                                    'answerProvenance': q['answerProvenance'], 'answerSupplement': q['answerSupplement']},
                         'tags': ([q['topic']] if q['topic'] else []) + (['needs_answer_review'] if supplement.get('needsReview') else []), 'mediaIds': []})
    import_scenarios = [{'key': key, 'title': value['title'], 'kind': value['kind'],
                         'content': {'stem': {'format': 'markdown', 'text': markdown(value['html'])}},
                         'mediaIds': []}
                        for key, value in scenarios.items()
                        if key in scenario_positions]
    write('az104.import.json', {'schemaVersion': 1, 'certificationId': 'SELECT_CERTIFICATION',
                                'sourceName': 'ExamBase AZ-104 saved pages',
                                'scenarios': import_scenarios, 'questions': imported})
    print(json.dumps({k: v for k, v in report.items() if k not in ('pages', 'missingAnswerQuestions', 'imageAnswerQuestions', 'missingLocalImages', 'explanationOnlyQuestions')}, indent=2))
    print(f'Importable choice questions: {len(imported)}; missing local images: {len(report["missingLocalImages"])}')


if __name__ == '__main__':
    main()

import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import vm from 'node:vm';
import ts from 'typescript';
const require = createRequire(import.meta.url);
const code = ts.transpileModule(readFileSync(new URL('./learner/LearnerApp.tsx', import.meta.url), 'utf8'), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX },
}).outputText;
function module(fetch = async () => ({ ok: true, json: async () => ({}) }), reactOverride) {
  const exports = {};
  vm.runInNewContext(code, { exports, fetch, localStorage: { getItem: () => 'learner-secret' }, require(name) {
    if (name === 'react' && reactOverride) return reactOverride;
    if (name === '../lib/markdown') return { markdownText: x => typeof x === 'string' ? x : x?.text ?? '' };
    if (name === '../components/MarkdownPreview') return { default: 'markdown' };
    if (name === '../lib/api') return { mediaUrl: id => '/media/' + id };
    if (name === './QuestionNoteEditor') return { default: 'question-note' };
    if (name.endsWith('.css')) return {};
    return require(name);
  } });
  return exports;
}
function mount(type, interaction, initial = {}) {
  let value = initial, nodes = [];
  const { AnswerInput } = module();
  const question = { type, content: { interaction } };
  function render(disabled = false) {
    nodes = [];
    function walk(node) {
      if (Array.isArray(node)) return node.forEach(walk);
      if (!node || typeof node !== 'object') return;
      nodes.push(node); walk(node.props?.children);
    }
    walk(AnswerInput({ question, value, disabled, onChange: next => { value = next; render(); } }));
  }
  render();
  return { get value() { return JSON.parse(JSON.stringify(value)); }, nodes: type => nodes.filter(n => n.type === type), render };
}
const item = id => ({ id, content: id });
test('image self-assessment requires reveal and accepts both correct and wrong', () => {
  const { AnswerInput, answerReady } = module();
  const question = { type: 'hotspot', selfAssessment: true, answerImageUrl: '/answer.png', selfAssessmentSolution: 'Explanation', content: {} };
  let value = {};
  const render = disabled => AnswerInput({ question, value, disabled, onChange: next => { value = next; } });
  const nodes = (root, type) => {
    if (Array.isArray(root)) return root.flatMap(n => nodes(n, type));
    if (!root || typeof root !== 'object') return [];
    return [...(root.type === type ? [root] : []), ...nodes(root.props?.children, type)];
  };
  assert.equal(nodes(render(false), 'img').length, 0);
  value = { revealed: true };
  assert.equal(nodes(render(false), 'img').length, 0);
  assert.equal(answerReady(question, value), false);
  nodes(render(false), 'input')[1].props.onChange();
  assert.equal(value.selfCorrect, false);
  assert.equal(answerReady(question, value), true);
  assert.equal(render(true).props.disabled, true);
  nodes(render(false), 'input')[0].props.onChange();
  assert.equal(value.selfCorrect, true);
  assert.equal(answerReady(question, { selfCorrect: true }), false);
});
test('choice answers stay editable until server submission, with no client grading', () => {
  const { answerReady } = module();
  assert.equal(answerReady({ type: 'multiple_choice', content: {} }, { optionIds: [] }), false);
  assert.equal(answerReady({ type: 'yes_no', content: { interaction: { statements: [item('s')] } } }, { values: { s: false } }), true);
  const app = mount('multiple_choice', { options: [item('a'), item('b')] });
  app.nodes('input')[0].props.onChange(); app.nodes('input')[1].props.onChange();
  assert.deepEqual(app.value, { optionIds: ['a', 'b'] });
  app.nodes('input')[0].props.onChange(); assert.deepEqual(app.value, { optionIds: ['b'] });
  app.render(true); assert.equal(app.nodes('fieldset')[0].props.disabled, true);
  const single = mount('single_choice', { options: [item('a'), item('b')] });
  single.nodes('input')[0].props.onChange(); single.nodes('input')[1].props.onChange();
  assert.deepEqual(single.value, { optionIds: ['b'] });
});

// Render complete learner screens to catch regressions in the learning navigation.
function screen(overrides = {}) {
  const React = require('react');
  const { renderToStaticMarkup } = require('react-dom/server');
  const cert = { id: 'cert', code: 'AZ-104', name: 'Azure Administrator', provider: 'Microsoft', version: '2026' };
  const defaults = {
    0: 'token', 2: [cert], 3: '', 6: { answeredQuestions: 2, totalQuestions: 100, accuracy: 50, reviewCount: 1 },
    7: { items: [], total: 0 }, 11: [], 12: null, 13: null, 14: {}, 20: 'practice', 21: [], 22: false,
    ...overrides,
  };
  let cursor = 0;
  const mod = module(undefined, {
    ...React,
    useEffect() {},
    useRef: value => ({ current: value }),
    useState: initial => { const index = cursor++; return [Object.hasOwn(defaults, index) ? defaults[index] : initial, () => {}]; },
  });
  return renderToStaticMarkup(React.createElement(mod.default));
}
test('home prioritizes certificate selection instead of dumping questions and session history', () => {
  const html = screen();
  assert.match(html, /Hôm nay bạn muốn học gì/);
  assert.match(html, /AZ-104/);
  assert.match(html, /Vào học/);
  assert.doesNotMatch(html, /Nhóm 50 câu|review-list|session-list/);
});
test('practice screen exposes numbered decks with learning progress', () => {
  const questions = Array.from({ length: 609 }, (_, n) => ({ id: String(n), status: n === 0 ? 'CORRECT' : 'NEW', gradable: n < 401 }));
  const html = screen({ 3: 'cert', 7: { items: questions.slice(0, 50), total: 609 }, 21: questions });
  assert.match(html, /Chọn đề luyện tập/);
  assert.match(html, /609 câu hỏi trong ngân hàng/);
  assert.match(html, /Đề 1/); assert.match(html, /Đề 13/);
  assert.match(html, /1\/50 câu đã luyện/);
  assert.doesNotMatch(html, /type="number"|review-list|session-list/);
});
test('does not resume a legacy session whose question order no longer matches its deck', () => {
  const questions = Array.from({ length: 100 }, (_, n) => ({ id: `q${n + 1}`, status: 'NEW', gradable: true }));
  const stale = { id: 'stale', certificationId: 'cert', mode: 'PRACTICE', status: 'PAUSED', currentIndex: 2,
    questionIds: questions.filter((_, n) => n % 2 === 0).slice(0, 50).map(q => q.id) };
  const html = screen({ 3: 'cert', 7: { items: questions.slice(0, 50), total: 100 }, 11: [stale], 21: questions });
  assert.doesNotMatch(html, /Bạn có bài đang làm dở/);
  assert.doesNotMatch(html, /Tiếp tục bài học/);
});
test('study keeps question map in sidebar and provides previous, next and readable feedback', () => {
  const question = { id: 'q2', externalId: 'AZ-002', type: 'single_choice', gradable: true, content: { stem: 'Choose a service', interaction: { options: [item('Azure'), item('AWS')] } } };
  const html = screen({ 3: 'cert', 12: { id: 'session', certificationId: 'cert', status: 'ACTIVE', mode: 'PRACTICE', currentIndex: 1, total: 3, questionIds: ['q1', 'q2', 'q3'], history: [{ questionId: 'q2', correct: false, durationMs: 1000, feedback: { answer: { optionIds: ['Azure'] }, status: 'WRONG', explanation: 'Use Azure.' } }] }, 13: question, 14: { optionIds: ['AWS'] } });
  assert.match(html, /<aside class="study-sidebar">/);
  assert.match(html, /aria-label="Chọn câu hỏi"/);
  assert.match(html, /Câu trước/); assert.match(html, /Câu tiếp/);
  assert.match(html, /Đáp án đúng/); assert.match(html, /Azure/);
  assert.doesNotMatch(html, /optionIds|"WRONG"|<pre>/);
});
test('completed sessions show results without question navigation, including early completion', () => {
  for (const mode of ['PRACTICE', 'REVIEW', 'MOCK']) {
    const session = { id: 'session', certificationId: 'cert', status: 'COMPLETED', mode, currentIndex: 0, total: 3, correctCount: 1, questionIds: ['q1', 'q2', 'q3'], history: [{ questionId: 'q1', correct: true }] };
    const html = screen({ 12: session });
    assert.match(html, /Bạn đã trả lời đúng 1\/3 câu/);
    assert.match(html, /2 câu chưa trả lời/);
    assert.match(html, /Chọn đề tiếp theo/);
    assert.doesNotMatch(html, /exam-layout|Câu tiếp|Câu trước|Chọn câu hỏi|Đang tải câu hỏi/);
  }
});

test('results list only wrong answers for practice and mock, with read-only details', () => {
  for (const mode of ['PRACTICE', 'MOCK']) {
    const html = screen({ 12: { id: 'done', status: 'COMPLETED', mode, total: 3, correctCount: 1,
      questionIds: ['q1', 'q2', 'q3'], history: [{ questionId: 'q1', correct: true }, { questionId: 'q2', correct: false }] } });
    assert.match(html, /Câu trả lời sai \(1\)/);
    assert.match(html, /Câu 2/);
    assert.match(html, /không thể chỉnh sửa đáp án/);
    assert.doesNotMatch(html, /Câu tiếp|Câu trước|Nộp đáp án/);
  }
  const React = require('react');
  const { renderToStaticMarkup } = require('react-dom/server');
  const { WrongAnswerDetails } = module();
  const html = renderToStaticMarkup(React.createElement(WrongAnswerDetails, {
    sessionId: 'done',
    question: { id: 'q2', type: 'single_choice', content: { stem: 'Review this question', interaction: { options: [item('a'), item('b')] } } },
    history: { answer: { optionIds: ['b'] }, feedback: { answer: { optionIds: ['a'] }, explanation: 'Explanation from submission' } },
  }));
  assert.match(html, /fieldset disabled=""/);
  assert.match(html, /Đáp án của bạn/);
  assert.match(html, /Đáp án đúng/);
  assert.match(html, /Explanation from submission/);
  assert.match(html, /<question-note sessionId="done" questionId="q2"/);
  assert.doesNotMatch(html, /<button|Nộp đáp án/);
});

test('finish confirmation makes the study screen inert until the user decides', () => {
  const session = { id: 'session', status: 'ACTIVE', mode: 'PRACTICE', currentIndex: 0, total: 3, questionIds: ['q1', 'q2', 'q3'], history: [] };
  const html = screen({ 12: session, 23: true });
  assert.match(html, /study-content" inert=""/);
  assert.match(html, /role="dialog"/);
  assert.match(html, /Tiếp tục làm bài/);
  assert.match(html, /Kết thúc &amp; xem kết quả/);
  assert.doesNotMatch(screen({ 12: session }), /role="dialog"|inert=""/);
});

test('image questions expose an enabled check action above the question and no broken hotspot', () => {
  const question = { id: 'q1', externalId: 'AZ104-0051', type: 'hotspot', gradable: true, selfAssessment: true, content: { stem: 'Image question', interaction: {} } };
  const session = { id: 'session', certificationId: 'cert', status: 'ACTIVE', mode: 'PRACTICE', currentIndex: 0, total: 2, questionIds: ['q1', 'q2'], history: [] };
  const html = screen({ 3: 'cert', 12: session, 13: question, 14: {} });
  assert.match(html, /<button>Kiểm tra đáp án<\/button>/);
  assert.ok(html.indexOf('class="exam-actions"') < html.indexOf('class="question-stem"'));
  assert.equal((html.match(/class="exam-actions"/g) ?? []).length, 1);
  assert.doesNotMatch(html, /media\/undefined|Xóa điểm đã chọn|alt="Hotspot"/);
  const missing = mount('hotspot', {});
  assert.equal(missing.nodes('img').length, 0);
  assert.equal(missing.nodes('button').length, 0);
});

test('boolean and slot controls submit canonical typed answers', () => {
  for (const type of ['yes_no', 'true_false']) {
    const app = mount(type, { statements: [item('s')] });
    app.nodes('select')[0].props.onChange({ target: { value: 'false' } });
    assert.deepEqual(app.value, { values: { s: false } });
  }
  const dropdown = mount('dropdown', { slots: [{ id: 's', options: [item('a')] }] });
  dropdown.nodes('select')[0].props.onChange({ target: { value: 'a' } });
  assert.deepEqual(dropdown.value, { selections: { s: 'a' } });
  const blank = mount('fill_blank', { blanks: [{ id: 's' }] });
  blank.nodes('input')[0].props.onChange({ target: { value: 'Azure' } });
  assert.deepEqual(blank.value, { values: { s: 'Azure' } });
});

test('review groups wrong questions by their original deck across catalog pages', () => {
  const questions = Array.from({ length: 101 }, (_, n) => ({ id: String(n), externalId: `AZ104-${String(n + 1).padStart(4, '0')}`, status: [0, 50, 100].includes(n) ? 'WRONG' : 'CORRECT', gradable: true, stem: 'Review question', wrongCount: 1, correctStreak: 0 }));
  const html = screen({ 3: 'cert', 8: true, 20: 'review', 21: questions });
  assert.match(html, /Ôn câu sai theo mã đề/);
  for (const id of ['AZ104-0001', 'AZ104-0051', 'AZ104-0101']) assert.ok(html.includes(id));
  assert.doesNotMatch(html, /AZ104-0002/);
  assert.equal((html.match(/Ôn đề này/g) ?? []).length, 3);
});

test('self assessment appears above the stem without redundant result text', () => {
  const question = { id: 'q1', type: 'hotspot', gradable: true, selfAssessment: true, answerImageUrl: '/answer.png', selfAssessmentSolution: 'Image explanation', content: { stem: 'Question stem' } };
  const answer = { revealed: true, selfCorrect: false };
  const session = { id: 'session', certificationId: 'cert', status: 'ACTIVE', mode: 'PRACTICE', currentIndex: 0, total: 1, questionIds: ['q1'], history: [{ questionId: 'q1', correct: false, answer, feedback: { explanation: 'Image explanation' } }] };
  const html = screen({ 3: 'cert', 12: session, 13: question, 14: answer });
  assert.ok(html.indexOf('name="self-assessment"') < html.indexOf('class="question-stem"'));
  assert.doesNotMatch(html, /instant-result|Chưa chính xác|<h3>Đáp án đúng/);
  assert.equal((html.match(/Tôi sai/g) ?? []).length, 1);
  assert.match(html, /src="\/answer.png"/);
  assert.equal((html.match(/Image explanation/g) ?? []).length, 1);
  assert.match(html, /Lời giải/);
  const historical = screen({ 3: 'cert', 12: session, 13: { ...question, selfAssessmentSolution: undefined }, 14: {} });
  assert.match(historical, /Image explanation/);
  assert.match(historical, /src="\/answer.png"/);
  assert.doesNotMatch(historical, /instant-result|Chưa chính xác/);
});

test('practice single choice has no check button and marks correct and wrong questions', () => {
  const question = { id: 'q3', type: 'single_choice', gradable: true, content: { stem: 'Choose', interaction: { options: [item('a'), item('b')] } } };
  const session = { id: 'session', certificationId: 'cert', status: 'ACTIVE', mode: 'PRACTICE', currentIndex: 2, total: 3, questionIds: ['q1', 'q2', 'q3'], history: [{ questionId: 'q1', correct: true }, { questionId: 'q2', correct: false }] };
  const html = screen({ 3: 'cert', 12: session, 13: question, 14: {} });
  assert.doesNotMatch(html, /Kiểm tra đáp án|Xác nhận lựa chọn/);
  assert.match(html, /class=" correct">1<\/button>/);
  assert.match(html, /class=" wrong">2<\/button>/);
  const multi = screen({ 3: 'cert', 12: session, 13: { ...question, type: 'multiple_choice' }, 14: {} });
  assert.match(multi, /Xác nhận lựa chọn/);
  assert.doesNotMatch(multi, /Kiểm tra đáp án/);
});
test('ordering, matching, reusable drag placements and hotspot produce structured answers', () => {
  const order = mount('ordering', { items: [item('a'), item('b')] });
  order.nodes('button')[1].props.onClick(); assert.deepEqual(order.value, { orderedIds: ['b', 'a'] });
  const match = mount('matching', { leftItems: [item('a')], rightItems: [item('x')] });
  match.nodes('select')[0].props.onChange({ target: { selectedOptions: [{ value: 'x' }] } });
  assert.deepEqual(match.value, { pairs: [{ leftId: 'a', rightId: 'x' }] });
  const drag = mount('drag_drop', { items: [item('a')], targets: [item('x'), item('y')], allowReuse: true });
  drag.nodes('select')[0].props.onChange({ target: { selectedOptions: [{ value: 'x' }, { value: 'y' }] } });
  assert.deepEqual(drag.value, { placements: [{ itemId: 'a', targetId: 'x' }, { itemId: 'a', targetId: 'y' }] });
  const hotspot = mount('hotspot', { mediaVersionId: 'image' });
  hotspot.nodes('div')[0].props.onClick({ clientX: 60, clientY: 70, currentTarget: { getBoundingClientRect: () => ({ left: 10, top: 20, width: 100, height: 200 }) } });
  assert.deepEqual(hotspot.value, { points: [{ x: 0.5, y: 0.25 }] });
  hotspot.nodes('button')[0].props.onClick(); assert.deepEqual(hotspot.value, { points: [] });
});
test('learning API sends learner token and preserves retry payload', async () => {
  const calls = [];
  const { learningApi } = module(async (...args) => { calls.push(args); return { ok: true, json: async () => ({ id: 'session' }) }; });
  const payload = { requestKey: 'stable-key', answer: { values: { s: false } } };
  await learningApi('/sessions/id/answers', payload); await learningApi('/sessions/id/answers', payload);
  assert.equal(calls[0][1].headers.Authorization, 'Bearer learner-secret');
  assert.equal(calls[0][1].body, calls[1][1].body);
  await assert.rejects(module(async () => ({ ok: false, json: async () => ({ message: 'Session changed' }) })).learningApi('/sessions/id'), /Session changed/);
});

test('notes unlock only after a recorded practice answer, never in mock', () => {
  const question = { id: 'q1', type: 'single_choice', gradable: true, content: { stem: 'Question', interaction: { options: [item('a')] } } };
  const session = { id: 'session', certificationId: 'cert', status: 'ACTIVE', mode: 'PRACTICE', currentIndex: 0, total: 1, questionIds: ['q1'], history: [] };
  assert.doesNotMatch(screen({12: session, 13: question, 14: {optionIds: ['a']}}), /<question-note/);
  session.history = [{questionId: 'q1', correct: true, durationMs: 1}];
  assert.match(screen({12: session, 13: question}), /<question-note/);
  session.mode = 'MOCK';
  assert.doesNotMatch(screen({12: session, 13: question}), /<question-note/);
});

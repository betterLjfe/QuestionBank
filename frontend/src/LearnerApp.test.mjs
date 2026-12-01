import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import vm from 'node:vm';
import ts from 'typescript';

const require = createRequire(import.meta.url);
const code = ts.transpileModule(readFileSync(new URL('./LearnerApp.tsx', import.meta.url), 'utf8'), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX },
}).outputText;
const choiceQuestion = (id, type = 'multiple_choice') => ({ id, type, content: {
  stem: 'Question', interaction: { options: ['a', 'b', 'c'].map(id => ({ id, content: id })) },
  answer: { optionIds: type === 'multiple_choice' ? ['a', 'b'] : ['a'] },
  explanation: '![Secret answer](media://answer)',
} });

// Exercise the component event handlers and rendered tree with deterministic hook state.
function mount(exam) {
  const state = [[], { code: 'AZ' }, exam, exam, 0, {}, {}, 2, false, ''];
  let cursor = 0;
  const exports = {};
  vm.runInNewContext(code, { exports, require(name) {
    if (name === 'react') return {
      useEffect() {},
      useState() { const i = cursor++; return [state[i], value => { state[i] = typeof value === 'function' ? value(state[i]) : value; }]; },
    };
    if (name === './lib/markdown') return { markdownText: value => typeof value === 'string' ? value : value?.text ?? '' };
    if (name === './components/MarkdownPreview') return { default: 'markdown' };
    if (name.startsWith('./')) return {};
    return require(name);
  } });
  let nodes;
  function render() {
    cursor = 0; nodes = [];
    function walk(node) {
      if (Array.isArray(node)) return node.forEach(walk);
      if (!node || typeof node !== 'object') return;
      nodes.push(node); walk(node.props?.children);
    }
    walk(exports.default());
  }
  render();
  return {
    find: predicate => nodes.find(predicate),
    choices: () => nodes.filter(n => n.type === 'button' && n.props.className?.startsWith('choice ')),
    click(node) { assert.ok(node); assert.ok(!node.props.disabled); node.props.onClick(); render(); },
    button: text => nodes.find(n => n.type === 'button' && n.props.children === text),
    revealed: () => nodes.some(n => n.type === 'markdown' && n.props.value.includes('Secret answer')),
    state,
  };
}

test('multiple selections remain editable and private until explicit submission', () => {
  const app = mount([choiceQuestion('1')]);
  assert.equal(app.revealed(), false);
  assert.equal(app.button('Kiểm tra đáp án').props.disabled, true);
  app.click(app.choices()[0]);
  app.click(app.choices()[1]);
  assert.deepEqual(Array.from(app.state[5]['1']), ['a', 'b']);
  app.click(app.choices()[0]);
  assert.deepEqual(Array.from(app.state[5]['1']), ['b']);
  assert.equal(app.revealed(), false);
  app.click(app.choices()[0]);
  app.click(app.button('Kiểm tra đáp án'));
  assert.equal(app.revealed(), true);
  assert.ok(app.choices().every(n => n.props.disabled));
  assert.ok(app.find(n => n.props?.className === 'instant-result ok'));
  app.click(app.button('Xem kết quả'));
  app.click(app.button('Thi lại đề này'));
  assert.equal(app.revealed(), false);
  assert.equal(app.choices()[0].props['aria-checked'], false);
});

test('single choice grades immediately without a check button and remains graded on return', () => {
  const app = mount([choiceQuestion('1', 'single_choice'), choiceQuestion('2')]);
  assert.equal(app.revealed(), false);
  assert.equal(app.button('Kiểm tra đáp án'), undefined);
  app.click(app.choices()[0]);
  assert.equal(app.revealed(), true);
  assert.ok(app.find(n => n.props?.className === 'instant-result ok'));
  assert.ok(app.choices().every(n => n.props.disabled));
  app.click(app.button('Tiếp theo →'));
  app.click(app.choices()[1]);
  assert.equal(app.revealed(), false);
  assert.equal(app.choices()[1].props.role, 'checkbox');
  assert.equal(app.button('Xem kết quả').props.disabled, true);
  app.click(app.button('← Trước'));
  assert.equal(app.choices()[0].props['aria-pressed'], true);
  assert.equal(app.revealed(), true);
  app.click(app.button('Tiếp theo →'));
  assert.equal(app.choices()[1].props['aria-checked'], true);
  assert.equal(app.revealed(), false);
});

test('one correct answer grades immediately even when tagged multiple_choice', () => {
  const question = choiceQuestion('1');
  question.content.answer.optionIds = ['a'];
  const app = mount([question]);
  assert.equal(app.button('Kiểm tra đáp án'), undefined);
  app.click(app.choices()[1]);
  assert.ok(app.find(n => n.props?.className === 'instant-result bad'));
  assert.equal(app.revealed(), true);
});

test('image explanation is hidden until reveal and is never scored as correct', () => {
  const app = mount([{ id: 'image', type: 'hotspot', content: { stem: 'Image task', explanation: '![Secret answer](media://answer)' } }]);
  assert.equal(app.revealed(), false);
  app.click(app.button('Hiện đáp án'));
  assert.equal(app.revealed(), true);
  assert.ok(app.find(n => n.props?.className === 'instant-result neutral'));
  assert.equal(app.find(n => n.props?.className === 'instant-result ok'), undefined);
});

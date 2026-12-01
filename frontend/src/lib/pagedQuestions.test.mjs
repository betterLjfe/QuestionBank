import { test } from 'node:test';
import assert from 'node:assert/strict';
import { loadQuestionPages } from './pagedQuestions.ts';

test('loads all 609 questions including the last partial page', async () => {
  const source = Array.from({ length: 609 }, (_, i) => ({ id: String(i + 1) }));
  const requested = [];
  const result = await loadQuestionPages(async page => {
    requested.push(page);
    return { items: source.slice((page - 1) * 100, page * 100), total: 609, pageSize: 100 };
  });
  assert.deepEqual(result, source);
  assert.deepEqual(requested, [1, 2, 3, 4, 5, 6, 7]);
});

test('does not present partial results when a subsequent page fails', async () => {
  await assert.rejects(loadQuestionPages(async page => {
    if (page > 1) throw new Error('Network failed');
    return { items: [{ id: '1' }], total: 2, pageSize: 1 };
  }), /Network failed/);
});

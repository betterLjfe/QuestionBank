import assert from 'node:assert/strict';
import { test } from 'node:test';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import ReactMarkdown from 'react-markdown';
import { markdownUrl } from './markdownUrl.ts';

test('renders uploaded media and external images through the Markdown pipeline', () => {
  const ids = ['8520669a-79b0-4df1-a509-01a769f760d6', 'c987770d-9c63-4928-91d6-f6c0d567214e'];
  const text = '![Answer](https://www.az-104.com/media/question_images/imported/AZ-104/0003700001.jpg)\n\n'
    + ids.map(id => `![Image](media://${id})`).join('\n\n');
  const html = renderToStaticMarkup(createElement(ReactMarkdown, { urlTransform: markdownUrl, children: text }));
  for (const id of ids) assert.ok(html.includes(`src="/api/v1/media/${id}/content"`));
  assert.ok(html.includes('src="https://www.az-104.com/'));
});

test('keeps unsafe protocols and malformed media references blocked', () => {
  for (const url of ['javascript:alert(1)', 'data:text/html,test', 'media://../../private', 'media://invalid']) {
    assert.equal(markdownUrl(url, 'src'), '');
  }
  assert.equal(markdownUrl('media://8520669a-79b0-4df1-a509-01a769f760d6', 'href'), '');
  assert.equal(markdownUrl('https://example.com/image.jpg', 'src'), 'https://example.com/image.jpg');
});

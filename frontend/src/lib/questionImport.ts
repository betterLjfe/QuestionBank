type ObjectValue = Record<string, unknown>;
const object = (value: unknown): ObjectValue => {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error('Bản ghi JSON phải là object.');
  return value as ObjectValue;
};
const array = (value: unknown): unknown[] => {
  if (!Array.isArray(value)) throw new Error('Danh sách câu hỏi hoặc scenario không hợp lệ.');
  return value;
};

// Parse in a detached document; never insert source HTML into the application DOM.
export function htmlToMarkdown(value: unknown): string {
  const doc = new DOMParser().parseFromString(String(value ?? ''), 'text/html');
  const render = (node: Node): string => {
    if (node.nodeType === 3) return node.textContent ?? '';
    if (!(node instanceof Element)) return '';
    const tag = node.tagName.toLowerCase();
    if (['script', 'style', 'iframe', 'object'].includes(tag)) return '';
    const content = Array.from(node.childNodes).map(render).join('');
    const safeUrl = (attribute: string) => {
      const url = node.getAttribute(attribute) ?? '';
      return /^https?:\/\//i.test(url) ? url.replace(/\s/g, '%20').replace(/\(/g, '%28').replace(/\)/g, '%29') : '';
    };
    if (tag === 'img') return safeUrl('src') ? `\n\n![Image](${safeUrl('src')})\n\n` : '';
    if (tag === 'a') return safeUrl('href') ? `[${content}](${safeUrl('href')})` : content;
    if (tag === 'br') return '\n\n';
    if (tag === 'b' || tag === 'strong') return `**${content}**`;
    if (tag === 'i' || tag === 'em') return `*${content}*`;
    if (tag === 'li') return `\n- ${content.trim()}\n`;
    if (tag === 'table') {
      const rows = Array.from(node.querySelectorAll('tr')).map(row =>
        Array.from(row.children).map(cell => Array.from(cell.childNodes).map(render).join('').trim().replace(/\n/g, ' ').replace(/\|/g, '\\|')),
      ).filter(row => row.length);
      if (!rows.length) return '';
      const width = Math.max(...rows.map(row => row.length));
      rows.forEach(row => { while (row.length < width) row.push(''); });
      rows.splice(1, 0, Array<string>(width).fill('---'));
      return '\n\n' + rows.map(row => `| ${row.join(' | ')} |`).join('\n') + '\n\n';
    }
    return /^(p|div|section|h[1-6])$/.test(tag) ? `\n\n${content.trim()}\n\n` : content;
  };
  return Array.from(doc.body.childNodes).map(render).join('').replace(/\n{3,}/g, '\n\n').trim();
}

export function prepareQuestionImport(input: unknown): { document: ObjectValue; notice: string } {
  const document = object(input);
  if (!('certificationCode' in document)) return { document, notice: '' };
  if (document.schemaVersion !== 1) throw new Error('Bộ dữ liệu đầy đủ phải có schemaVersion bằng 1.');
  const scenarios = new Map(array(document.scenarios ?? []).map(value => {
    const scenario = object(value);
    return [String(scenario.key), scenario];
  }));
  let imageCount = 0;
  const positions = new Map<string, number>();
  const questions = array(document.questions).map(value => {
    const q = object(value);
    const keys = array(q.scenarioKeys ?? []);
    if (keys.length > 1) throw new Error(`Multiple scenarios: ${String(q.id)}`);
    const scenarioKey = keys.length ? String(keys[0]) : undefined;
    const position = scenarioKey ? positions.get(scenarioKey) ?? 0 : undefined;
    if (scenarioKey) positions.set(scenarioKey, position! + 1);
    if (typeof q.stemHtml !== 'string' || !q.id) throw new Error('Bộ dữ liệu đầy đủ cần id và stemHtml cho từng câu.');
    array(q.scenarioKeys ?? []).forEach(key => {
      const scenario = scenarios.get(String(key));
      if (!scenario) throw new Error(`Không tìm thấy scenario: ${String(key)}`);
    });
    const supplement = q.answerSupplement ? object(q.answerSupplement) : {};
    const options = array(q.options ?? []).map(value => {
      const option = object(value);
      return { id: option.id, content: { format: 'markdown', text: htmlToMarkdown(option.html) } };
    });
    if (q.answerStatus === 'image_only') imageCount++;
    const explanation = [htmlToMarkdown(q.explanationHtml),
      supplement.rationale ? `Answer provenance: ${String(q.answerProvenance)}.\n\n${String(supplement.rationale)}` : '',
      supplement.reviewNote ? `Review note: ${String(supplement.reviewNote)}` : '',
      ...(Array.isArray(supplement.references) ? supplement.references.map((url, i) => `[Reference ${i + 1}](${String(url)})`) : []),
      q.answerImageUrl ? `![Answer](${String(q.answerImageUrl)})` : '',
    ].filter(Boolean).join('\n\n');
    return {
      externalId: q.id, type: q.type, language: q.language ?? 'en',
      scenarioKey, position,
      content: {
        stem: { format: 'markdown', text: htmlToMarkdown(q.stemHtml) },
        explanation: { format: 'markdown', text: explanation },
        interaction: { options }, answer: { optionIds: q.correctOptionIds ?? [] },
      },
      source: { ...(q.source ? object(q.source) : {}), name: `ExamBase ${String(document.certificationCode)}`,
        answerProvenance: q.answerProvenance, answerSupplement: q.answerSupplement, answerImageUrl: q.answerImageUrl },
      tags: [...(q.topic ? [q.topic] : []), ...(supplement.needsReview ? ['needs_answer_review'] : [])],
      mediaIds: [],
    };
  });
  return {
    document: { schemaVersion: 1, questions, scenarios: [...scenarios.values()].map(s => ({
      key: s.key, title: s.title, kind: s.kind,
      content: { stem: { format: 'markdown', text: htmlToMarkdown(s.html) } }, mediaIds: [],
    })) },
    notice: `Đã chuyển ${questions.length} câu từ bộ dữ liệu đầy đủ sang định dạng import. ${imageCount} câu đáp án bằng ảnh cần cấu hình tương tác/media trước khi import; các câu này vẫn xuất hiện trong báo cáo validation.`,
  };
}

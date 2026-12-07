import { useState } from 'react';
import { api, mediaUrl } from '../lib/api';
import { markdownText } from '../lib/markdown';
import MarkdownPreview from './MarkdownPreview';

type Entry = { id: string; content?: { text?: string }; capacity?: number };
type Region = { x: number; y: number; width: number; height: number };
export type ImportRow = {
  externalId?: string; type: string; mediaIds?: string[];
  content: {
    stem?: { text?: string } | string; explanation?: { text?: string } | string;
    interaction?: { options?: Entry[]; items?: Entry[]; targets?: Entry[]; mediaVersionId?: string; allowReuse?: boolean };
    answer?: { optionIds?: string[]; regions?: Region[]; placements?: { itemId: string; targetId: string }[] };
  };
  [key: string]: unknown;
};
export type EditableImportItem = { id: string; data: ImportRow; status: string; issues: { message?: string; jsonPath?: string }[] };

export default function ImportQuestionEditor({ item, onClose, onSave }: {
  item: EditableImportItem; onClose: () => void; onSave: (row: ImportRow) => Promise<EditableImportItem>;
}) {
  const [row, setRow] = useState<ImportRow>(() => structuredClone(item.data));
  const [issues, setIssues] = useState(item.issues);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  const [dirty, setDirty] = useState(false);
  const [advancedDraft, setAdvancedDraft] = useState<string | null>(null);
  const [start, setStart] = useState<{ x: number; y: number } | null>(null);
  const interaction = row.content.interaction ?? {};
  const answer = row.content.answer ?? {};
  const localImages = [...new Set([...(row.mediaIds ?? []),
  ...Array.from((markdownText(row.content.stem) + '\n' + markdownText(row.content.explanation)).matchAll(/media:\/\/([0-9a-f-]{36})/gi), match => match[1]),
  ])];
  const chooseHotspotImage = (id: string) => {
    if (id === interaction.mediaVersionId) return;
    if ((answer.regions?.length ?? 0) > 0 && !window.confirm('Đổi ảnh sẽ xóa các vùng đáp án đã khoanh. Tiếp tục?')) return;
    update({
      ...row, mediaIds: [...new Set([...(row.mediaIds ?? []), ...(id ? [id] : [])])],
      content: { ...row.content, interaction: { ...interaction, mediaVersionId: id }, answer: { ...answer, regions: [] } }
    });
  };
  const update = (next: ImportRow) => { setRow(next); setDirty(true); setMessage(''); };
  const setInteraction = (next: typeof interaction) => update({ ...row, content: { ...row.content, interaction: next } });
  const setAnswer = (next: typeof answer) => update({ ...row, content: { ...row.content, answer: next } });
  const setText = (field: 'stem' | 'explanation', text: string) => update({ ...row, content: { ...row.content, [field]: { format: 'markdown', text } } });
  const close = () => { if ((!dirty && advancedDraft === null) || window.confirm('Đóng và bỏ các thay đổi chưa lưu?')) onClose(); };
  const upload = async (file: File, target: 'stem' | 'explanation' | 'hotspot') => {
    setBusy(true); setMessage('');
    try {
      const form = new FormData(); form.append('file', file);
      const result = await api('/media', { method: 'POST', body: form });
      const id = String(result.data.id);
      const next = structuredClone(row);
      next.mediaIds = [...new Set([...(next.mediaIds ?? []), id])];
      if (target === 'hotspot') {
        next.content.interaction = { ...interaction, mediaVersionId: id };
        next.content.answer = { ...answer, regions: [] };
      } else next.content[target] = { text: markdownText(next.content[target]) + `\n\n![Image](media://${id})` };
      update(next);
    } catch (error) { setMessage((error as Error).message); }
    finally { setBusy(false); }
  };
  const uploadInput = (target: 'stem' | 'explanation' | 'hotspot') => <input type="file" accept="image/*" disabled={busy}
    onChange={event => { const file = event.target.files?.[0]; if (file) void upload(file, target); event.target.value = ''; }} />;
  const entries = (field: 'options' | 'items' | 'targets') => {
    const values = interaction[field] ?? [];
    return <div>
      {values.map((entry, i) => <div className="repair-entry" key={`${field}-${i}`}>
        <label>ID<input value={entry.id} onChange={e => setInteraction({ ...interaction, [field]: values.map((v, j) => j === i ? { ...v, id: e.target.value } : v) })} /></label>
        <label>Nội dung<input value={markdownText(entry.content)} onChange={e => setInteraction({ ...interaction, [field]: values.map((v, j) => j === i ? { ...v, content: { text: e.target.value } } : v) })} /></label>
        {field === 'targets' && <label>Số mục tối đa<input type="number" min="1" value={entry.capacity ?? 1} onChange={e => setInteraction({ ...interaction, targets: values.map((v, j) => j === i ? { ...v, capacity: Number(e.target.value) } : v) })} /></label>}
        {field === 'options' && <label><input type={row.type === 'single_choice' ? 'radio' : 'checkbox'} name="repair-answer" checked={(answer.optionIds ?? []).includes(entry.id)}
          onChange={e => setAnswer({ ...answer, optionIds: row.type === 'single_choice' ? [entry.id] : e.target.checked ? [...(answer.optionIds ?? []), entry.id] : (answer.optionIds ?? []).filter(id => id !== entry.id) })} /> Đúng</label>}
        <button type="button" className="secondary" onClick={() => setInteraction({ ...interaction, [field]: values.filter((_, j) => i !== j) })}>Xóa</button>
      </div>)}
      <button type="button" className="secondary" onClick={() => setInteraction({ ...interaction, [field]: [...values, { id: `${field}-${crypto.randomUUID().slice(0, 8)}`, content: { text: '' }, ...(field === 'targets' ? { capacity: 1 } : {}) }] })}>Thêm {field === 'options' ? 'lựa chọn' : field === 'items' ? 'mục kéo' : 'vùng thả'}</button>
    </div>;
  };
  return <div className="repair-overlay"><section className="repair-dialog" role="dialog" aria-modal="true" aria-labelledby="repair-title">
    <header className="import-section-heading"><h2 id="repair-title">Sửa câu {row.externalId || 'chưa có ID'}</h2><button disabled={busy} onClick={close}>Đóng</button></header>
    <p>Lưu tại batch để tiếp tục sửa sau. Chỉ câu hợp lệ mới được import vào ngân hàng câu hỏi.</p>
    {message && <p role="status" className="notice">{message}</p>}
    {issues.length > 0 && <details open={!dirty}><summary>{dirty ? 'Kết quả lần lưu trước — bấm Lưu và kiểm tra lại để cập nhật' : 'Các lỗi cần xử lý'}</summary><ul>{issues.map((issue, i) => <li key={i}>{issue.jsonPath}: {issue.message}</li>)}</ul></details>}
    <fieldset disabled={busy}>
      <label>Loại câu hỏi<select value={row.type} onChange={e => update({ ...row, type: e.target.value })}>
        {['single_choice', 'multiple_choice', 'hotspot', 'drag_drop', 'yes_no', 'true_false', 'matching', 'ordering', 'dropdown', 'fill_blank'].map(type => <option key={type}>{type}</option>)}
      </select></label>
      <label>Nội dung câu hỏi<textarea rows={8} value={markdownText(row.content.stem)} onChange={e => setText('stem', e.target.value)} /></label>
      <label>Thêm ảnh câu hỏi{uploadInput('stem')}</label>
      <MarkdownPreview value={markdownText(row.content.stem)} />
      <label>Giải thích / ảnh đáp án<textarea rows={5} value={markdownText(row.content.explanation)} onChange={e => setText('explanation', e.target.value)} /></label>
      <label>Thêm ảnh minh họa lời giải{uploadInput('explanation')}</label>
      {row.type === 'hotspot' && <p>Ảnh ở phần lời giải chỉ dùng để xem đáp án. Ảnh này không tự tạo vùng chọn đúng cho bài tập hotspot.</p>}
      <MarkdownPreview value={markdownText(row.content.explanation)} />
      {['single_choice', 'multiple_choice'].includes(row.type) && <section><h3>Lựa chọn và đáp án đúng</h3>{entries('options')}</section>}
      {row.type === 'hotspot' && <section><h3>Ảnh tương tác và vùng đáp án</h3>
        <p>Hotspot hiện dùng để bấm vào một vị trí trên ảnh. Nếu đề yêu cầu chọn dropdown hoặc Yes/No, cần cấu hình dạng câu hỏi tương ứng; không khoanh vùng tùy ý để bỏ lỗi.</p>
        <ol>
          <li>{interaction.mediaVersionId ? 'Đã chọn ảnh tương tác.' : 'Chưa chọn ảnh tương tác: chọn một ảnh đã upload bên dưới hoặc tải ảnh đề mới.'}</li>
          <li>{answer.regions?.length ? `Đã khoanh ${answer.regions.length} vùng đáp án đúng.` : 'Chưa có vùng đáp án: kéo chuột trên ảnh tương tác để khoanh vùng đúng.'}</li>
          <li>{dirty ? 'Có thay đổi chưa lưu. Bấm “Lưu và kiểm tra lại”.' : 'Sau khi chỉnh ảnh và vùng đáp án, bấm “Lưu và kiểm tra lại”.'}</li>
        </ol>
        {localImages.length > 0 && <div><h4>Chọn ảnh đã upload — không cần tải lại</h4><div className="repair-image-choices">
          {localImages.map((id, index) => <button type="button" key={id} className="secondary" aria-pressed={interaction.mediaVersionId === id} onClick={() => chooseHotspotImage(id)}>
            <img src={mediaUrl(id)} alt={`Ảnh đã upload ${index + 1}`} />
            <span>{interaction.mediaVersionId === id ? 'Đang dùng làm ảnh tương tác' : `Dùng ảnh ${index + 1} làm ảnh tương tác`}</span>
          </button>)}
        </div></div>}
        <label>Hoặc tải ảnh đề mới để khoanh vùng{uploadInput('hotspot')}</label>
        {interaction.mediaVersionId && <div className="repair-hotspot" onPointerDown={e => {
          if ((e.target as HTMLElement).tagName === 'BUTTON') return;
          const r = e.currentTarget.getBoundingClientRect(); e.currentTarget.setPointerCapture(e.pointerId);
          setStart({ x: (e.clientX - r.left) / r.width, y: (e.clientY - r.top) / r.height });
        }} onPointerCancel={() => setStart(null)} onPointerUp={e => {
          if (!start) return;
          const r = e.currentTarget.getBoundingClientRect();
          const x = Math.max(0, Math.min(1, (e.clientX - r.left) / r.width));
          const y = Math.max(0, Math.min(1, (e.clientY - r.top) / r.height));
          const region = { x: Math.min(start.x, x), y: Math.min(start.y, y), width: Math.abs(x - start.x), height: Math.abs(y - start.y) };
          if (region.width > 0.002 && region.height > 0.002) setAnswer({ ...answer, regions: [...(answer.regions ?? []), region] });
          setStart(null);
        }}>
          <img draggable={false} src={mediaUrl(interaction.mediaVersionId)} alt="Ảnh để khoanh vùng đáp án" />
          {(answer.regions ?? []).map((r, i) => <span key={i} className="repair-region" style={{ left: `${r.x * 100}%`, top: `${r.y * 100}%`, width: `${r.width * 100}%`, height: `${r.height * 100}%` }}>{i + 1}</span>)}
        </div>}
        {(answer.regions ?? []).map((r, i) => <div key={i}>Vùng {i + 1}: {Object.values(r).map(v => v.toFixed(3)).join(', ')} <button type="button" onClick={() => setAnswer({ ...answer, regions: answer.regions?.filter((_, j) => j !== i) })}>Xóa vùng</button></div>)}
      </section>}
      {row.type === 'drag_drop' && <section><h3>Các mục kéo</h3>{entries('items')}<h3>Các vùng thả</h3>{entries('targets')}
        <label><input type="checkbox" checked={interaction.allowReuse ?? false} onChange={e => setInteraction({ ...interaction, allowReuse: e.target.checked })} /> Cho phép dùng lại mục kéo</label>
        <h3>Cặp đáp án đúng</h3>
        {(answer.placements ?? []).map((p, i) => <div className="repair-entry" key={i}>
          <select aria-label="Mục kéo" value={p.itemId} onChange={e => setAnswer({ ...answer, placements: answer.placements?.map((v, j) => i === j ? { ...v, itemId: e.target.value } : v) })}><option value="">Chọn mục kéo</option>{interaction.items?.map(v => <option key={v.id} value={v.id}>{v.id}: {markdownText(v.content)}</option>)}</select>
          <select aria-label="Vùng thả" value={p.targetId} onChange={e => setAnswer({ ...answer, placements: answer.placements?.map((v, j) => i === j ? { ...v, targetId: e.target.value } : v) })}><option value="">Chọn vùng thả</option>{interaction.targets?.map(v => <option key={v.id} value={v.id}>{v.id}: {markdownText(v.content)}</option>)}</select>
          <button type="button" onClick={() => setAnswer({ ...answer, placements: answer.placements?.filter((_, j) => j !== i) })}>Xóa cặp</button>
        </div>)}
        <button type="button" onClick={() => setAnswer({ ...answer, placements: [...(answer.placements ?? []), { itemId: '', targetId: '' }] })}>Thêm cặp đáp án</button>
      </section>}
      <details><summary>Chỉnh JSON nâng cao (các dạng câu hỏi khác)</summary>
        <textarea rows={12} value={advancedDraft ?? JSON.stringify(row, null, 2)} onChange={e => setAdvancedDraft(e.target.value)} />
        <button type="button" disabled={advancedDraft === null} onClick={() => {
          try {
            const next = JSON.parse(advancedDraft ?? '');
            if (!next || typeof next.type !== 'string' || !next.content || typeof next.content !== 'object'
              || Array.isArray(next.content)) throw new Error('Cần type và content hợp lệ.');
            for (const field of ['options', 'items', 'targets']) {
              const values = next.content.interaction?.[field];
              if (values != null && (!Array.isArray(values) || values.some((v: Entry) => !v || typeof v.id !== 'string'))) throw new Error(`${field} cần là danh sách có id.`);
            }
            for (const field of ['optionIds', 'regions', 'placements']) {
              const values = next.content.answer?.[field];
              if (values != null && !Array.isArray(values)) throw new Error(`${field} cần là danh sách.`);
            }
            update(next); setAdvancedDraft(null);
          } catch (error) { setMessage('JSON chưa hợp lệ: ' + (error as Error).message); }
        }}>Áp dụng JSON vào form</button>
        <button type="button" disabled={advancedDraft === null} onClick={() => setAdvancedDraft(null)}>Bỏ thay đổi JSON</button>
      </details>
    </fieldset>
    <footer><button disabled={busy || advancedDraft !== null} onClick={async () => {
      setBusy(true); setMessage('');
      try { const result = await onSave(row); setIssues(result.issues); setDirty(false); setMessage(result.status === 'valid' ? 'Đã lưu. Câu hợp lệ và sẵn sàng import.' : 'Đã lưu phần chỉnh sửa. Hãy xử lý các lỗi còn lại phía trên.'); }
      catch (error) { setMessage((error as Error).message); } finally { setBusy(false); }
    }}>{busy ? 'Đang lưu…' : 'Lưu và kiểm tra lại'}</button><button className="secondary" disabled={busy} onClick={close}>Đóng</button></footer>
  </section></div>;
}

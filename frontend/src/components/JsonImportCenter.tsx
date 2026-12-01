import { t } from '../lib/i18n';
import { useEffect, useState, type DragEvent } from 'react';
import { api } from '../lib/api';
import { prepareQuestionImport } from '../lib/questionImport';
import ImportQuestionEditor, { type EditableImportItem } from './ImportQuestionEditor';
import type { Certification } from '../types';
import './import-center-layout.css';
import './json-import-center.css';

type ImportIssue = { code?: string; jsonPath?: string; message?: string; severity?: string };
type ImportItem = {
  id: string;
  recordType: string;
  rowIndex: number;
  externalKey?: string;
  status: string;
  issues: ImportIssue[];
};
type ImportBatch = {
  id: string;
  sourceName: string;
  status: string;
  totalCount: number;
  validCount: number;
  invalidCount: number;
  duplicateCount: number;
  importedCount: number;
};
type BatchDetails = { batch: ImportBatch; items: ImportItem[]; page: number; pageSize: number; totalItems: number };

type Props = {
  certifications: Certification[];
};

const EMPTY_JSON = `{
  "schemaVersion": 1,
  "certificationId": "SELECT_CERTIFICATION",
  "scenarios": [],
  "questions": []
}`;

export default function JsonImportCenter({ certifications }: Props) {
  const [certificationId, setCertificationId] = useState(certifications[0]?.id ?? '');
  const [jsonText, setJsonText] = useState(EMPTY_JSON);
  const [fileName, setFileName] = useState('pasted-json');
  const [details, setDetails] = useState<BatchDetails | null>(null);
  const [history, setHistory] = useState<ImportBatch[]>([]);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  const [dragging, setDragging] = useState(false);
  const [editing, setEditing] = useState<EditableImportItem | null>(null);
  const openItem = async (itemId: string) => {
    if (!details) return;
    setBusy(true);
    try { setEditing((await api(`/imports/${details.batch.id}/items/${itemId}`)).data); }
    catch (error) { setMessage((error as Error).message); }
    finally { setBusy(false); }
  };

  useEffect(() => {
    if (!certificationId && certifications[0]) setCertificationId(certifications[0].id);
  }, [certificationId, certifications]);

  const loadHistory = async () => {
    const result = await api('/imports?page=1&pageSize=50');
    setHistory(result.data.items);
  };

  useEffect(() => {
    loadHistory().catch(error => setMessage((error as Error).message));
  }, []);

  const readFile = async (file: File) => {
    if (!file.name.toLowerCase().endsWith('.json')) {
      setMessage('Chỉ nhận file .json trong luồng import này.');
      return;
    }
    if (file.size > 25_000_000) {
      setMessage('File JSON tối đa 25 MB.');
      return;
    }
    try {
      setFileName(file.name);
      setJsonText(await file.text());
      setMessage('');
    } catch (error) {
      setMessage(`Không đọc được file JSON: ${(error as Error).message}`);
    }
  };

  const preview = async () => {
    if (!certificationId) {
      setMessage('Chọn certification trước khi preview.');
      return;
    }
    let document: Record<string, unknown>;
    let conversionNotice = '';
    try {
      const prepared = prepareQuestionImport(JSON.parse(jsonText));
      document = prepared.document;
      conversionNotice = prepared.notice;
    } catch (error) {
      setMessage(error instanceof SyntaxError ? 'Nội dung không phải JSON hợp lệ.' : (error as Error).message);
      return;
    }
    setBusy(true);
    setMessage('');
    try {
      const result = await api('/imports/preview', {
        method: 'POST',
        body: JSON.stringify({ ...document, certificationId, sourceName: fileName }),
      });
      setDetails(result.data);
      setMessage(conversionNotice);
      await loadHistory();
    } catch (error) {
      setMessage((error as Error).message);
    } finally {
      setBusy(false);
    }
  };

  const loadBatch = async (id: string, page = 1) => {
    setBusy(true);
    try {
      const result = await api(`/imports/${id}?page=${page}&pageSize=100`);
      setDetails(result.data);
      setMessage('');
    } catch (error) {
      setMessage((error as Error).message);
    } finally {
      setBusy(false);
    }
  };

  const commit = async (includeInvalid = false) => {
    if (!details) return;
    setBusy(true);
    try {
      const result = await api(`/imports/${details.batch.id}/commit?includeInvalid=${includeInvalid}`, { method: 'POST' });
      setDetails(result.data);
      await loadHistory();
      setMessage(`Đã import ${result.data.batch.importedCount} câu hỏi dưới dạng Draft. Câu thiếu ảnh/đáp án giữ lỗi để sửa sau; bản ghi trùng hoặc sai cấu trúc vẫn nằm trong báo cáo.`);
    } catch (error) {
      setMessage((error as Error).message);
    } finally {
      setBusy(false);
    }
  };

  const removeBatch = async () => {
    if (!details || !window.confirm('Xóa các câu hỏi và scenario do batch này tạo? Dữ liệu ngoài batch sẽ được giữ nguyên.')) return;
    setBusy(true);
    try {
      await api(`/imports/${details.batch.id}`, { method: 'DELETE' });
      await loadBatch(details.batch.id);
      await loadHistory();
      setMessage('Đã xóa dữ liệu do batch tạo; lịch sử import được giữ lại.');
    } catch (error) {
      setMessage((error as Error).message);
    } finally {
      setBusy(false);
    }
  };

  const receiveDrop = (event: DragEvent<HTMLDivElement>) => {
    event.preventDefault();
    setDragging(false);
    const file = event.dataTransfer.files[0];
    if (file) void readFile(file);
  };

  return (
    <section className="import-center">
      <div className="import-toolbar">
        <div>
          <p className="eyebrow">JSON · SCHEMA VERSION 1</p>
          <h2>Import Center</h2>
          <p>Preview và kiểm tra từng bản ghi trước khi thêm vào question bank. Import luôn tạo câu hỏi ở trạng thái Draft.</p>
        </div>
      </div>

      {message && <p className="notice" role="status">{message}</p>}

      <div className="import-grid">
        <section className="panel">
          <h3>1. Chọn dữ liệu JSON</h3>
          <p>Nhận JSON import v1 hoặc file az104.questions.json đầy đủ. Câu đáp án bằng ảnh cần cấu hình tương tác trước khi import.</p>
          <label className="import-label" htmlFor="import-certification">Certification</label>
          <select
            id="import-certification"
            value={certificationId}
            onChange={event => setCertificationId(event.target.value)}
          >
            <option value="">Chọn certification</option>
            {certifications.map(item => (
              <option key={item.id} value={item.id}>{item.name} · {item.code} · v{item.version}</option>
            ))}
          </select>

          <div
            className={`import-dropzone${dragging ? ' is-dragging' : ''}`}
            onDragOver={event => { event.preventDefault(); setDragging(true); }}
            onDragLeave={() => setDragging(false)}
            onDrop={receiveDrop}
          >
            <strong>Kéo thả file .json vào đây</strong>
            <span>hoặc chọn file từ máy</span>
            <input
              type="file"
              accept=".json,application/json"
              onChange={event => {
                const file = event.target.files?.[0];
                if (file) void readFile(file);
                event.currentTarget.value = '';
              }}
            />
            <small>{fileName}</small>
          </div>

          <label className="import-label" htmlFor="import-json-text">Hoặc paste JSON</label>
          <textarea
            id="import-json-text"
            className="import-json-editor"
            value={jsonText}
            spellCheck={false}
            onChange={event => { setJsonText(event.target.value); setFileName('pasted-json'); }}
          />
          <div className="import-actions">
            <button disabled={busy || !certificationId} onClick={() => void preview()}>
              {busy ? 'Đang xử lý…' : 'Preview và validate'}
            </button>
            <a href="/api/v1/imports/schema">JSON Schema</a>
            <a href="/api/v1/imports/template">Template</a>
            <a href="/api/v1/imports/sample">Sample dataset</a>
          </div>
          <small>Certification đã chọn sẽ được dùng cho batch. JSON chỉ tham chiếu media đã upload bằng media ID; import ZIP sẽ được bổ sung riêng.</small>
        </section>

        <section className="panel import-history">
          <div className="import-section-heading">
            <h3>Import history</h3>
            <button className="secondary" disabled={busy} onClick={() => void loadHistory()}>{t('refresh')}</button>
          </div>
          {history.length === 0 ? <p className="import-empty">Chưa có batch import.</p> : (
            <div className="import-history-list">
              {history.map(batch => (
                <button
                  type="button"
                  className={`import-history-item${details?.batch.id === batch.id ? ' selected' : ''}`}
                  key={batch.id}
                  onClick={() => void loadBatch(batch.id)}
                >
                  <strong>{batch.sourceName}</strong>
                  <span>{batch.status} · {batch.importedCount} questions imported · {batch.totalCount} rows</span>
                </button>
              ))}
            </div>
          )}
        </section>
      </div>

      {details && (
        <section className="panel import-preview">
          <div className="import-section-heading">
            <div>
              <h3>2. Preview: {details.batch.sourceName}</h3>
              <small>Batch {details.batch.id} · {details.batch.status}</small>
            </div>
            <div className="import-actions">
              <a href={`/api/v1/imports/${details.batch.id}/errors.csv`}>Tải báo cáo lỗi CSV</a>
              {['PREVIEWED', 'PARTIAL'].includes(details.batch.status) && (
                <button disabled={busy || (details.batch.validCount + details.batch.invalidCount === 0)} onClick={() => void commit(true)}>
                  Import cả câu lỗi dưới dạng Draft
                </button>
              )}
              {['PREVIEWED', 'PARTIAL'].includes(details.batch.status) && (
                <button disabled={busy || details.batch.validCount === 0} onClick={() => void commit()}>
                  Import {details.batch.validCount} bản ghi hợp lệ
                </button>
              )}
              {details.batch.status !== 'DELETED' && (
                <button className="danger" disabled={busy} onClick={() => void removeBatch()}>Xóa dữ liệu batch</button>
              )}
            </div>
          </div>
          <div className="import-counts">
            <span>Tổng: <b>{details.batch.totalCount}</b></span>
            <span>Hợp lệ: <b>{details.batch.validCount}</b></span>
            <span>Lỗi: <b>{details.batch.invalidCount}</b></span>
            <span>Trùng: <b>{details.batch.duplicateCount}</b></span>
            <span>Đã import: <b>{details.batch.importedCount}</b></span>
          </div>
          <div className="import-table-wrap">
            <table className="import-table">
              <thead>
                <tr><th>Loại</th><th>Dòng</th><th>ID / Key</th><th>Trạng thái</th><th>Validation</th><th>Chỉnh sửa</th></tr>
              </thead>
              <tbody>
                {details.items.map(item => (
                  <tr key={item.id}>
                    <td>{item.recordType}</td>
                    <td>{item.rowIndex}</td>
                    <td>{item.externalKey || '—'}</td>
                    <td><span className={`import-status status-${item.status}`}>{item.status}</span></td>
                    <td>
                      {item.issues?.length
                        ? item.issues.map((issue, index) => (
                          <div className="import-issue" key={`${issue.code}-${index}`}>
                            <b>{issue.jsonPath || issue.code}</b>: {issue.message}
                          </div>
                        ))
                        : '—'}
                    </td>
                    <td>{item.recordType === 'question' && item.status !== 'imported' && ['PREVIEWED', 'PARTIAL'].includes(details.batch.status)
                      && <button className="secondary" disabled={busy} onClick={() => void openItem(item.id)}>Xem / sửa câu</button>}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {details.totalItems > details.items.length && (
            <div className="import-pagination">
              <button
                className="secondary"
                disabled={busy || details.page <= 1}
                onClick={() => void loadBatch(details.batch.id, details.page - 1)}
              >
                Trang trước
              </button>
              <small>
                Trang {details.page} · đang hiển thị {details.items.length}/{details.totalItems} bản ghi.
                Báo cáo CSV chứa toàn bộ lỗi.
              </small>
              <button
                className="secondary"
                disabled={busy || details.page * details.pageSize >= details.totalItems}
                onClick={() => void loadBatch(details.batch.id, details.page + 1)}
              >
                Trang sau
              </button>
            </div>
          )}
        </section>
      )}
      {editing && details && <ImportQuestionEditor key={editing.id} item={editing} onClose={() => setEditing(null)} onSave={async row => {
        const result = await api(`/imports/${details.batch.id}/items/${editing.id}`, { method: 'PUT', body: JSON.stringify(row) });
        await loadBatch(details.batch.id, details.page);
        await loadHistory();
        return result.data;
      }} />}
    </section>
  );
}

import { useEffect, useRef, useState } from 'react';
import ZoomableImage from '../components/ZoomableImage';
import NoteImagePicker from './NoteImagePicker';
import MarkdownPreview from '../components/MarkdownPreview';
import type { Media } from '../types';

type Note = { noteText: string; lockVersion: number; images: { id: string }[] };
export default function QuestionNoteEditor({ sessionId, questionId }: { sessionId: string; questionId: string }) {
  const [note, setNote] = useState<Note | null>(null);
  const [text, setText] = useState('');
  const [images, setImages] = useState<Media[]>([]);
  const [editing, setEditing] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [urls, setUrls] = useState<Record<string, string>>({});
  const files = useRef(new Map<string, File>());
  const resources = useRef(new Set<string>());
  const lifetime = useRef<AbortController | null>(null);
  const path = `/api/v1/learning/sessions/${sessionId}/questions/${questionId}/note`;
  const headers = () => ({ Authorization: `Bearer ${localStorage.getItem('learner-token') ?? ''}` });
  async function request(url: string, init?: RequestInit) {
    const response = await fetch(url, { ...init, headers: headers(), cache: 'no-store' });
    if (!response.ok) { const data = await response.json(); throw new Error(data.message ?? 'Không thể lưu ghi chú.'); }
    return response;
  }
  async function load(signal?: AbortSignal) {
    signal ??= lifetime.current?.signal;
    const value: Note = await (await request(path, { signal })).json();
    const next: Record<string, string> = {};
    // Revoke every URL on unmount, including URLs created while a request was in flight.
    for (const image of value.images) {
      const blob = await (await request(`/api/v1/learning/note-images/${image.id}/content`, { signal })).blob();
      if (signal?.aborted) return;
      const url = URL.createObjectURL(blob); resources.current.add(url); next[image.id] = url;
    }
    if (signal?.aborted) return;
    setNote(value); setText(value.noteText); setImages(value.images.map(i => ({ ...i, displayName: 'Ảnh ghi chú' }))); setUrls(next);
  }
  useEffect(() => {
    const controller = new AbortController(); lifetime.current = controller;
    void load(controller.signal).catch(e => { if (!controller.signal.aborted) setError(e.message); });
    return () => { controller.abort(); resources.current.forEach(URL.revokeObjectURL); resources.current.clear(); };
  }, [path]);
  useEffect(() => {
    if (!editing) return;
    const unload = (event: BeforeUnloadEvent) => { event.preventDefault(); event.returnValue = ''; };
    const navigate = (event: MouseEvent) => {
      const target = event.target as HTMLElement;
      if (target.closest('.question-note, .note-image-dialog')) return;
      if (busy && target.closest('button, a')) { event.preventDefault(); event.stopPropagation(); return; }
      if (target.closest('button, a') && !window.confirm('Ghi chú chưa lưu. Rời đi và bỏ thay đổi?')) { event.preventDefault(); event.stopPropagation(); }
    };
    window.addEventListener('beforeunload', unload); document.addEventListener('click', navigate, true);
    return () => { window.removeEventListener('beforeunload', unload); document.removeEventListener('click', navigate, true); };
  }, [editing, busy]);
  const cancel = () => {
    setText(note!.noteText); setImages(note!.images.map(i => ({ ...i, displayName: 'Ảnh ghi chú' })));
    files.current.clear(); setEditing(false); setError('');
  };
  const save = async () => {
    if ([...files.current.entries()].filter(([id]) => images.some(i => i.id === id)).reduce((sum, [, file]) => sum + file.size, 0) > 10 * 1024 * 1024) { setError('Tổng ảnh mới mỗi lần lưu không quá 10 MB.'); return; }
    setBusy(true); setError('');
    try {
      const body = new FormData(); body.set('text', text); body.set('version', String(note!.lockVersion));
      for (const image of images) { const file = files.current.get(image.id); if (file) body.append('files', file); else body.append('keep', image.id); }
      const value: Note = await (await request(path, { method: 'PUT', body, signal: lifetime.current?.signal })).json();
      setNote(value); files.current.clear(); setEditing(false);
      await load();
    } catch (e) { setError((e as Error).message); } finally { setBusy(false); }
  };
  return <section className="question-note">
    <div className="section-heading"><h3>Ghi chú của tôi</h3>{note && !editing && <button className="secondary" disabled={busy} onClick={() => setEditing(true)}>Edit</button>}</div>
    <small>Chỉ bạn xem được · Tối đa 20.000 ký tự và 5 ảnh (5 MB/ảnh)</small>
    {error && <p role="alert">{error}</p>}
    {!note && !error && <p role="status">Đang tải ghi chú…</p>}
    {!note && error && <button onClick={() => { setError(''); void load().catch(e => setError(e.message)); }}>Thử lại</button>}
    {note && (editing ? <>
      <p className="note-help">Dán nội dung Markdown để giữ tiêu đề, chữ đậm, danh sách, bảng và khối code. Nếu nội dung sao chép bị mất định dạng, hãy yêu cầu ChatGPT trả về Markdown trong một khối code rồi sao chép nội dung khối đó.</p>
      <label>Nội dung ghi chú<textarea value={text} maxLength={20000} disabled={busy} onChange={e => setText(e.target.value)} /></label>
      <section className="note-preview" aria-label="Xem trước ghi chú"><h4>Xem trước</h4>{text ? <MarkdownPreview value={text} renderImage={(src, alt) => <ZoomableImage src={src} alt={alt} />} /> : <p>Chưa có nội dung.</p>}</section>
      <NoteImagePicker images={images} uploading={busy} imageUrl={id => urls[id] ?? ''} onChange={setImages} onUpload={async file => {
        if (images.length >= 5 || file.size > 5 * 1024 * 1024) { setError('Tối đa 5 ảnh, mỗi ảnh không quá 5 MB.'); return null; }
        const id = crypto.randomUUID(), url = URL.createObjectURL(file); resources.current.add(url); files.current.set(id, file); setUrls(old => ({ ...old, [id]: url }));
        return { id, displayName: file.name };
      }} />
      <div className="note-actions"><button disabled={busy} onClick={() => void save()}>{busy ? 'Đang lưu…' : 'Lưu'}</button><button className="secondary" disabled={busy} onClick={cancel}>Hủy</button><button className="secondary" disabled={busy} onClick={() => { setText(''); setImages([]); }}>Xóa nội dung</button></div>
    </> : <><div className="note-preview">{note.noteText ? <MarkdownPreview value={note.noteText} renderImage={(src, alt) => <ZoomableImage src={src} alt={alt} />} /> : !note.images.length && <p>Chưa có ghi chú. Bấm Edit để thêm chữ hoặc ảnh.</p>}</div><div className="image-strip">{note.images.map(i => <ZoomableImage key={i.id} src={urls[i.id]} alt="Ảnh ghi chú cá nhân" />)}</div></>)}
  </section>;
}

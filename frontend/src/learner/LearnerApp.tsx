import { useEffect, useRef, useState } from 'react';
import MarkdownPreview from '../components/MarkdownPreview';
import { markdownText } from '../lib/markdown';
import { mediaUrl } from '../lib/api';
import type { Certification } from '../types';
import './learner.css';
import QuestionNoteEditor from './QuestionNoteEditor';

type Data = Record<string, any>;
export async function learningApi(path: string, body?: Data, method = 'POST') {
  const response = await fetch('/api/v1/learning' + path, {
    method: body ? method : 'GET', headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${localStorage.getItem('learner-token') ?? ''}` },
    ...(body ? { body: JSON.stringify(body) } : {}),
  });
  const data = await response.json();
  if (!response.ok) throw new Error(data.message ?? 'Không thể kết nối máy chủ.');
  return data;
}
const uid = () => crypto.randomUUID();
const md = (value: any) => <MarkdownPreview value={markdownText(value)} />;
const modeName: Record<string, string> = { PRACTICE: 'Luyện tập', REVIEW: 'Ôn câu sai', MOCK: 'Thi thử' };
const statusName: Record<string, string> = { NEW: 'Chưa làm', CORRECT: 'Đã trả lời đúng', WRONG: 'Cần ôn lại', REVIEWING: 'Đang củng cố', MASTERED: 'Đã thành thạo', ACTIVE: 'Đang làm', PAUSED: 'Tạm dừng', COMPLETED: 'Hoàn thành' };

export function answerReady(question: Data | null, answer: Data): boolean {
  if (!question) return false;
  if (question.selfAssessment) return answer.revealed === true && typeof answer.selfCorrect === 'boolean';
  const i = question.content.interaction ?? {};
  switch (question.type) {
    case 'single_choice': case 'multiple_choice': return (answer.optionIds?.length ?? 0) > 0;
    case 'yes_no': case 'true_false': return (i.statements ?? []).every((s: Data) => typeof answer.values?.[s.id] === 'boolean');
    case 'dropdown': return (i.slots ?? []).every((s: Data) => !!answer.selections?.[s.id]);
    case 'fill_blank': return (i.blanks ?? []).every((s: Data) => !!answer.values?.[s.id]?.trim());
    case 'ordering': return (answer.orderedIds?.length ?? 0) > 0;
    case 'matching': return (i.leftItems ?? []).every((s: Data) => answer.pairs?.some((p: Data) => p.leftId === s.id));
    case 'drag_drop': return (answer.placements?.length ?? 0) > 0;
    case 'hotspot': return (answer.points?.length ?? 0) > 0;
    default: return false;
  }
}

function AnswerSolution({ question, answer }: { question: Data; answer: Data }) {
  const i = question.content.interaction ?? {};
  const text = (items: Data[] | undefined, id: string) => md(items?.find(x => x.id === id)?.content ?? id);
  if (answer.optionIds) return <div className="solution-list">{answer.optionIds.map((id: string) => <div key={id}>✓ {text(i.options, id)}</div>)}</div>;
  if (answer.orderedIds) return <ol>{answer.orderedIds.map((id: string) => <li key={id}>{text(i.items, id)}</li>)}</ol>;
  if (answer.pairs || answer.placements) return <div className="solution-list">{(answer.pairs ?? answer.placements).map((p: Data, n: number) => <div key={n}>{text(i.leftItems ?? i.items, p.leftId ?? p.itemId)}<span>→</span>{text(i.rightItems ?? i.targets, p.rightId ?? p.targetId)}</div>)}</div>;
  if (answer.regions) return <div className="hotspot-canvas solution-image"><img alt="Các vùng đáp án đúng" src={mediaUrl(i.mediaVersionId)} />{answer.regions.map((r: Data, n: number) => <div className="solution-region" key={n} style={{ left: `${r.x * 100}%`, top: `${r.y * 100}%`, width: `${r.width * 100}%`, height: `${r.height * 100}%` }}>{n + 1}</div>)}</div>;
  const values = answer.values ?? answer.selections ?? answer.acceptedValues ?? {};
  return <dl className="solution-list">{Object.entries(values).map(([id, value]) => <div key={id}><dt>{text(i.statements ?? i.slots ?? i.blanks, id)}</dt><dd>{typeof value === 'boolean' ? (question.type === 'yes_no' ? value ? 'Yes' : 'No' : value ? 'True' : 'False') : Array.isArray(value) ? value.join(' / ') : text(i.slots?.find((s: Data) => s.id === id)?.options, String(value))}</dd></div>)}</dl>;
}

export function AnswerInput({ question, value, onChange, disabled }: { question: Data; value: Data; onChange: (v: Data) => void; disabled: boolean }) {
  if (question.selfAssessment) return <fieldset disabled={disabled} className="answer-input">
    {value.revealed && <>
      <p>Tự đánh giá:</p>
      <div className="self-assessment-options" role="radiogroup" aria-label="Tự đánh giá">{[true, false].map(correct => <label className={`self-assessment-option ${correct ? 'correct' : 'wrong'} ${value.selfCorrect === correct ? 'chosen' : ''}`} key={String(correct)}><input type="radio" name="self-assessment" checked={value.selfCorrect === correct} onChange={() => onChange({ revealed: true, selfCorrect: correct })} /><span>{correct ? 'Tôi đúng' : 'Tôi sai'}</span></label>)}</div>
    </>}
  </fieldset>;
  const i = question.content.interaction ?? {};
  const select = (field: string, id: string, v: any) => onChange({ ...value, [field]: { ...value[field], [id]: v } });
  const options = (items: Data[]) => items.map(x => <option key={x.id} value={x.id}>{markdownText(x.content) || x.id}</option>);
  let controls;
  switch (question.type) {
    case 'single_choice': case 'multiple_choice':
      controls = <div className="choice-list">{(i.options ?? []).map((x: Data) => <label className={`choice ${(value.optionIds ?? []).includes(x.id) ? 'chosen' : ''}`} key={x.id}><input type={question.type === 'single_choice' ? 'radio' : 'checkbox'} name="choice" checked={(value.optionIds ?? []).includes(x.id)} onChange={() => onChange({ optionIds: question.type === 'single_choice' ? [x.id] : (value.optionIds ?? []).includes(x.id) ? value.optionIds.filter((id: string) => id !== x.id) : [...(value.optionIds ?? []), x.id] })} />{md(x.content)}</label>)}</div>; break;
    case 'yes_no': case 'true_false':
      controls = (i.statements ?? []).map((x: Data) => <label key={x.id}>{md(x.content)}<select aria-label={x.id} value={value.values?.[x.id] === undefined ? '' : String(value.values[x.id])} onChange={e => select('values', x.id, e.target.value === 'true')}><option value="" disabled>Chọn đáp án</option><option value="true">{question.type === 'yes_no' ? 'Yes' : 'True'}</option><option value="false">{question.type === 'yes_no' ? 'No' : 'False'}</option></select></label>); break;
    case 'dropdown': case 'fill_blank':
      controls = (i.slots ?? i.blanks ?? []).map((x: Data) => <label key={x.id}>{x.id}{question.type === 'dropdown' ? <select value={value.selections?.[x.id] ?? ''} onChange={e => select('selections', x.id, e.target.value)}><option value="">Chọn đáp án</option>{options(x.options ?? [])}</select> : <input value={value.values?.[x.id] ?? ''} onChange={e => select('values', x.id, e.target.value)} />}</label>); break;
    case 'ordering': {
      const order: string[] = value.orderedIds ?? (i.items ?? []).map((x: Data) => x.id);
      controls = <><p>Sắp xếp các mục từ trên xuống dưới.</p>{order.map((id, index) => <div key={id}>{md(i.items.find((x: Data) => x.id === id)?.content)}<button type="button" disabled={!index} onClick={() => { const next = [...order]; [next[index - 1], next[index]] = [next[index], next[index - 1]]; onChange({ orderedIds: next }); }}>↑ Di chuyển lên</button></div>)}</>; break;
    }
    case 'matching': case 'drag_drop': {
      const drag = question.type === 'drag_drop', field = drag ? 'placements' : 'pairs', left = drag ? 'itemId' : 'leftId', right = drag ? 'targetId' : 'rightId';
      controls = (i.items ?? i.leftItems ?? []).map((x: Data) => <label key={x.id}>{md(x.content)}<select multiple={drag && !!i.allowReuse} value={drag && i.allowReuse ? (value[field] ?? []).filter((p: Data) => p[left] === x.id).map((p: Data) => p[right]) : (value[field] ?? []).find((p: Data) => p[left] === x.id)?.[right] ?? ''} onChange={e => onChange({ [field]: [...(value[field] ?? []).filter((p: Data) => p[left] !== x.id), ...Array.from(e.target.selectedOptions).filter(o => o.value).map(o => ({ [left]: x.id, [right]: o.value }))] })}><option value="">Chọn vị trí</option>{options(i.targets ?? i.rightItems ?? [])}</select></label>); break;
    }
    case 'hotspot':
      if (!i.mediaVersionId) return null;
      controls = <><p>Nhấn vào ảnh để chọn điểm (có thể chọn nhiều điểm). Tọa độ được chuẩn hóa theo ảnh.</p><div className="hotspot-canvas" onClick={e => { if (disabled) return; const r = e.currentTarget.getBoundingClientRect(); onChange({ points: [...(value.points ?? []), { x: (e.clientX - r.left) / r.width, y: (e.clientY - r.top) / r.height }] }); }}><img alt="Hotspot" draggable={false} src={mediaUrl(i.mediaVersionId)} />{(value.points ?? []).map((p: Data, n: number) => <span key={n} style={{ left: `${p.x * 100}%`, top: `${p.y * 100}%` }}>{n + 1}</span>)}</div><button type="button" onClick={() => onChange({ points: [] })}>Xóa điểm đã chọn</button></>; break;
    default: controls = <p>Loại câu hỏi chưa được hỗ trợ.</p>;
  }
  return <fieldset disabled={disabled} className="answer-input">{controls}</fieldset>;
}

export function WrongAnswerDetails({ question, history, sessionId }: { question: Data; history: Data; sessionId?: string }) {
  const explanation = history.feedback?.explanation || question.selfAssessmentSolution;
  return <div className="result-review-detail">
    {question.scenario && <section className="scenario-context"><h3>Tình huống</h3>{md(question.scenario.stem)}</section>}
    {md(question.content.stem)}
    <h3>Đáp án của bạn</h3>
    <AnswerInput question={question} value={history.answer ?? {}} disabled={true} onChange={() => {}} />
    {!question.selfAssessment && history.feedback?.answer && <><h3>Đáp án đúng</h3><AnswerSolution question={question} answer={history.feedback.answer} /></>}
    {question.answerImageUrl && !markdownText(explanation).includes(question.answerImageUrl) && <img alt="Đáp án" src={question.answerImageUrl} />}
    {explanation && <><h3>Giải thích</h3>{md(explanation)}</>}
    {sessionId && <QuestionNoteEditor key={`${sessionId}:${question.id}`} sessionId={sessionId} questionId={question.id} />}
  </div>;
}

function WrongAnswerReview({ session }: { session: Data }) {
  const [details, setDetails] = useState<Record<string, Data>>({});
  const [loadingId, setLoadingId] = useState('');
  const [selectedId, setSelectedId] = useState('');
  const [error, setError] = useState('');
  const wrong = session.history.filter((h: Data) => h.correct === false);
  const inspect = async (id: string) => {
    setSelectedId(id); setError('');
    if (details[id]) return;
    setLoadingId(id);
    try {
      const q = await learningApi(`/sessions/${session.id}/questions/${id}`);
      setDetails(previous => ({ ...previous, [id]: q }));
    } catch (e) { setError((e as Error).message); }
    finally { setLoadingId(''); }
  };
  return <section className="result-review exam-card" aria-label="Xem lại câu sai">
    <h2>Câu trả lời sai ({wrong.length})</h2><p>Chỉ xem lại · Bài đã nộp, không thể chỉnh sửa đáp án.</p>
    {wrong.length === 0 ? <p>Không có câu trả lời sai trong bài này.</p> : <>
      <div className="result-review-list">{wrong.map((h: Data) => <button key={h.questionId} className="secondary" disabled={!!loadingId} aria-pressed={selectedId === h.questionId} onClick={() => void inspect(h.questionId)}>
        Câu {session.questionIds.indexOf(h.questionId) + 1}{details[h.questionId]?.externalId ? ` · ${details[h.questionId].externalId}` : ''}
      </button>)}</div>
      {loadingId && <p role="status">Đang tải nội dung xem lại…</p>}
      {error && <p role="alert">{error} <button className="secondary" onClick={() => void inspect(selectedId)}>Thử lại</button></p>}
      {!loadingId && !error && details[selectedId] && <WrongAnswerDetails sessionId={session.id} question={details[selectedId]} history={wrong.find((h: Data) => h.questionId === selectedId)} />}
    </>}
  </section>;
}

export default function LearnerApp() {
  const [token, setToken] = useState(localStorage.getItem('learner-token') ?? '');
  const [register, setRegister] = useState(false);
  const [certs, setCerts] = useState<Certification[]>([]), [cert, setCert] = useState(''), [topic, setTopic] = useState('');
  const [topics, setTopics] = useState<Data[]>([]), [progress, setProgress] = useState<Data>({}), [catalog, setCatalog] = useState<Data>({ items: [] });
  const [review, setReview] = useState(false), [page, setPage] = useState(1), [historyPage, setHistoryPage] = useState(1), [sessions, setSessions] = useState<Data[]>([]);
  const [session, setSession] = useState<Data | null>(null), [question, setQuestion] = useState<Data | null>(null), [answer, setAnswer] = useState<Data>({});
  const [message, setMessage] = useState(''), [busy, setBusy] = useState(false), [saved, setSaved] = useState('');
  const [mode, setMode] = useState('PRACTICE'), [random, setRandom] = useState(false);
  const [view, setView] = useState<'practice' | 'review' | 'history'>('practice');
  const [deckQuestions, setDeckQuestions] = useState<Data[]>([]), [loading, setLoading] = useState(true), [confirmEnd, setConfirmEnd] = useState(false);
  const current = useRef<Data | null>(null), queue = useRef(Promise.resolve()), answerRef = useRef<Data>({}), started = useRef(Date.now());
  const pending = useRef<Data | null>(null), startKey = useRef<Data | null>(null), blocking = useRef(false);
  const apply = (s: Data | null) => { current.current = s; setSession(s); };
  const run = async (action: () => Promise<void>) => {
    if (blocking.current) return;
    blocking.current = true; setBusy(true); setMessage('');
    try { await queue.current; await action(); } catch (e) { setMessage((e as Error).message); }
    finally { blocking.current = false; setBusy(false); }
  };
  useEffect(() => { fetch('/api/v1/certifications').then(r => r.json()).then(r => setCerts(r.items)).catch(e => setMessage(e.message)); }, []);
  useEffect(() => {
    if (!token || session) return;
    let active = true;
    setLoading(true);
    const filter = `certificationId=${cert}&topicId=${topic}`;
    void (async () => {
      const [p, c, s] = await Promise.all([learningApi(`/progress?${filter}`), learningApi(`/questions?${filter}&review=${review}&page=${review ? page : 1}`), learningApi(`/sessions?page=${historyPage}`)]);
      const fullCatalog = review ? await learningApi(`/questions?${filter}&page=1`) : c;
      let questions = fullCatalog.items;
      if (cert && (view === 'practice' || view === 'review')) {
        const rest = await Promise.all(Array.from({ length: Math.max(0, Math.ceil(fullCatalog.total / 50) - 1) }, (_, n) => learningApi(`/questions?${filter}&page=${n + 2}`)));
        questions = questions.concat(...rest.map(r => r.items));
      }
      if (active) { setProgress(p); setCatalog(c); setSessions(s.items); setDeckQuestions(questions); }
    })().catch(e => { if (active) setMessage(e.message); }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [token, cert, topic, review, page, historyPage, view, session?.id]);
  useEffect(() => { if (token && cert) learningApi(`/topics?certificationId=${cert}`).then(r => setTopics(r.items)).catch(e => setMessage(e.message)); else setTopics([]); }, [token, cert]);
  const loadQuestion = async (s: Data) => {
    setQuestion(null); pending.current = null;
    const id = s.questionIds[s.currentIndex];
    const q = await learningApi(`/sessions/${s.id}/questions/${id}`);
    if (current.current?.id !== s.id || current.current?.currentIndex !== s.currentIndex) return;
    const h = s.history.find((x: Data) => x.questionId === id);
    const value = h?.answer ?? s.draft?.[id] ?? (q.type === 'ordering' ? { orderedIds: q.content.interaction.items.map((x: Data) => x.id) } : {});
    answerRef.current = value; setAnswer(value); setQuestion(q); started.current = Date.now(); setSaved('');
  };
  useEffect(() => { if (session && session.status !== 'COMPLETED') void loadQuestion(session).catch(e => setMessage(e.message)); }, [session?.id, session?.currentIndex]);
  const save = (patch: Data = {}) => {
    const s = current.current;
    if (!s || s.status === 'COMPLETED') return Promise.resolve();
    const id = s.id, qid = s.questionIds[s.currentIndex], value = answerRef.current;
    const hasDraft = question?.id === qid;
    const task = queue.current.then(async () => {
      const live = current.current;
      if (!live || live.id !== id || live.status === 'COMPLETED') return;
      const updated = await learningApi(`/sessions/${id}`, { version: live.lockVersion, draft: hasDraft ? { ...live.draft, [qid]: value } : live.draft, ...patch }, 'PATCH');
      apply(updated); setSaved('Đã lưu trên máy chủ');
    });
    queue.current = task.catch(e => { setSaved('Chưa lưu'); setMessage((e as Error).message); });
    return task;
  };
  useEffect(() => {
    if (!question || !session || session.status !== 'ACTIVE' || busy) return;
    const timer = setTimeout(() => { void save().catch(() => {}); }, 700);
    return () => clearTimeout(timer);
  }, [answer, busy, question?.id, session?.id, session?.currentIndex, session?.status]);
  const open = async (id: string) => {
    let s = await learningApi(`/sessions/${id}`);
    if (s.status === 'PAUSED') s = await learningApi(`/sessions/${id}`, { version: s.lockVersion, status: 'ACTIVE' }, 'PATCH');
    const samePosition = current.current?.id === id && current.current?.currentIndex === s.currentIndex;
    apply(s);
    if (samePosition) await loadQuestion(s);
  };
  const begin = async (deck = 0, sessionMode = mode) => {
    const body = { certificationId: cert, topicId: topic, mode: sessionMode, random, offset: sessionMode === 'REVIEW' ? 0 : deck * 50, limit: 50, ...(sessionMode === 'REVIEW' ? { deckIndex: deck } : {}) };
    if (!startKey.current || JSON.stringify(startKey.current.body) !== JSON.stringify(body)) startKey.current = { body, key: uid() };
    const s = await learningApi('/sessions', { ...body, requestKey: startKey.current.key });
    startKey.current = null; apply(s);
  };
  const submit = async () => {
    if (!question || !current.current) return;
    await save();
    const s = current.current;
    if (!pending.current) pending.current = { requestKey: uid(), questionId: question.id, contentHash: question.contentHash, answer: answerRef.current, durationMs: Date.now() - started.current };
    apply(await learningApi(`/sessions/${s.id}/answers`, pending.current)); pending.current = null;
  };
  const selectView = (next: 'practice' | 'review' | 'history') => { setView(next); setReview(next === 'review'); setPage(1); setMessage(''); };
  const selectCert = (id: string) => { setCert(id); setTopic(''); setPage(1); setMessage(''); };
  const navigate = async (n: number) => {
    if (!session || session.status === 'COMPLETED' || confirmEnd || n < 0 || n >= session.total) return;
    await save({ currentIndex: n });
  };
  const leave = async () => {
    if (session?.status !== 'COMPLETED') await save({ status: 'PAUSED' });
    apply(null); setQuestion(null); setConfirmEnd(false);
  };
  const h = session?.history.find((x: Data) => x.questionId === question?.id);
  const imageExplanation = markdownText(h?.feedback?.explanation).trim()
    ? h.feedback.explanation : question?.selfAssessmentSolution;
  const selected = certs.find(c => c.id === (session?.certificationId ?? cert));
  const activeSessions = sessions.filter(s => s.status !== 'COMPLETED' && s.certificationId === cert && (!topic || s.topicId === topic));
  const resumableSessions = activeSessions.filter(s => s.mode === 'REVIEW' || Array.from({ length: Math.ceil(deckQuestions.length / 50) }, (_, n) => {
    const ids = deckQuestions.slice(n * 50, (n + 1) * 50).map(q => q.id);
    return ids.length === s.questionIds.length && ids.every((id, index) => s.questionIds[index] === id);
  }).some(Boolean));
  const changeAnswer = (value: Data) => {
    if (blocking.current || h || session?.status !== 'ACTIVE') return;
    pending.current = null; answerRef.current = value; setAnswer(value); setSaved('Đang lưu…');
    if (session.mode === 'MOCK') { void save().catch(() => {}); return; }
    if (question?.gradable && answerReady(question, value)
      && (question.selfAssessment || question.type === 'single_choice') && session?.mode !== 'MOCK') void run(submit);
  };
  const mockDraftAnswered = (id: string) => session?.mode === 'MOCK' && session.status !== 'COMPLETED' && Object.keys(session.draft?.[id] ?? {}).some(key => key !== 'revealed');
  const answered = session?.questionIds.filter((id: string) => session.history.some((x: Data) => x.questionId === id) || mockDraftAnswered(id)).length ?? 0;
  const completed = session?.status === 'COMPLETED';

  if (!token) return <main className="learner-shell login-shell">
    <div className="learner-login-intro"><span className="learner-eyebrow">QUESTION BANK</span><h1>Học tiếp từ nơi<br />bạn đã dừng lại.</h1><p>Luyện theo từng bộ đề, xem lại câu sai và theo dõi tiến bộ của bạn.</p><div className="login-benefits"><span>01 · Luyện tập theo chứng chỉ</span><span>02 · Củng cố những câu đã sai</span><span>03 · Tiếp tục trên mọi thiết bị</span></div></div>
    <form className="learner-login-card" onSubmit={e => { e.preventDefault(); const data = new FormData(e.currentTarget); void run(async () => { const r = await learningApi(register ? '/register' : '/login', { username: data.get('username'), password: data.get('password') }); localStorage.setItem('learner-token', r.token); setToken(r.token); }); }}>
      <span className="learner-eyebrow">KHÔNG GIAN HỌC TẬP</span><h2>{register ? 'Tạo tài khoản' : 'Chào mừng trở lại'}</h2><p>{register ? 'Lưu tiến trình học tập của riêng bạn.' : 'Đăng nhập để tiếp tục bài đang làm.'}</p>
      <label>Tên đăng nhập<input name="username" required minLength={3} maxLength={80} autoComplete="username" placeholder="Tên đăng nhập của bạn" /></label>
      <label>Mật khẩu<input name="password" type="password" required minLength={10} maxLength={256} autoComplete={register ? 'new-password' : 'current-password'} placeholder="Ít nhất 10 ký tự" /></label>
      {message && <p className="learner-error" role="alert">{message}</p>}<button className="primary-button" disabled={busy}>{busy ? 'Đang xử lý…' : register ? 'Tạo tài khoản' : 'Đăng nhập'}</button>
      <button type="button" className="ghost" onClick={() => { setRegister(!register); setMessage(''); }}>{register ? 'Đã có tài khoản? Đăng nhập' : 'Chưa có tài khoản? Đăng ký'}</button>
    </form>
  </main>;

  return <main className="learner-shell">
    <header className="learner-top"><div className="learner-brand"><span className="brand-mark">Q</span><div><strong>Question Bank</strong><small>Không gian học tập</small></div></div><div className="learner-top-actions">{session && <span className="save-status" role="status">{saved || 'Tiến trình lưu tự động'}</span>}<button className="ghost" disabled={busy} onClick={() => void run(async () => { await save(); await learningApi('/logout', {}); localStorage.removeItem('learner-token'); apply(null); setToken(''); })}>Đăng xuất</button></div></header>
    {message && <div className="learner-error" role="alert">{message}{session && <button className="ghost" disabled={busy} onClick={() => void run(() => open(session.id))}>Tải lại phiên học</button>}</div>}
    {!session ? <div className="learner-content">
      <header className="learner-page-heading"><div>{cert && <button className="back-link" onClick={() => selectCert('')}>← Tất cả chứng chỉ</button>}<span className="learner-eyebrow">{selected?.code ?? 'HỌC THEO MỤC TIÊU CỦA BẠN'}</span><h1>{selected?.name ?? 'Hôm nay bạn muốn học gì?'}</h1><p>{cert ? 'Chọn đề để luyện tập hoặc tiếp tục bài đang làm.' : 'Chọn một chứng chỉ để bắt đầu hành trình luyện tập.'}</p></div>{cert && <label className="topic-filter">Chủ đề<select value={topic} onChange={e => { setTopic(e.target.value); setPage(1); }}><option value="">Tất cả chủ đề</option>{topics.map(t => <option key={t.id} value={t.id}>{t.name}</option>)}</select></label>}</header>
      <section className="learning-stats" aria-label="Tiến trình học tập"><div><small>Câu đã luyện</small><strong>{progress.answeredQuestions ?? 0}<em> / {progress.totalQuestions ?? 0}</em></strong><div className="mini-progress"><i style={{ width: `${Math.min(100, progress.completion ?? 0)}%` }} /></div></div><div><small>Độ chính xác</small><strong>{Math.round(progress.accuracy ?? 0)}<em>%</em></strong><span>{progress.correct ?? 0} đúng · {progress.wrong ?? 0} sai</span></div><div><small>Câu cần ôn lại</small><strong>{progress.reviewCount ?? 0}</strong><span>Củng cố kiến thức qua từng lần luyện</span></div><div><small>Học gần nhất</small><strong className="stat-date">{progress.lastAnsweredAt ? new Date(progress.lastAnsweredAt).toLocaleDateString('vi-VN') : 'Chưa bắt đầu'}</strong><span>{progress.attempts ?? 0} lượt trả lời đã lưu</span></div></section>
      {!cert ? <section><div className="section-heading"><h2>Chứng chỉ của bạn</h2><span>{certs.length} chứng chỉ</span></div><div className="cert-grid">{certs.map(c => <button className="cert-card" key={c.id} onClick={() => { selectCert(c.id); selectView('practice'); }}><span className="cert-provider">{c.provider}</span><b>{c.code}</b><strong>{c.name}</strong><div className="card-bottom"><small>{c.version}</small><span>Vào học →</span></div></button>)}</div>{!certs.length && <div className="learner-empty">Chưa có chứng chỉ trong ngân hàng câu hỏi.</div>}</section> : <>
        <nav className="learning-tabs" aria-label="Nội dung học tập">{([['practice', 'Luyện tập'], ['review', 'Ôn câu sai'], ['history', 'Lịch sử']] as const).map(([id, title]) => <button key={id} aria-current={view === id ? 'page' : undefined} className={view === id ? 'active' : ''} onClick={() => selectView(id)}>{title}{id === 'review' && <span>{progress.reviewCount ?? 0}</span>}</button>)}</nav>
        {loading ? <div className="learner-empty" role="status">Đang tải tiến trình của bạn…</div> : view === 'practice' ? <>
          {!!resumableSessions.length && <section className="resume-card"><div><span className="learner-eyebrow">TIẾP TỤC HỌC</span><h2>Bạn có bài đang làm dở</h2><p>{modeName[resumableSessions[0].mode]} · Đang ở câu {resumableSessions[0].currentIndex + 1}/{resumableSessions[0].questionIds.length}</p></div><button disabled={busy} onClick={() => void run(() => open(resumableSessions[0].id))}>Tiếp tục bài học →</button></section>}
          <div className="section-heading"><div><h2>Chọn đề luyện tập</h2><p>{catalog.total} câu hỏi trong ngân hàng · Mỗi đề tối đa 50 câu</p></div><div className="practice-options"><label>Chế độ<select value={mode} onChange={e => setMode(e.target.value)}><option value="PRACTICE">Luyện tập</option><option value="MOCK">Thi thử</option></select></label><label className="check-label"><input type="checkbox" checked={random} onChange={e => setRandom(e.target.checked)} />Xáo trộn câu hỏi</label></div></div>
          <div className="deck-grid">{Array.from({ length: Math.ceil(deckQuestions.length / 50) }, (_, n) => {
            const items = deckQuestions.slice(n * 50, (n + 1) * 50), done = items.filter(q => q.status !== 'NEW').length;
            const savedSession = resumableSessions.find(s => s.mode === mode && s.questionIds.length === items.length && items.every((q, index) => s.questionIds[index] === q.id));
            return <button className="deck-card" key={n} disabled={busy} onClick={() => void run(() => savedSession ? open(savedSession.id) : begin(n))}><div className="card-bottom"><span className="deck-number">{String(n + 1).padStart(2, '0')}</span>{savedSession && <span className="status-badge reviewing">Đang làm</span>}</div><h3>Đề {n + 1}</h3><p>Câu {n * 50 + 1} – {n * 50 + items.length}</p><div className="mini-progress"><i style={{ width: `${done / items.length * 100}%` }} /></div><div className="card-bottom"><small>{done}/{items.length} câu đã luyện</small><span>{savedSession ? 'Tiếp tục' : 'Bắt đầu'} →</span></div></button>;
          })}</div>{!deckQuestions.length && <div className="learner-empty">Chưa có câu hỏi phù hợp để bắt đầu. Hãy thử chọn chủ đề khác.</div>}
        </> : view === 'review' ? <>
          <div className="section-heading"><h2>{'Ôn câu sai theo mã đề'}</h2></div>
          <div className="review-decks">{Array.from({ length: Math.ceil(deckQuestions.length / 50) }, (_, n) => {
            const items = deckQuestions.slice(n * 50, (n + 1) * 50).filter(q => q.status === 'WRONG' || q.status === 'REVIEWING');
            if (!items.length) return null;
            return <section className="exam-card" key={n}><div className="section-heading"><div><h3>{selected?.code} / {'Đề'} {n + 1}</h3><p>{items.length} {'câu cần ôn lại'}</p></div><button disabled={busy || !items.some(q => q.gradable)} onClick={() => void run(() => begin(n, 'REVIEW'))}>{'Ôn đề này'}</button></div><details><summary>{'Xem các câu sai'}</summary><div className="review-list">{items.map(q => <article className="review-card" key={q.id}><div className="card-bottom"><strong>{q.externalId}</strong><span className={`status-badge ${q.status.toLowerCase()}`}>{statusName[q.status]}</span></div><div className="review-stem">{md(q.stem)}</div><small>{q.wrongCount} {'lần sai'} / {q.correctStreak}/{progress.masteryStreak ?? 3} {'lần đúng liên tiếp'}</small></article>)}</div></details></section>;
          })}</div>
          {!deckQuestions.some(q => q.status === 'WRONG' || q.status === 'REVIEWING') && <div className="learner-empty">{'Chưa có câu sai cần ôn lại.'}</div>}
        </> : <>
          <div className="section-heading"><div><h2>Lịch sử học tập</h2><p>Mở bài đang làm hoặc xem lại kết quả đã hoàn thành.</p></div></div><div className="session-list">{sessions.filter(s => s.certificationId === cert && (!topic || s.topicId === topic)).map(s => <button className="session-row" key={s.id} disabled={busy} onClick={() => void run(() => open(s.id))}><div className="session-icon">{s.status === 'COMPLETED' ? '✓' : '↗'}</div><div><strong>{modeName[s.mode]} · {s.questionIds.length} câu</strong><small>{new Date(s.updatedAt).toLocaleString('vi-VN')}</small></div><span className={`status-badge ${s.status.toLowerCase()}`}>{statusName[s.status]}</span><span className="session-open">{s.status === 'COMPLETED' ? 'Xem kết quả' : 'Tiếp tục'} →</span></button>)}</div>
          {!sessions.some(s => s.certificationId === cert && (!topic || s.topicId === topic)) && <div className="learner-empty">Chưa có phiên phù hợp trên trang này.</div>}
          {(historyPage > 1 || sessions.length === 50) && <nav className="learner-pagination" aria-label="Trang lịch sử"><button className="secondary" disabled={historyPage === 1} onClick={() => setHistoryPage(historyPage - 1)}>← Trước</button><span>Trang {historyPage}</span><button className="secondary" disabled={sessions.length < 50} onClick={() => setHistoryPage(historyPage + 1)}>Tiếp →</button></nav>}
        </>}
      </>}
    </div> : <div className="learner-content study-content" inert={confirmEnd}>
      <header className="study-heading"><div><button className="back-link" disabled={busy} onClick={() => void run(leave)}>← {completed ? 'Về danh sách đề' : 'Lưu & thoát'}</button><h1>{selected?.code} <span> / {modeName[session.mode]}</span></h1></div><div className="study-header-actions"><span>{answered}/{session.total} câu đã trả lời</span>{!completed && <button className="secondary" disabled={busy} onClick={() => setConfirmEnd(true)}>Kết thúc bài</button>}</div></header>
      {completed && <section className="session-result"><div className="result-score">{Math.round(session.correctCount / session.total * 100)}<small>%</small></div><div><span className="learner-eyebrow">BÀI HỌC ĐÃ HOÀN THÀNH</span><h2>Bạn đã trả lời đúng {session.correctCount}/{session.total} câu</h2><p>{answered - session.correctCount} câu sai · {session.total - answered} câu chưa trả lời</p><button className="secondary" disabled={busy} onClick={() => void run(leave)}>Chọn đề tiếp theo →</button></div></section>}
      {completed && <WrongAnswerReview key={session.id} session={session} />}
      {!completed && <div className="exam-layout"><aside className="study-sidebar"><div className="section-heading"><h2>Tiến trình bài làm</h2><span>{Math.round(answered / session.total * 100)}%</span></div><div className="mini-progress"><i style={{ width: `${answered / session.total * 100}%` }} /></div><nav className="question-map" aria-label="Chọn câu hỏi">{session.questionIds.map((id: string, n: number) => {
        const result = session.history.find((x: Data) => x.questionId === id);
        const state = result ? result.correct === undefined ? 'answered' : result.correct ? 'correct' : 'wrong' : mockDraftAnswered(id) ? 'answered' : '';
        return <button key={id} disabled={busy} aria-label={`Câu ${n + 1}${result ? ', đã trả lời' : ''}`} aria-current={n === session.currentIndex ? 'step' : undefined} className={`${n === session.currentIndex ? 'active' : ''} ${state}`} onClick={() => void run(() => navigate(n))}>{n + 1}</button>;
      })}</nav><div className="map-legend"><span><i className={session.mode === 'MOCK' && !completed ? 'answered' : 'correct'} />{session.mode === 'MOCK' && !completed ? 'Đã trả lời' : 'Đúng'}</span>{(session.mode !== 'MOCK' || completed) && <span><i className="wrong" />Sai</span>}<span><i />Chưa trả lời</span></div><p>{session.mode === 'MOCK' && !completed ? 'Kết quả sẽ hiện sau khi bạn kết thúc bài thi thử.' : 'Chọn số câu để chuyển nhanh. Tiến trình được lưu tự động.'}</p></aside>
        <div className="question-column"><nav className="exam-actions" aria-label="Điều hướng bài làm"><button className="secondary" disabled={busy || !question || session.currentIndex === 0} onClick={() => void run(() => navigate(session.currentIndex - 1))}>← Câu trước</button><div>{!h && !completed && (session.mode !== 'MOCK' || question?.selfAssessment && !answer.revealed) && (question?.selfAssessment ? !answer.revealed || session.mode === 'MOCK' || !!message : question?.type !== 'single_choice' || !!message) && <button disabled={busy || !question?.gradable || !(question?.selfAssessment && !answer.revealed) && !answerReady(question, answer)} onClick={() => question?.selfAssessment && !answer.revealed ? changeAnswer({ revealed: true }) : void run(submit)}>{busy ? 'Đang lưu…' : question?.selfAssessment && answer.revealed ? 'L\u01b0u t\u1ef1 \u0111\u00e1nh gi\u00e1' : question?.selfAssessment ? 'Ki\u1ec3m tra \u0111\u00e1p \u00e1n' : 'X\u00e1c nh\u1eadn l\u1ef1a ch\u1ecdn'}</button>}{session.currentIndex < session.total - 1 ? <button className={h || completed ? '' : 'secondary'} disabled={busy || !question} onClick={() => void run(() => navigate(session.currentIndex + 1))}>Câu tiếp →</button> : !completed && <button className="secondary" disabled={busy} onClick={() => setConfirmEnd(true)}>Xem kết quả →</button>}</div></nav>{question ? <article className="exam-card"><div className="question-meta"><span>Câu {session.currentIndex + 1} <em>/ {session.total}</em></span>{question.selfAssessment && <AnswerInput question={question} value={answer} disabled={busy || !!h || session.status !== 'ACTIVE' || !question.gradable} onChange={changeAnswer} />}<small>{question.externalId ?? ''}</small></div>{question.scenario && <section className="scenario-context"><h2>Tình huống</h2>{md(question.scenario.stem)}</section>}<div className="question-stem">{md(question.content.stem)}</div>{!question.gradable && <p className="answer-hint" role="alert">Câu hỏi đang được cập nhật. Bạn có thể chuyển sang câu tiếp theo.</p>}{question.type === 'multiple_choice' && session.mode !== 'MOCK' && <p className="answer-hint">Chọn tất cả đáp án phù hợp, sau đó xác nhận lựa chọn.</p>}{!question.selfAssessment && <AnswerInput question={question} value={answer} disabled={busy || !!h || session.status !== 'ACTIVE' || !question.gradable} onChange={changeAnswer} />}{question.selfAssessment && (answer.revealed || h) && <div className="answer-solution"><h3>{'L\u1eddi gi\u1ea3i'}</h3>{question.answerImageUrl && !markdownText(imageExplanation).includes(question.answerImageUrl) && <img alt="Answer" src={question.answerImageUrl} />}{md(imageExplanation)}</div>}
          {h && !question.selfAssessment && <section className={`instant-result ${h.correct === undefined ? 'neutral' : h.correct ? 'ok' : 'bad'}`} aria-live="polite"><strong>{question.selfAssessment && 'Tự đánh giá: '}{h.correct === undefined ? '✓ Đã ghi nhận đáp án' : h.correct ? '✓ Chính xác!' : 'Chưa chính xác — cùng xem lại nhé'}</strong>{h.correct === undefined && <p>Bạn sẽ xem được kết quả khi kết thúc bài thi thử.</p>}{h.feedback && <><div className="answer-solution"><h3>Đáp án đúng</h3>{question.selfAssessment ? <p>{h.answer.selfCorrect ? 'Tôi đúng' : 'Tôi sai'}</p> : <AnswerSolution question={question} answer={h.feedback.answer} />}</div>{h.feedback.explanation && <div className="answer-explanation"><h3>Giải thích</h3>{md(h.feedback.explanation)}</div>}<small>{statusName[h.feedback.status]} · {(h.durationMs / 1000).toFixed(1)} giây</small></>}</section>}
          {h && session.mode !== 'MOCK' && <QuestionNoteEditor key={`${session.id}:${question.id}`} sessionId={session.id} questionId={question.id} />}
        </article> : <div className="exam-card learner-empty" role="status">Đang tải câu hỏi…</div>}

        </div>
      </div>}
    </div>}
    {confirmEnd && session && <div className="learner-modal" role="dialog" aria-modal="true" aria-labelledby="finish-title"><div><h2 id="finish-title">Kết thúc bài làm?</h2><p>Bạn đã trả lời {answered}/{session.total} câu.{answered < session.total && ` Còn ${session.total - answered} câu chưa trả lời.`}</p><p>Kết quả sẽ được lưu để bạn xem lại bất cứ lúc nào.</p><div className="modal-actions"><button autoFocus className="secondary" disabled={busy} onClick={() => setConfirmEnd(false)}>Tiếp tục làm bài</button><button disabled={busy} onClick={() => void run(async () => { await save({ status: 'COMPLETED' }); setConfirmEnd(false); })}>Kết thúc & xem kết quả</button></div></div></div>}
  </main>;
}

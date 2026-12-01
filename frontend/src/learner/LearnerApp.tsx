import { t } from '../lib/i18n';
import { useEffect, useState } from 'react';
import { api } from '../lib/api';
import { loadQuestionPages } from '../lib/pagedQuestions';
import { markdownText } from '../lib/markdown';
import MarkdownPreview from '../components/MarkdownPreview';
import type { Certification, Question, Scenario } from '../types';
import './learner.css';

type Review = 'correct' | 'wrong';
type Attempt = { exam: Question[]; index: number; answers: Record<string, string[]>; submittedIds: Record<string, boolean>; deckNumber: number; reviews?: Record<string, Review> };
const canReview = (q: Question) => q.type === 'hotspot' || /!\[[^\]]*\]\([^)]*\)|<img\b/i.test(markdownText(q.content.explanation));
const answerIds = (q: Question) => q.content.answer?.optionIds ?? [];
const shuffle = <T,>(xs: T[]) => [...xs].sort(() => Math.random() - 0.5);
const questionNumber = (q: Question) => {
  const match = q.externalId?.match(/-(\d+)$/);
  return match ? Number(match[1]) : Number.POSITIVE_INFINITY;
};
const orderedQuestions = (xs: Question[]) => [...xs].sort((a, b) => questionNumber(a) - questionNumber(b) || (a.externalId ?? a.id).localeCompare(b.externalId ?? b.id, undefined, { numeric: true }));

export default function LearnerApp() {
  const [certs, setCerts] = useState<Certification[]>([]);
  const [selected, setSelected] = useState<Certification | null>(null);
  const [questions, setQuestions] = useState<Question[]>([]);
  const [scenarios, setScenarios] = useState<Scenario[]>([]);
  const [exam, setExam] = useState<Question[]>([]);
  const [index, setIndex] = useState(0);
  const [answers, setAnswers] = useState<Record<string, string[]>>({});
  const [submitted, setSubmitted] = useState<Record<string, boolean>>({});
  const [reviews, setReviews] = useState<Record<string, Review>>({});
  const [picker, setPicker] = useState(false);
  const [mode, setMode] = useState<number | null>(null);
  const [loading, setLoading] = useState(true);
  const [message, setMessage] = useState('');
  const [deckNumber, setDeckNumber] = useState(1);
  const [attempts, setAttempts] = useState<Record<string, Attempt>>(() => {
    try { return JSON.parse(sessionStorage.getItem('learner-attempts-v2') ?? '{}'); } catch { return {}; }
  });
  useEffect(() => {
    if (!selected || !exam.length || picker) return;
    setAttempts(current => {
      const next = { ...current };
      const key = selected.id + ':' + deckNumber;
      if (index >= exam.length) delete next[key];
      else next[key] = { exam, index, answers, submittedIds: submitted, deckNumber, reviews };
      try { sessionStorage.setItem('learner-attempts-v2', JSON.stringify(next)); } catch {}
      return next;
    });
  }, [selected, exam, index, answers, submitted, deckNumber, picker, reviews]);

  useEffect(() => { api('/certifications').then(r => setCerts(r.data.items)).catch(e => setMessage(e.message)).finally(() => setLoading(false)); }, []);
  useEffect(() => { try { localStorage.removeItem('learner-review-status-v1'); } catch {} }, []);
  useEffect(() => { if (selected) api(`/scenarios?certificationId=${selected.id}`).then(r => setScenarios(r.data.items)).catch(e => setMessage(e.message)); }, [selected]);

  const start = async (cert: Certification) => { setLoading(true); try { const all = await loadQuestionPages<Question>(async page => (await api(`/questions?certificationId=${cert.id}&page=${page}&pageSize=100`)).data); setSelected(cert); setQuestions(all); setPicker(true); } catch (e) { setMessage((e as Error).message); } finally { setLoading(false); } };
  const begin = (n: number, random: boolean) => { const items = orderedQuestions(questions).slice(n * 50, n * 50 + 50); setDeckNumber(n + 1); setExam(random ? shuffle(items) : items); setIndex(0); setAnswers({}); setSubmitted({}); setReviews({}); setMode(null); setPicker(false); };
  const q = exam[index];
  if (loading) return <main className="learner-shell"><p>{t('loading')}</p></main>;
  if (!selected) return <main className="learner-shell"><header className="learner-hero"><span>{t('bank')}</span><h1>{t('chooseCert')}</h1><p>{t('chooseHint')}</p></header>{message && <p className="learner-error">{message}</p>}<div className="cert-grid">{certs.map(c => <button className="cert-card" key={c.id} onClick={() => void start(c)}><b>{c.code}</b><strong>{c.name}</strong><small>{c.version}</small></button>)}</div></main>;
  if (picker || !exam.length) {
    const count = Math.ceil(questions.length / 50);
    return <main className="learner-shell">
      <header className="learner-hero"><button className="ghost" onClick={() => { setSelected(null); setMode(null); }}>← Đổi chứng chỉ</button><span>{selected.code} · QUESTION BANK</span><h1>Chọn đề thi</h1><p>{questions.length} câu được chia theo ID, mỗi đề tối đa 50 câu. Hãy chọn cách sắp xếp câu hỏi sau khi chọn đề.</p></header>
      <div className="cert-grid">{Array.from({ length: count }, (_, n) => {
        const saved = attempts[selected.id + ':' + (n + 1)];
        return <button className="cert-card" key={n} onClick={() => {
          if (saved && saved.index < saved.exam.length) {
            setDeckNumber(n + 1); setExam(saved.exam); setIndex(saved.index);
            setAnswers(saved.answers); setSubmitted(saved.submittedIds); setReviews(saved.reviews ?? {}); setPicker(false); setMode(null);
          } else setMode(n);
        }}><b>Đề {n + 1}</b><strong>Câu {n * 50 + 1} – {Math.min((n + 1) * 50, questions.length)}</strong><small>{Math.min(50, questions.length - n * 50)} câu · {saved ? 'Tiếp tục bài đang làm' : 'chọn chế độ khi bắt đầu'}</small></button>;
      })}</div>
      {mode !== null && <div className="modal" role="dialog" aria-modal="true" aria-labelledby="exam-mode-title"><div className="mode-dialog">
        <button className="close" aria-label="Đóng" onClick={() => setMode(null)}>×</button>
        <h2 id="exam-mode-title">Chọn chế độ thi</h2><p>Đề {mode + 1} · {Math.min(50, questions.length - mode * 50)} câu hỏi</p>
        <div className="mode-actions"><button onClick={() => begin(mode, false)}><strong>Theo thứ tự ID</strong><small>Câu hỏi tăng dần theo ID</small></button><button onClick={() => begin(mode, true)}><strong>Xáo trộn</strong><small>Sắp xếp ngẫu nhiên mỗi lần thi</small></button></div>
      </div></div>}
    </main>;
  }
  if (!q) {
    const scored = exam.filter(item => !canReview(item) && (item.content.interaction?.options?.length ?? 0) > 0 && answerIds(item).length > 0);
    const correctCount = scored.filter(item => submitted[item.id]
      && (answers[item.id] ?? []).length === answerIds(item).length
      && (answers[item.id] ?? []).every(id => answerIds(item).includes(id))).length;
    const wrongCount = scored.filter(item => submitted[item.id]).length - correctCount;
    const uncheckedCount = scored.filter(item => !submitted[item.id]).length;
    const manual = exam.filter(item => !scored.includes(item));
    const manualCorrect = manual.filter(item => reviews[item.id] === 'correct').length;
    const manualWrong = manual.filter(item => reviews[item.id] === 'wrong').length;
    return <main className="learner-shell"><section className="result-card">
      <span>ĐỀ HOÀN TẤT</span>
      <h1>{correctCount + manualCorrect}/{exam.length}</h1>
      <p>Câu đúng · {Math.round((correctCount + manualCorrect) / exam.length * 100)}%</p>
      <p>{wrongCount + manualWrong} câu sai · {uncheckedCount + manual.length - manualCorrect - manualWrong} câu chưa chấm.</p>
      {manual.length > 0 && <p>Đã cộng {manualCorrect} câu tự đánh dấu đúng vào điểm chung.</p>}
      <button onClick={() => { setExam(shuffle(exam)); setIndex(0); setAnswers({}); setSubmitted({}); setReviews({}); }}>Thi lại đề này</button>
      <button className="ghost" onClick={() => setExam([])}>Chọn đề khác</button>
    </section></main>;
  }
  const choices = q.content.interaction?.options ?? [];
  const chosen = answers[q.id] ?? [];
  const checked = !!submitted[q.id];
  const gradable = choices.length > 0 && answerIds(q).length > 0;
  const manualReview = canReview(q);
  const correct = chosen.length === answerIds(q).length && chosen.every(x => answerIds(q).includes(x));
  const multiple = answerIds(q).length > 1 || q.type === 'multiple_choice';
  const choose = (id: string) => { if (checked) return; const next = multiple ? (chosen.includes(id) ? chosen.filter(x => x !== id) : [...chosen, id]) : [id]; setAnswers(a => ({ ...a, [q.id]: next })); if (!multiple) setSubmitted(s => ({ ...s, [q.id]: true })); };
  const mark = (value: Review) => setReviews(s => ({ ...s, [q.id]: s[q.id] === value ? undefined as never : value }));
  const scenario = scenarios.find(s => s.id === q.scenarioId);
  const progressStatus = (item: Question) => {
    if (canReview(item)) return reviews[item.id] === 'correct' ? 'review-correct' : reviews[item.id] === 'wrong' ? 'wrong' : '';
    if (!submitted[item.id] || !answerIds(item).length) return '';
    const selectedIds = answers[item.id] ?? [];
    return selectedIds.length === answerIds(item).length && selectedIds.every(id => answerIds(item).includes(id)) ? 'review-correct' : 'wrong';
  };
  return <main className="learner-shell"><header className="learner-top"><span>Question {index + 1}/{exam.length}</span><div className="exam-exit-actions"><button className="ghost" onClick={() => setPicker(true)}>Thoát</button><button className="danger" onClick={() => { if (window.confirm("Kết thúc kỳ thi tại đây? Các câu chưa làm sẽ không được tính đúng.")) setIndex(exam.length); }}>Kết thúc tại đây</button></div></header><div className="progress"><i style={{ width: `${Math.round(Object.keys(submitted).length / exam.length * 100)}%` }} /></div><section className="exam-layout"><aside className="study-sidebar"><h2>{t('progress')}</h2><nav className="question-map">{exam.map((item, i) => <button key={item.id} className={`${i === index ? 'active ' : ''}${progressStatus(item)}`} onClick={() => setIndex(i)}>{i + 1}</button>)}</nav></aside><article className="exam-card"><nav className="exam-actions"><button className="ghost" disabled={!index} onClick={() => setIndex(index - 1)}>← Trước</button>{!checked && (multiple || !choices.length) && <button disabled={choices.length > 0 && !chosen.length} onClick={() => setSubmitted(s => ({ ...s, [q.id]: true }))}>{choices.length ? 'Kiểm tra' : 'Hiện đáp án'}</button>}<button onClick={() => setIndex(index < exam.length - 1 ? index + 1 : exam.length)}>{index === exam.length - 1 ? "Kết quả" : "Tiếp →"}</button></nav>{checked && manualReview && <div className="review-toolbar"><strong>Ghi chú câu này:</strong><button className={reviews[q.id] === "correct" ? "selected" : ""} onClick={() => mark("correct")}>✓ Tôi làm đúng</button><button className={reviews[q.id] === "wrong" ? "selected wrong" : ""} onClick={() => mark("wrong")}>✕ Tôi làm sai</button></div>}<div className="question-meta"><span>{q.type.replace('_', ' ')}</span><small>ID {q.externalId ?? q.id}</small></div>{scenario?.content.stem && <MarkdownPreview value={markdownText(scenario.content.stem)} />}<MarkdownPreview value={markdownText(q.content.stem)} /><div className="choice-list">{choices.map((choice, i) => { const picked = chosen.includes(choice.id); const right = answerIds(q).includes(choice.id); return <button key={choice.id} className={`choice ${picked ? 'chosen' : ''} ${checked && right ? 'right' : ''} ${checked && picked && !right ? 'wrong' : ''}`} disabled={checked} onClick={() => choose(choice.id)}><b>{picked ? '✓' : String.fromCharCode(65 + i)}</b><MarkdownPreview value={markdownText(choice.content)} /></button>; })}</div>{checked && <div className={`instant-result ${!gradable ? 'neutral' : correct ? 'ok' : 'bad'}`}><strong>{!gradable ? t('answer') : correct ? t('correct') : t('wrong')}</strong>{q.content.explanation && <MarkdownPreview value={markdownText(q.content.explanation)} />}</div>}</article></section></main>;
}

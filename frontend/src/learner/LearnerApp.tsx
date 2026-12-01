import { useEffect, useState } from 'react';
import { api } from '../lib/api';
import { loadQuestionPages } from '../lib/pagedQuestions';
import { markdownText } from '../lib/markdown';
import MarkdownPreview from '../components/MarkdownPreview';
import type { Certification, Question, Scenario } from '../types';
import './learner.css';

type Review = 'correct' | 'wrong';
const answerIds = (q: Question) => q.content.answer?.optionIds ?? [];
const shuffle = <T,>(xs: T[]) => [...xs].sort(() => Math.random() - 0.5);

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

  useEffect(() => { api('/certifications').then(r => setCerts(r.data.items)).catch(e => setMessage(e.message)).finally(() => setLoading(false)); }, []);
  useEffect(() => { try { setReviews(JSON.parse(localStorage.getItem('learner-review-status-v1') || '{}')); } catch {} }, []);
  useEffect(() => { try { localStorage.setItem('learner-review-status-v1', JSON.stringify(reviews)); } catch {} }, [reviews]);
  useEffect(() => { if (selected) api(`/scenarios?certificationId=${selected.id}`).then(r => setScenarios(r.data.items)).catch(e => setMessage(e.message)); }, [selected]);

  const start = async (cert: Certification) => { setLoading(true); try { const all = await loadQuestionPages<Question>(async page => (await api(`/questions?certificationId=${cert.id}&page=${page}&pageSize=100`)).data); setSelected(cert); setQuestions(all); setPicker(true); } catch (e) { setMessage((e as Error).message); } finally { setLoading(false); } };
  const begin = (n: number, random: boolean) => { const items = questions.slice(n * 50, n * 50 + 50); setExam(random ? shuffle(items) : items); setIndex(0); setAnswers({}); setSubmitted({}); setMode(null); setPicker(false); };
  const q = exam[index];
  if (loading) return <main className="learner-shell"><p>Loading study data...</p></main>;
  if (!selected) return <main className="learner-shell"><header className="learner-hero"><span>QUESTION BANK</span><h1>Choose a certification</h1><p>Select a question bank to start studying.</p></header>{message && <p className="learner-error">{message}</p>}<div className="cert-grid">{certs.map(c => <button className="cert-card" key={c.id} onClick={() => void start(c)}><b>{c.code}</b><strong>{c.name}</strong><small>{c.version}</small></button>)}</div></main>;
  if (picker || !exam.length) { const count = Math.ceil(questions.length / 50); return <main className="learner-shell"><header className="learner-hero"><span>{selected.code} - QUESTION BANK</span><h1>Choose a deck</h1><p>{questions.length} questions available.</p></header><div className="cert-grid">{Array.from({ length: count }, (_, n) => <button className="cert-card" key={n} onClick={() => setMode(n)}><b>Deck {n + 1}</b><strong>Questions {n * 50 + 1} - {Math.min((n + 1) * 50, questions.length)}</strong></button>)}</div>{mode !== null && <div className="modal"><div className="mode-dialog"><h2>Choose mode</h2><div className="mode-actions"><button onClick={() => begin(mode, false)}>In order</button><button onClick={() => begin(mode, true)}>Shuffle</button></div></div></div>}<button className="ghost" onClick={() => setSelected(null)}>Back</button></main>; }
  if (!q) return <main className="learner-shell"><section className="result-card"><span>DECK COMPLETE</span><h1>Done</h1><button onClick={() => { setExam(shuffle(exam)); setIndex(0); setAnswers({}); setSubmitted({}); }}>Retry deck</button><button className="ghost" onClick={() => setExam([])}>Choose another deck</button></section></main>;
  const choices = q.content.interaction?.options ?? [];
  const chosen = answers[q.id] ?? [];
  const checked = !!submitted[q.id];
  const gradable = choices.length > 0 && answerIds(q).length > 0;
  const correct = chosen.length === answerIds(q).length && chosen.every(x => answerIds(q).includes(x));
  const multiple = answerIds(q).length > 1 || q.type === 'multiple_choice';
  const choose = (id: string) => { if (checked) return; const next = multiple ? (chosen.includes(id) ? chosen.filter(x => x !== id) : [...chosen, id]) : [id]; setAnswers(a => ({ ...a, [q.id]: next })); if (!multiple) setSubmitted(s => ({ ...s, [q.id]: true })); };
  const mark = (value: Review) => setReviews(s => ({ ...s, [q.id]: s[q.id] === value ? undefined as never : value }));
  const scenario = scenarios.find(s => s.id === q.scenarioId);
  return <main className="learner-shell"><header className="learner-top"><button className="brand" onClick={() => setPicker(true)}>Back</button><span>Question {index + 1}/{exam.length}</span><button className="ghost" onClick={() => setPicker(true)}>Exit</button></header><div className="progress"><i style={{ width: `${Math.round(Object.keys(submitted).length / exam.length * 100)}%` }} /></div><section className="exam-layout"><aside className="study-sidebar"><h2>Progress</h2><nav className="question-map">{exam.map((item, i) => <button key={item.id} className={`${i === index ? 'active ' : ''}${reviews[item.id] === 'wrong' ? 'wrong' : reviews[item.id] === 'correct' ? 'review-correct' : submitted[item.id] ? 'answered' : ''}`} onClick={() => setIndex(i)}>{i + 1}</button>)}</nav></aside><article className="exam-card"><nav className="exam-actions"><button className="ghost" disabled={!index} onClick={() => setIndex(index - 1)}>Previous</button>{!checked && (multiple || !choices.length) && <button disabled={choices.length > 0 && !chosen.length} onClick={() => setSubmitted(s => ({ ...s, [q.id]: true }))}>{choices.length ? 'Check answer' : 'Show answer'}</button>}<button onClick={() => setIndex(index < exam.length - 1 ? index + 1 : exam.length)}>Next</button></nav><div className="question-meta"><span>{q.type.replace('_', ' ')}</span><small>ID {q.externalId ?? q.id}</small></div>{scenario?.content.stem && <MarkdownPreview value={markdownText(scenario.content.stem)} />}<MarkdownPreview value={markdownText(q.content.stem)} /><div className="choice-list">{choices.map((choice, i) => { const picked = chosen.includes(choice.id); const right = answerIds(q).includes(choice.id); return <button key={choice.id} className={`choice ${picked ? 'chosen' : ''} ${checked && right ? 'right' : ''} ${checked && picked && !right ? 'wrong' : ''}`} disabled={checked} onClick={() => choose(choice.id)}><b>{picked ? '✓' : String.fromCharCode(65 + i)}</b><MarkdownPreview value={markdownText(choice.content)} /></button>; })}</div>{checked && <div className={`instant-result ${!gradable ? 'neutral' : correct ? 'ok' : 'bad'}`}><strong>{!gradable ? 'Answer / explanation' : correct ? 'Correct' : 'Not correct'}</strong>{q.content.explanation && <MarkdownPreview value={markdownText(q.content.explanation)} />}{!gradable && <div className="review-mark"><span>My answer was:</span><button className={reviews[q.id] === 'correct' ? 'selected' : ''} onClick={() => mark('correct')}>✓ Correct</button><button className={reviews[q.id] === 'wrong' ? 'selected' : ''} onClick={() => mark('wrong')}>✕ Wrong</button></div>}</div>}</article></section></main>;
}

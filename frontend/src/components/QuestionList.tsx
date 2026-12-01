import { t } from '../lib/i18n';
import { useMemo, useState } from 'react';
import type { Media, Question, Scenario } from '../types';
import { markdownText } from '../lib/markdown';
import MarkdownPreview from './MarkdownPreview';
import ScenarioEditor from './ScenarioEditor';
import './question-list.css';

type Props = {
  certificationName: string; questions: Question[]; scenarios: Scenario[]; uploading: boolean;
  onUpload: (file: File) => Promise<Media | null>;
  onUpdateScenario: (id: string, title: string, stem: string, images: Media[]) => Promise<boolean>;
  onDeleteScenario: (id: string) => Promise<void>; onEditQuestion: (question: Question) => void;
  onDeleteQuestion: (id: string) => Promise<void>; onAddChildQuestion: (scenarioId: string) => void;
};

function Answers({ question }: { question: Question }) {
  const { options, statements, items } = question.content.interaction ?? {};
  const entries = options ?? statements ?? items ?? [];
  const { optionIds = [], values = {}, orderedIds = [] } = question.content.answer ?? {};
  if (!entries.length) return null;
  return <div className="question-answers">{entries.map((entry, index) => {
    const truth = values[entry.id]; const order = orderedIds.indexOf(entry.id);
    const label = truth !== undefined ? (truth ? t('true') : t('false')) : order >= 0 ? `#${order + 1}` : optionIds.includes(entry.id) ? t('correct') : String.fromCharCode(65 + index);
    return <div className={`question-answer${optionIds.includes(entry.id) ? ' correct-answer' : ''}`} key={entry.id}><b>{label}</b><MarkdownPreview value={markdownText(entry.content)} /></div>;
  })}</div>;
}

export default function QuestionList({ certificationName, questions, scenarios, uploading, onUpload, onUpdateScenario, onDeleteScenario, onEditQuestion, onDeleteQuestion }: Props) {
  const [query, setQuery] = useState(''); const [viewing, setViewing] = useState<Question | null>(null); const [editingScenario, setEditingScenario] = useState<Scenario | null>(null);
  const filteredQuestions = useMemo(() => { const term = query.trim().toLocaleLowerCase(); if (!term) return questions; return questions.filter(q => [q.externalId, q.id, markdownText(q.content.stem), q.type].some(v => v?.toLocaleLowerCase().includes(term))); }, [questions, query]);
  const removeQuestion = (q: Question) => { if (window.confirm('Xóa câu hỏi này?')) void onDeleteQuestion(q.id); };
  return <>
    <section className="panel question-list-panel">
      <div className="question-list-heading"><div><p className="eyebrow">{t('bank')}</p><h2>{certificationName}</h2><p className="hint">Bấm vào câu hỏi để xem đầy đủ nội dung.</p></div><span className="question-count">{filteredQuestions.length}/{questions.length} câu</span></div>
      <label className="question-search"><span>Tìm câu hỏi</span><input value={query} onChange={e => setQuery(e.target.value)} placeholder="Nhập mã, name hoặc nội dung câu hỏi..." aria-label="Tìm câu hỏi" /></label>
      {filteredQuestions.length === 0 ? <p className="empty-state">Không tìm thấy câu hỏi phù hợp.</p> : <div className="question-table-wrap"><table className="question-table"><thead><tr><th>STT</th><th>Mã câu hỏi</th><th>Câu hỏi</th><th>Thao tác</th></tr></thead><tbody>{filteredQuestions.map((q, i) => <tr key={q.id}><td className="question-index">{i + 1}</td><td><code>{q.externalId || q.id.slice(0, 8)}</code></td><td><button type="button" className="question-title-button" onClick={() => setViewing(q)}><MarkdownPreview value={markdownText(q.content.stem)} /></button><small>{q.type} · {q.status}</small></td><td><div className="record-actions"><button type="button" className="secondary" onClick={() => onEditQuestion(q)}>{t('edit')}</button><button type="button" className="danger" onClick={() => removeQuestion(q)}>{t('delete')}</button></div></td></tr>)}</tbody></table></div>}
    </section>
    {viewing && <div className="modal" role="dialog" aria-modal="true" aria-label="Chi tiết câu hỏi"><div className="question-detail"><button type="button" className="close" onClick={() => setViewing(null)} aria-label="Đóng">×</button><small>{viewing.externalId || viewing.id} · {viewing.type} · {viewing.status}</small><h2>Câu hỏi</h2><MarkdownPreview value={markdownText(viewing.content.stem)} /><h3>Đáp án</h3><Answers question={viewing} />{markdownText(viewing.content.explanation) && <><h3>Giải thích</h3><MarkdownPreview value={markdownText(viewing.content.explanation)} /></>}<div className="record-actions"><button type="button" className="secondary" onClick={() => { setViewing(null); onEditQuestion(viewing); }}>{t('edit')}</button><button type="button" className="danger" onClick={() => { setViewing(null); removeQuestion(viewing); }}>{t('delete')}</button></div></div></div>}
    {editingScenario && <ScenarioEditor key={editingScenario.id} scenario={editingScenario} uploading={uploading} onUpload={onUpload} onSave={onUpdateScenario} onCancel={() => setEditingScenario(null)} />}
  </>;
}

import { useState } from 'react';
import type { Certification, Media, Question, Scenario } from '../types';
import QuestionComposer from './QuestionComposer';
import type { QuestionType } from './QuestionComposer';
import QuestionList from './QuestionList';

type Props = {
  onDeleteAllQuestions: () => Promise<void>;
  deletingAll: boolean;
  certification: Certification;
  scenarios: Scenario[];
  questions: Question[];
  uploading: boolean;
  onUpload: (file: File) => Promise<Media | null>;
  onCreateScenario: (title: string, stem: string, images: Media[]) => Promise<Scenario | null>;
  onCreateQuestion: (
    type: QuestionType,
    content: Record<string, unknown>,
    mediaIds: string[],
    scenarioId: string,
  ) => Promise<boolean>;
  onUpdateQuestion: (
    id: string,
    type: QuestionType,
    content: Record<string, unknown>,
    mediaIds: string[],
    scenarioId: string,
  ) => Promise<boolean>;
  onDeleteQuestion: (id: string) => Promise<void>;
  onUpdateScenario: (id: string, title: string, stem: string, images: Media[]) => Promise<boolean>;
  onDeleteScenario: (id: string) => Promise<void>;
};

export default function CertificationWorkspace({
  onDeleteAllQuestions,
  deletingAll,
  certification,
  scenarios,
  questions,
  uploading,
  onUpload,
  onCreateScenario,
  onCreateQuestion,
  onUpdateQuestion,
  onDeleteQuestion,
  onUpdateScenario,
  onDeleteScenario,
}: Props) {
  const [scenarioId, setScenarioId] = useState('');
  const [editingQuestion, setEditingQuestion] = useState<Question | null>(null);
  const createScenario = async (title: string, stem: string, images: Media[]) => {
    return onCreateScenario(title, stem, images);
  };
  const editQuestion = (question: Question) => {
    setScenarioId(question.scenarioId ?? '');
    setEditingQuestion(question);
    window.scrollTo({ top: 0, behavior: 'smooth' });
  };
  const addQuestionToScenario = (id: string) => {
    setEditingQuestion(null);
    setScenarioId(id);
    window.scrollTo({ top: 0, behavior: 'smooth' });
  };
  const cancelEdit = () => {
    setEditingQuestion(null);
    setScenarioId('');
  };
  const deleteScenario = async (id: string) => {
    await onDeleteScenario(id);
    if (scenarioId === id) setScenarioId('');
  };

  return (
    <>
      <QuestionComposer
        key={editingQuestion?.id ?? 'new'}
        uploading={uploading}
        scenarioId={scenarioId}
        scenarios={scenarios}
        question={editingQuestion ?? undefined}
        onScenarioChange={setScenarioId}
        onUpload={onUpload}
        onCreate={onCreateQuestion}
        onUpdate={onUpdateQuestion}
        onCreateScenario={createScenario}
        onCancelEdit={cancelEdit}
      />
      <button type="button" className="danger" disabled={deletingAll || questions.length === 0} onClick={() => void onDeleteAllQuestions()}>
        {deletingAll ? 'Đang xóa…' : `Xóa toàn bộ câu hỏi (${questions.length})`}
      </button>
      <QuestionList
        certificationName={certification.name}
        questions={questions}
        scenarios={scenarios}
        uploading={uploading}
        onUpload={onUpload}
        onUpdateScenario={onUpdateScenario}
        onDeleteScenario={deleteScenario}
        onEditQuestion={editQuestion}
        onDeleteQuestion={onDeleteQuestion}
        onAddChildQuestion={addQuestionToScenario}
      />
    </>
  );
}

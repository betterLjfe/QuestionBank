import { t } from '../lib/i18n';
import { useEffect, useState } from 'react';
import { api } from '../lib/api';
import { loadQuestionPages } from '../lib/pagedQuestions';
import { attachImages } from '../lib/markdown';
import type { CatalogItem, Certification, Media, Question, Scenario } from '../types';
import CertificationDashboard from '../components/CertificationDashboard';
import CertificationWorkspace from '../components/CertificationWorkspace';
import JsonImportCenter from '../components/JsonImportCenter';
import type { QuestionType } from '../components/QuestionComposer';
import { clearSession } from '../auth/auth';

export default function App() {
  const [catalog, setCatalog] = useState<CatalogItem[]>([]);
  const [certifications, setCertifications] = useState<Certification[]>([]);
  const [active, setActive] = useState<Certification | null>(null);
  const [showImport, setShowImport] = useState(false);
  const [scenarios, setScenarios] = useState<Scenario[]>([]);
  const [questions, setQuestions] = useState<Question[]>([]);
  const [message, setMessage] = useState('');
  const [uploading, setUploading] = useState(false);
  const [deletingAll, setDeletingAll] = useState(false);
  const [workspaceVersion, setWorkspaceVersion] = useState(0);

  const deleteAllQuestions = async () => {
    if (!active || deletingAll) return;
    const certification = active;
    if (!window.confirm(`Xóa toàn bộ câu hỏi trong ${certification.code}? Scenario và hình ảnh vẫn được giữ lại. Không có nút hoàn tác trong giao diện.`)) return;
    setDeletingAll(true);
    try {
      const result = await api(`/certifications/${certification.id}/questions`, { method: 'DELETE' });
      setQuestions([]);
      setWorkspaceVersion(value => value + 1);
      setMessage(`Đã xóa ${result.data.deletedQuestions} câu hỏi trong ${certification.code}.`);
      await openCertification(certification);
    } catch (error) {
      setMessage((error as Error).message);
    } finally {
      setDeletingAll(false);
    }
  };

  const loadBase = async () => {
    const [catalogResult, certificationResult] = await Promise.all([
      api('/certification-catalog'),
      api('/certifications'),
    ]);
    setCatalog(catalogResult.data.items);
    setCertifications(certificationResult.data.items);
  };

  const openCertification = async (certification: Certification) => {
    setActive(certification);
    const [scenarioResult, questionResult] = await Promise.all([
      api('/scenarios?certificationId=' + certification.id),
      loadQuestionPages<Question>(async page => (await api(`/questions?certificationId=${certification.id}&page=${page}&pageSize=100`)).data),
    ]);
    setScenarios(scenarioResult.data.items);
    setQuestions(questionResult);
  };

  useEffect(() => {
    loadBase().catch(error => setMessage((error as Error).message));
  }, []);

  const createCertification = async (certification: Omit<Certification, 'id'>) => {
    try {
      const result = await api('/certifications', {
        method: 'POST',
        body: JSON.stringify(certification),
      });
      setCertifications(current => [...current, result.data]);
      setMessage('Certification created. Open it from the dashboard to add questions.');
    } catch (error) {
      setMessage((error as Error).message);
    }
  };

  const deleteCertification = async (id: string) => {
    try {
      await api('/certifications/' + id, { method: 'DELETE' });
      setCertifications(current => current.filter(certification => certification.id !== id));
      setMessage('Certification deleted.');
    } catch (error) {
      setMessage((error as Error).message);
    }
  };

  const uploadMedia = async (file: File): Promise<Media | null> => {
    setUploading(true);
    try {
      const form = new FormData();
      form.append('file', file);
      const result = await api('/media', { method: 'POST', body: form });
      return result.data;
    } catch (error) {
      setMessage((error as Error).message);
      return null;
    } finally {
      setUploading(false);
    }
  };

  const createScenario = async (title: string, stem: string, images: Media[]) => {
    if (!active) return null;
    try {
      const result = await api('/scenarios', {
        method: 'POST',
        body: JSON.stringify({
          certificationId: active.id,
          title,
          kind: 'series',
          content: {
            stem: {
              format: 'markdown',
              text: stem + images.map(image => `\n\n![${image.displayName}](media://${image.id})`).join(''),
            },
          },
          mediaIds: images.map(image => image.id),
        }),
      });
      setScenarios(current => [result.data, ...current]);
      return result.data as Scenario;
    } catch (error) {
      setMessage((error as Error).message);
      return null;
    }
  };

  const createQuestion = async (
    type: QuestionType,
    content: Record<string, unknown>,
    mediaIds: string[],
    scenarioId: string,
  ) => {
    if (!active) return false;
    const position = scenarioId
      ? questions
        .filter(question => question.scenarioId === scenarioId)
        .reduce((highest, question) => Math.max(highest, question.position ?? -1), -1) + 1
      : null;
    try {
      await api('/questions', {
        method: 'POST',
        body: JSON.stringify({
          certificationId: active.id,
          type,
          content,
          mediaIds,
          source: {},
          scenarioId: scenarioId || null,
          position,
        }),
      });
      await openCertification(active);
      return true;
    } catch (error) {
      setMessage((error as Error).message);
      return false;
    }
  };

  const updateQuestion = async (
    id: string,
    type: QuestionType,
    content: Record<string, unknown>,
    mediaIds: string[],
    scenarioId: string,
  ) => {
    if (!active) return false;
    const question = questions.find(item => item.id === id);
    if (!question) {
      setMessage('Question no longer exists. Refresh and try again.');
      return false;
    }
    const position = scenarioId
      ? scenarioId === question.scenarioId
        ? question.position ?? 0
        : questions
          .filter(item => item.scenarioId === scenarioId)
          .reduce((highest, item) => Math.max(highest, item.position ?? -1), -1) + 1
      : null;
    try {
      const current = await api('/questions/' + id);
      if (!current.etag) throw new Error('Could not load question version. Refresh and try again.');
      await api('/questions/' + id, {
        method: 'PATCH',
        headers: { 'If-Match': current.etag },
        body: JSON.stringify({
          type,
          content,
          mediaIds,
          scenarioId: scenarioId || null,
          position,
        }),
      });
      await openCertification(active);
      return true;
    } catch (error) {
      setMessage((error as Error).message);
      return false;
    }
  };

  const deleteQuestion = async (id: string) => {
    try {
      await api('/questions/' + id, { method: 'DELETE' });
      if (active) await openCertification(active);
    } catch (error) {
      setMessage((error as Error).message);
    }
  };

  const updateScenario = async (id: string, title: string, stem: string, images: Media[]) => {
    try {
      await api('/scenarios/' + id, {
        method: 'PATCH',
        body: JSON.stringify({
          title,
          content: { stem: { format: 'markdown', text: attachImages(stem, images) } },
          mediaIds: images.map(image => image.id),
        }),
      });
      if (active) await openCertification(active);
      return true;
    } catch (error) {
      setMessage((error as Error).message);
      return false;
    }
  };

  const deleteScenario = async (id: string) => {
    try {
      await api('/scenarios/' + id, { method: 'DELETE' });
      if (active) await openCertification(active);
    } catch (error) {
      setMessage((error as Error).message);
    }
  };

  return (
    <main>
      <header>
        <div>
          <p className="eyebrow">{t('bank')}</p>
          <h1>{showImport ? 'JSON Import Center' : active ? active.name : 'Dashboard'}</h1>
          <p>
            {showImport
              ? 'Preview and import question batches from canonical JSON.'
              : active
                ? 'Create questions, images and Series Scenarios.'
                : 'Create a certification or open an existing question bank.'}
          </p>
        </div>
        {showImport ? (
          <button className="secondary" onClick={() => setShowImport(false)}>← Back</button>
        ) : active ? (
          <div className="app-header-actions">
            <button className="secondary" onClick={() => setShowImport(true)}>JSON Import</button>
            <button className="secondary" onClick={() => setActive(null)}>← Dashboard</button>
          </div>
        ) : (
          <div className="app-header-actions">
            <button className="secondary" onClick={() => setShowImport(true)}>JSON Import</button>
            <button className="secondary" onClick={() => loadBase().catch(error => setMessage((error as Error).message))}>
              Refresh
            </button>
            <button className="secondary" onClick={() => { clearSession(); location.reload(); }}>Đăng xuất</button>
          </div>
        )}
      </header>
      {message && <p className="notice">{message}</p>}
      {showImport ? (
        <JsonImportCenter certifications={certifications} />
      ) : active ? (
        <CertificationWorkspace
          key={`${active.id}-${workspaceVersion}`}
          certification={active}
          scenarios={scenarios}
          questions={questions}
          uploading={uploading}
          onUpload={uploadMedia}
          onCreateScenario={createScenario}
          onCreateQuestion={createQuestion}
          onUpdateQuestion={updateQuestion}
          onDeleteQuestion={deleteQuestion}
          onUpdateScenario={updateScenario}
          onDeleteScenario={deleteScenario}
          onDeleteAllQuestions={deleteAllQuestions}
          deletingAll={deletingAll}
        />
      ) : (
        <CertificationDashboard
          catalog={catalog}
          certifications={certifications}
          onCreateCertification={createCertification}
          onOpenCertification={openCertification}
          onDeleteCertification={deleteCertification}
        />
      )}
    </main>
  );
}

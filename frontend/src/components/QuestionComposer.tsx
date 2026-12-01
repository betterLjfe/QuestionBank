import { t } from '../lib/i18n';
import { useState } from 'react';
import type { Media, Option, Question, Scenario } from '../types';
import { attachImages, extractImages, markdownText } from '../lib/markdown';
import ImageAttachments from './ImageAttachments';
import MarkdownPreview from './MarkdownPreview';
import './question-composer.css';

export type QuestionType =
  | 'single_choice'
  | 'multiple_choice'
  | 'true_false'
  | 'ordering'
  | 'series_scenario';

type Props = {
  uploading: boolean;
  scenarioId: string;
  scenarios: Scenario[];
  question?: Question;
  onScenarioChange: (scenarioId: string) => void;
  onUpload: (file: File) => Promise<Media | null>;
  onCreate: (
    type: QuestionType,
    content: Record<string, unknown>,
    mediaIds: string[],
    scenarioId: string,
  ) => Promise<boolean>;
  onUpdate?: (
    id: string,
    type: QuestionType,
    content: Record<string, unknown>,
    mediaIds: string[],
    scenarioId: string,
  ) => Promise<boolean>;
  onCreateScenario: (title: string, stem: string, images: Media[]) => Promise<Scenario | null>;
  onCancelEdit?: () => void;
};

const questionTypes: Array<[QuestionType, string]> = [
  ['single_choice', 'One answer'],
  ['multiple_choice', 'Multiple answers'],
  ['true_false', 'True / False'],
  ['ordering', 'Ordering'],
  ['series_scenario', 'Series Scenario'],
];

const editableTypes: QuestionType[] = ['single_choice', 'multiple_choice', 'true_false', 'ordering'];

const emptyOptions = (): Option[] => [
  { id: 'a', text: '', images: [] },
  { id: 'b', text: '', images: [] },
];

function isQuestionType(value: string): value is QuestionType {
  return questionTypes.some(([type]) => type === value);
}

function initialQuestion(question?: Question) {
  const rawType = question?.type === 'yes_no' ? 'true_false' : question?.type ?? 'single_choice';
  const type = isQuestionType(rawType) ? rawType : 'single_choice';
  const interaction = question?.content.interaction;
  const entries = type === 'true_false'
    ? interaction?.statements
    : type === 'ordering'
      ? interaction?.items
      : interaction?.options;
  const options = entries?.map(entry => {
    const parsed = extractImages(entry.content);
    return { id: entry.id, text: parsed.text, images: parsed.images };
  }) ?? emptyOptions();
  const stem = extractImages(question?.content.stem);
  const values = question?.content.answer?.values ?? {};

  return {
    type,
    stem: stem.text,
    stemImages: stem.images,
    options,
    correct: question?.content.answer?.optionIds ?? ['a'],
    truthValues: Object.fromEntries(options.map(option => [option.id, values[option.id] ?? false])),
    explanation: markdownText(question?.content.explanation),
  };
}

export default function QuestionComposer({
  uploading,
  scenarioId,
  scenarios,
  question,
  onScenarioChange,
  onUpload,
  onCreate,
  onUpdate,
  onCreateScenario,
  onCancelEdit,
}: Props) {
  const initial = initialQuestion(question);
  const [type, setType] = useState<QuestionType>(initial.type);
  const [stem, setStem] = useState(initial.stem);
  const [stemImages, setStemImages] = useState<Media[]>(initial.stemImages);
  const [options, setOptions] = useState<Option[]>(initial.options);
  const [correct, setCorrect] = useState<string[]>(initial.correct);
  const [truthValues, setTruthValues] = useState<Record<string, boolean>>(initial.truthValues);
  const [explanation, setExplanation] = useState(initial.explanation);
  const [seriesTitle, setSeriesTitle] = useState('');
  const [seriesStem, setSeriesStem] = useState('');
  const [seriesImages, setSeriesImages] = useState<Media[]>([]);

  const shownTypes = question
    ? questionTypes.filter(([value]) => editableTypes.includes(value))
    : questionTypes;
  const tags = (
    <fieldset className="question-types">
      <legend>{t('questionType')}</legend>
      {shownTypes.map(([value, label]) => (
        <button
          type="button"
          className={type === value ? 'selected' : ''}
          key={value}
          onClick={() => {
            setType(value);
            if (value !== 'multiple_choice') setCorrect(current => [current[0] ?? 'a']);
          }}
        >
          {label}
        </button>
      ))}
    </fieldset>
  );

  const setOption = (id: string, patch: Partial<Option>) =>
    setOptions(current => current.map(option => option.id === id ? { ...option, ...patch } : option));

  const toggleCorrect = (id: string) => setCorrect(current =>
    type === 'multiple_choice'
      ? current.includes(id) ? current.filter(value => value !== id) : [...current, id]
      : [id],
  );

  const moveOption = (index: number, direction: -1 | 1) => setOptions(current => {
    const target = index + direction;
    if (target < 0 || target >= current.length) return current;
    const moved = [...current];
    [moved[index], moved[target]] = [moved[target], moved[index]];
    return moved;
  });

  const submitScenario = async (event: React.FormEvent) => {
    event.preventDefault();
    const created = await onCreateScenario(seriesTitle, seriesStem, seriesImages);
    if (created) {
      setSeriesTitle('');
      setSeriesStem('');
      setSeriesImages([]);
      setType('single_choice');
    }
  };

  const submitQuestion = async (event: React.FormEvent) => {
    event.preventDefault();
    const choices = options.map(option => ({
      id: option.id,
      content: { format: 'markdown', text: attachImages(option.text, option.images) },
    }));
    const interaction = type === 'ordering'
      ? { items: choices }
      : type === 'true_false'
        ? { statements: choices }
        : { options: choices };
    const answer = type === 'ordering'
      ? { orderedIds: options.map(option => option.id) }
      : type === 'true_false'
        ? { values: Object.fromEntries(options.map(option => [option.id, truthValues[option.id] ?? false])) }
        : { optionIds: correct };
    const content = {
      stem: { format: 'markdown', text: attachImages(stem, stemImages) },
      explanation: { format: 'markdown', text: explanation },
      interaction,
      answer,
    };
    const mediaIds = [...stemImages, ...options.flatMap(option => option.images)]
      .map(image => image.id);
    const saved = question
      ? await onUpdate?.(question.id, type, content, mediaIds, scenarioId)
      : await onCreate(type, content, mediaIds, scenarioId);

    if (saved && question) onCancelEdit?.();
    if (saved && !question) {
      setStem('');
      setStemImages([]);
      setOptions(emptyOptions());
      setCorrect(['a']);
      setTruthValues({ a: false, b: false });
      setExplanation('');
    }
  };

  if (type === 'series_scenario' && !question) {
    return (
      <section className="panel editor">
        <h2>{t('addQuestion')}</h2>
        <form onSubmit={submitScenario}>
          {tags}
          <p className="hint">Create the shared case here; it will be selected for new child questions.</p>
          <input required placeholder="Series Scenario title" value={seriesTitle} onChange={event => setSeriesTitle(event.target.value)} />
          <textarea required placeholder="Shared case text" value={seriesStem} onChange={event => setSeriesStem(event.target.value)} />
          <ImageAttachments
            label="Add Series Scenario image"
            images={seriesImages}
            uploading={uploading}
            onUpload={onUpload}
            onChange={setSeriesImages}
          />
          <button disabled={uploading}>{t('createScenario')}</button>
        </form>
      </section>
    );
  }

  return (
    <>
      <section className="panel editor">
        <h2>{question ? 'Edit question' : t('addQuestion')}</h2>
        <form onSubmit={submitQuestion}>
          {tags}
          {scenarioId ? (
            <div className="scenario-assignment">
              <span>
                Adding to: {scenarios.find(scenario => scenario.id === scenarioId)?.title ?? 'Scenario'}
              </span>
              <button type="button" className="secondary" onClick={() => onScenarioChange('')}>
                Make standalone
              </button>
            </div>
          ) : <p className="hint">{t('standalone')}</p>}
          <textarea required placeholder="Question text" value={stem} onChange={event => setStem(event.target.value)} />
          <ImageAttachments
            label="Add question image"
            images={stemImages}
            uploading={uploading}
            onUpload={onUpload}
            onChange={setStemImages}
          />
          <h3>
            {type === 'ordering' ? 'Items in correct order' : type === 'true_false' ? 'Statements' : 'Answers'}
          </h3>
          <div className="options">
            {options.map((option, index) => (
              <div className="answer" key={option.id}>
                {type === 'ordering' ? (
                  <div className="order-controls">
                    <b>#{index + 1}</b>
                    <button type="button" disabled={index === 0} onClick={() => moveOption(index, -1)}>↑</button>
                    <button
                      type="button"
                      disabled={index === options.length - 1}
                      onClick={() => moveOption(index, 1)}
                    >
                      ↓
                    </button>
                  </div>
                ) : type === 'true_false' ? (
                  <label>
                    Correct value
                    <select
                      value={truthValues[option.id] ? 'true' : 'false'}
                      onChange={event => setTruthValues(current => ({
                        ...current,
                        [option.id]: event.target.value === 'true',
                      }))}
                    >
                      <option value="true">{t('true')}</option>
                      <option value="false">{t('false')}</option>
                    </select>
                  </label>
                ) : (
                  <label className="correct">
                    <input
                      type={type === 'multiple_choice' ? 'checkbox' : 'radio'}
                      name="correct"
                      checked={correct.includes(option.id)}
                      onChange={() => toggleCorrect(option.id)}
                    />
                    Correct
                  </label>
                )}
                <input
                  required
                  placeholder={
                    type === 'ordering'
                      ? `Item ${index + 1}`
                      : type === 'true_false'
                        ? `Statement ${index + 1}`
                        : `Answer ${option.id.toUpperCase()}`
                  }
                  value={option.text}
                  onChange={event => setOption(option.id, { text: event.target.value })}
                />
                <ImageAttachments
                  label="Add image"
                  images={option.images}
                  uploading={uploading}
                  onUpload={onUpload}
                  onChange={images => setOption(option.id, { images })}
                />
              </div>
            ))}
          </div>
          <button
            type="button"
            className="secondary"
            onClick={() => {
              const id = String.fromCharCode(97 + options.length);
              setOptions(current => [...current, { id, text: '', images: [] }]);
              if (type === 'true_false') setTruthValues(current => ({ ...current, [id]: false }));
            }}
          >
            Add {type === 'ordering' ? 'item' : type === 'true_false' ? 'statement' : 'another answer'}
          </button>
          <textarea
            placeholder="Explanation (optional)"
            value={explanation}
            onChange={event => setExplanation(event.target.value)}
          />
          <div className="editor-actions">
            {question && (
              <button type="button" className="secondary" onClick={onCancelEdit}>{t('cancel')}</button>
            )}
            <button disabled={uploading || (type !== 'true_false' && correct.length === 0)}>
              {question ? 'Save changes' : 'Save draft'}
            </button>
          </div>
        </form>
      </section>
      {!question && (
        <section className="panel">
          <h2>{t('preview')}</h2>
          <MarkdownPreview value={attachImages(stem, stemImages)} />
        </section>
      )}
    </>
  );
}

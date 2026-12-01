import { t } from '../lib/i18n';
import { useState } from 'react';
import type { Media, Scenario } from '../types';
import { extractImages } from '../lib/markdown';
import ImageAttachments from './ImageAttachments';

type Props = {
  scenario: Scenario;
  uploading: boolean;
  onUpload: (file: File) => Promise<Media | null>;
  onSave: (id: string, title: string, stem: string, images: Media[]) => Promise<boolean>;
  onCancel: () => void;
};

export default function ScenarioEditor({ scenario, uploading, onUpload, onSave, onCancel }: Props) {
  const initialStem = extractImages(scenario.content?.stem);
  const [title, setTitle] = useState(scenario.title);
  const [stem, setStem] = useState(initialStem.text);
  const [images, setImages] = useState(initialStem.images);

  const submit = async (event: React.FormEvent) => {
    event.preventDefault();
    if (await onSave(scenario.id, title, stem, images)) onCancel();
  };

  return (
    <div className="modal" role="dialog" aria-modal="true" aria-labelledby="edit-scenario-title">
      <div className="question-detail">
        <button type="button" className="close" onClick={onCancel}>×</button>
        <h2 id="edit-scenario-title">{t('editScenario')}</h2>
        <form onSubmit={submit}>
          <input required value={title} onChange={event => setTitle(event.target.value)} />
          <textarea required value={stem} onChange={event => setStem(event.target.value)} />
          <ImageAttachments
            label="Add scenario image"
            images={images}
            uploading={uploading}
            onUpload={onUpload}
            onChange={setImages}
          />
          <div className="editor-actions">
            <button type="button" className="secondary" onClick={onCancel}>{t('cancel')}</button>
            <button disabled={uploading}>{t('saveScenario')}</button>
          </div>
        </form>
      </div>
    </div>
  );
}

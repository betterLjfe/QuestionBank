import { t } from '../lib/i18n';
import { useState } from 'react';
import type { Media } from '../types';
import ImageAttachments from './ImageAttachments';

type Props = {
  uploading: boolean;
  onUpload: (file: File) => Promise<Media | null>;
  onCreate: (title: string, stem: string, images: Media[]) => Promise<unknown>;
};

export default function ScenarioForm({ uploading, onUpload, onCreate }: Props) {
  const [title, setTitle] = useState('');
  const [stem, setStem] = useState('');
  const [images, setImages] = useState<Media[]>([]);

  const submit = async (event: React.FormEvent) => {
    event.preventDefault();
    const scenario = await onCreate(title, stem, images);
    if (scenario) {
      setTitle('');
      setStem('');
      setImages([]);
    }
  };

  return (
    <div className="panel">
      <h2>{t('newScenario')}</h2>
      <p className="hint">{t('scenarioHint')}</p>
      <form onSubmit={submit}>
        <input required placeholder="Scenario title" value={title} onChange={event => setTitle(event.target.value)} />
        <textarea required placeholder="Shared scenario text" value={stem} onChange={event => setStem(event.target.value)} />
        <ImageAttachments
          label="Add scenario image"
          images={images}
          uploading={uploading}
          onUpload={onUpload}
          onChange={setImages}
        />
        <button disabled={uploading}>{t('createScenario')}</button>
      </form>
    </div>
  );
}

import { mediaUrl } from '../lib/api';
import type { Media } from '../types';

type Props = {
  label: string;
  imageUrl?: (id: string) => string;
  accept?: string;
  images: Media[];
  uploading: boolean;
  onUpload: (file: File) => Promise<Media | null>;
  onChange: (images: Media[]) => void;
};

export default function ImageAttachments({
  label,
  imageUrl = mediaUrl,
  accept = "image/png,image/jpeg,image/gif,image/webp",
  images,
  uploading,
  onUpload,
  onChange,
}: Props) {
  const addImage = async (file: File | undefined) => {
    if (!file) return;
    const image = await onUpload(file);
    if (image) onChange([...images, image]);
  };

  return (
    <>
      <label className="image-input">
        {label}
        <input
          type="file"
          accept={accept}
          disabled={uploading}
          onChange={event => {
            void addImage(event.target.files?.[0]);
            event.target.value = '';
          }}
        />
      </label>
      <div className="image-strip">
        {images.map(image => (
          <figure key={image.id}>
            <img src={imageUrl(image.id)} alt={image.displayName} />
            <button type="button" disabled={uploading} onClick={() => onChange(images.filter(item => item.id !== image.id))}>
              Remove
            </button>
          </figure>
        ))}
      </div>
    </>
  );
}

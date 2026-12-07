import { useRef, useState } from 'react';
import { ImagePlus, UploadCloud, X } from 'lucide-react';
import type { Media } from '../types';
import ZoomableImage from '../components/ZoomableImage';
import './note-image-picker.css';

type Props = {
  images: Media[];
  uploading: boolean;
  imageUrl: (id: string) => string;
  onUpload: (file: File) => Promise<Media | null>;
  onChange: (images: Media[]) => void;
};

export default function NoteImagePicker({ images, uploading, imageUrl, onUpload, onChange }: Props) {
  const input = useRef<HTMLInputElement>(null);
  const processing = useRef(false);
  const dragDepth = useRef(0);
  const [dragging, setDragging] = useState(false);
  const [adding, setAdding] = useState(false);
  const [error, setError] = useState('');
  const disabled = uploading || adding;

  async function addFiles(files: File[]) {
    if (uploading || processing.current || !files.length) return;
    setError('');
    if (images.length + files.length > 5) {
      setError('Mỗi ghi chú có tối đa 5 ảnh. Hãy chọn ít ảnh hơn.'); return;
    }
    if (files.some(file => !['image/png', 'image/jpeg', 'image/gif', 'image/svg+xml'].includes(file.type))) {
      setError('Chỉ nhận ảnh PNG, JPG, GIF hoặc SVG.'); return;
    }
    if (files.some(file => !file.size || file.size > 5 * 1024 * 1024)) {
      setError('Mỗi ảnh phải có dữ liệu và không vượt quá 5 MB.'); return;
    }
    processing.current = true; setAdding(true);
    const next = [...images];
    try {
      for (const file of files) {
        const image = await onUpload(file);
        if (image) next.push(image);
      }
    } catch {
      setError('Không thể thêm ảnh. Vui lòng thử lại.');
    } finally {
      onChange(next); processing.current = false; setAdding(false);
    }
  }

  return <div className="note-image-picker">
    <div className={`note-image-dropzone${dragging ? ' is-dragging' : ''}${disabled ? ' is-disabled' : ''}`}
      onDragEnter={event => {
        event.preventDefault(); event.stopPropagation();
        if (event.dataTransfer.types.includes('Files')) { dragDepth.current++; if (!disabled) setDragging(true); }
      }}
      onDragOver={event => { event.preventDefault(); event.stopPropagation(); event.dataTransfer.dropEffect = disabled ? 'none' : 'copy'; }}
      onDragLeave={event => {
        event.preventDefault(); event.stopPropagation();
        dragDepth.current = Math.max(0, dragDepth.current - 1);
        if (!dragDepth.current) setDragging(false);
      }}
      onDrop={event => {
        event.preventDefault(); event.stopPropagation(); dragDepth.current = 0; setDragging(false);
        void addFiles(Array.from(event.dataTransfer.files));
      }}>
      <span className="note-upload-icon"><UploadCloud size={26} aria-hidden="true" /></span>
      <div className="note-upload-copy">
        <strong>{dragging ? 'Thả ảnh vào đây' : 'Kéo thả ảnh vào đây'}</strong>
        <span>PNG, JPG, GIF, SVG · Tối đa 5 MB/ảnh · {images.length}/5 ảnh</span>
        <small>Ảnh sẽ được tải lên khi bạn bấm Lưu.</small>
      </div>
      <button type="button" className="secondary note-select-files" disabled={disabled || images.length >= 5}
        onClick={() => input.current?.click()}>
        <ImagePlus size={18} aria-hidden="true" />{adding ? 'Đang thêm…' : 'Chọn ảnh từ máy'}
      </button>
      <input ref={input} type="file" hidden multiple accept="image/png,image/jpeg,image/gif,image/svg+xml" disabled={disabled}
        aria-label="Chọn ảnh ghi chú" onChange={event => {
          const files = Array.from(event.target.files ?? []); event.target.value = ''; void addFiles(files);
        }} />
    </div>
    {error && <p className="note-upload-error" role="alert">{error}</p>}
    {!!images.length && <div className="note-image-previews">
      {images.map(image => <figure key={image.id}>
        <ZoomableImage src={imageUrl(image.id)} alt={image.displayName} />
        <figcaption title={image.displayName}>{image.displayName}</figcaption>
        <button type="button" disabled={disabled} aria-label={`Xóa ảnh ${image.displayName}`}
          onClick={() => onChange(images.filter(item => item.id !== image.id))}><X size={16} aria-hidden="true" /></button>
      </figure>)}
    </div>}
  </div>;
}

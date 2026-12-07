import { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import './zoomable-image.css';

export default function ZoomableImage({ src, alt }: { src?: string; alt: string }) {
  const [open, setOpen] = useState(false);
  const [zoom, setZoom] = useState(1);
  const dialog = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    if (!open) return;
    const element = dialog.current!;
    element.showModal();
    const previous = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    return () => { element.close(); document.body.style.overflow = previous; };
  }, [open]);
  return <>
    <button type="button" className="image-zoom-trigger" disabled={!src} aria-label={`Phóng to ${alt || 'ảnh ghi chú'}`} onClick={event => { event.preventDefault(); setZoom(1); setOpen(true); }}>
      <img src={src} alt={alt} />
    </button>
    {open && createPortal(<dialog ref={dialog} className="note-image-dialog" aria-label="Ảnh ghi chú phóng to" onCancel={() => setOpen(false)} onClick={event => { if (event.target === event.currentTarget) setOpen(false); }}>
      <div className="image-zoom-toolbar">
        <button type="button" disabled={zoom <= 1} onClick={() => setZoom(value => Math.max(1, value - 0.5))} aria-label="Thu nhỏ ảnh">−</button>
        <span aria-live="polite">{Math.round(zoom * 100)}%</span>
        <button type="button" disabled={zoom >= 4} onClick={() => setZoom(value => Math.min(4, value + 0.5))} aria-label="Phóng to ảnh">+</button>
        <button type="button" onClick={() => setZoom(1)}>Vừa màn hình</button>
        <button type="button" autoFocus onClick={() => setOpen(false)}>Đóng</button>
      </div>
      <div className="image-zoom-viewport"><img src={src} alt={alt} style={{ width: `${zoom * 100}%`, maxHeight: zoom === 1 ? '75dvh' : 'none' }} /></div>
    </dialog>, document.body)}
  </>;
}

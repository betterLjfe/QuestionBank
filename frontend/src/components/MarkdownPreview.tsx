import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import { markdownUrl } from '../lib/markdownUrl';
import type { ReactNode } from 'react';

export default function MarkdownPreview({ value, renderImage }: { value: string; renderImage?: (src: string | undefined, alt: string) => ReactNode }) {
  return (
    <div className="preview">
      <ReactMarkdown
        remarkPlugins={[remarkGfm]}
        urlTransform={markdownUrl}
        components={{
          img: ({ src, alt }) => (
            renderImage ? renderImage(src, alt ?? '') : <img src={src} alt={alt ?? ''} />
          ),
        }}
      >
        {value}
      </ReactMarkdown>
    </div>
  );
}

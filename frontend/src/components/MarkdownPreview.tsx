import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import { markdownUrl } from '../lib/markdownUrl';

export default function MarkdownPreview({ value }: { value: string }) {
  return (
    <div className="preview">
      <ReactMarkdown
        remarkPlugins={[remarkGfm]}
        urlTransform={markdownUrl}
        components={{
          img: ({ src, alt }) => (
            <img src={src} alt={alt ?? ''} />
          ),
        }}
      >
        {value}
      </ReactMarkdown>
    </div>
  );
}

import { defaultUrlTransform } from 'react-markdown';

export function markdownUrl(url: string, key: string): string {
  if (key === 'src') {
    const match = /^media:\/\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i.exec(url);
    if (match) return `/api/v1/media/${match[1]}/content`;
  }
  return defaultUrlTransform(url);
}

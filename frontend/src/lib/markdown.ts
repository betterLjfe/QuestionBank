import type { Media } from '../types';

export const markdownText = (value: unknown) =>
  typeof value === 'string' ? value : (value as { text?: string } | undefined)?.text ?? '';

export const attachImages = (body: string, images: Media[]) =>
  body + images.map(image => `\n\n![${image.displayName}](media://${image.id})`).join('');

export const extractImages = (value: unknown) => {
  const images: Media[] = [];
  const text = markdownText(value).replace(/!\[([^\]]*)\]\(media:\/\/([^)]+)\)/g, (_match, displayName, id) => {
    images.push({ id, displayName });
    return '';
  });
  return { text: text.trim(), images };
};

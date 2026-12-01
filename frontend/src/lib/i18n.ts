import vi from '../../../backend/src/main/resources/i18n/vi.json';
import en from '../../../backend/src/main/resources/i18n/en.json';

export type Language = 'vi' | 'en';
export const language: Language = localStorage.getItem('language') === 'en' ? 'en' : 'vi';
export const t = (key: keyof typeof vi): string => ({ vi, en })[language][key];
export function setLanguage(value: Language) {
  localStorage.setItem('language', value);
  location.reload();
}
document.documentElement.lang = language;

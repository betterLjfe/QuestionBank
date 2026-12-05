import { getSession, redirectToLogin } from '../auth/auth';
import { language, t } from './i18n';

export const api = async (path: string, options: RequestInit = {}) => {
  const isForm = options.body instanceof FormData;
  const token = getSession();
  const response = await fetch('/api/v1' + path, {
    ...options,
    headers: { 'Accept-Language': language, ...(isForm ? {} : { 'Content-Type': 'application/json' }), ...(token ? { Authorization: `Bearer ${token}` } : {}), ...options.headers },
  });
  if (response.status === 401) {
    redirectToLogin();
    throw new Error('Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.');
  }
  const data = await response.json();
  if (!response.ok) throw new Error(data.message ?? t('requestFailed'));
  return { data, etag: response.headers.get('ETag') };
};

export const mediaUrl = (id: string) => `/api/v1/media/${id}/content`;

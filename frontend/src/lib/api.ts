import { getSession } from '../auth/auth';

export const api = async (path: string, options: RequestInit = {}) => {
  const isForm = options.body instanceof FormData;
  const token = getSession();
  const response = await fetch('/api/v1' + path, {
    ...options,
    headers: { ...(isForm ? {} : { 'Content-Type': 'application/json' }), ...(token ? { Authorization: `Bearer ${token}` } : {}), ...options.headers },
  });
  const data = await response.json();
  if (!response.ok) throw new Error(data.message ?? 'Request failed');
  return { data, etag: response.headers.get('ETag') };
};

export const mediaUrl = (id: string) => `/api/v1/media/${id}/content`;

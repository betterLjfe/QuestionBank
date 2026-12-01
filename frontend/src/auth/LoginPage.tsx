import { t } from '../lib/i18n';
import { FormEvent, useState } from 'react';
import { saveSession } from './auth';
// @ts-ignore -- CSS is loaded by the bundler; TypeScript does not resolve it.
import './login.css';

type Props = { onSuccess: () => void };

export default function LoginPage({ onSuccess }: Props) {
  const [username, setUsername] = useState('admin');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(false);

  const submit = async (event: FormEvent) => {
    event.preventDefault(); setLoading(true); setError('');
    try {
      const response = await fetch('/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username, password }) });
      const data = await response.json();
      if (!response.ok) throw new Error(data.message || 'Đăng nhập thất bại.');
      saveSession(data.token); onSuccess();
    } catch (e) { setError((e as Error).message); } finally { setLoading(false); }
  };

  return <main className="login-page"><form className="login-card" onSubmit={submit}>
    <p className="eyebrow">{t('bank')}</p><h1>{t('login')}</h1><p>Đăng nhập để quản lý ngân hàng câu hỏi.</p>
    <label>Tài khoản<input value={username} onChange={e => setUsername(e.target.value)} autoComplete="username" required /></label>
    <label>Mật khẩu<input type="password" value={password} onChange={e => setPassword(e.target.value)} autoComplete="current-password" required /></label>
    {error && <p className="login-error">{error}</p>}
    <button type="submit" disabled={loading}>{loading ? 'Đang đăng nhập…' : 'Đăng nhập'}</button>
  </form></main>;
}

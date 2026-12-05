import { createRoot } from 'react-dom/client';
import AdminApp from './admin/AdminApp';
import './styles/app.css';
import LearnerApp from './learner/LearnerApp';
import LoginPage from './auth/LoginPage';
import { getSession, redirectToLogin } from './auth/auth';

const root = createRoot(document.getElementById('root')!);
if (location.pathname.startsWith('/learn')) root.render(<LearnerApp />);
else {
  const renderAdmin = async () => {
    if (!getSession()) {
      if (location.pathname !== '/login') return redirectToLogin();
      root.render(<LoginPage onSuccess={() => { location.replace('/'); }} />);
      return;
    }
    root.render(<main role="status">Đang kiểm tra đăng nhập…</main>);
    try {
      const response = await fetch('/api/v1/auth/session', { headers: { Authorization: `Bearer ${getSession()}` } });
      if (response.status === 401) return redirectToLogin();
      if (!response.ok) throw new Error(response.status === 404
        ? 'Máy chủ chưa cập nhật API đăng nhập. Vui lòng khởi động lại backend.'
        : `Không thể kiểm tra phiên đăng nhập (HTTP ${response.status}).`);
      if (location.pathname === '/login') { location.replace('/'); return; }
      root.render(<AdminApp />);
    } catch (error) {
      const message = error instanceof TypeError ? 'Không thể kết nối máy chủ.' : (error as Error).message;
      root.render(<main role="alert">{message} <button onClick={() => void renderAdmin()}>Thử lại</button></main>);
    }
  };
  void renderAdmin();
}

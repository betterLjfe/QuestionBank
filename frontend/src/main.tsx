import { createRoot } from 'react-dom/client';
import AdminApp from './admin/AdminApp';
import './styles/app.css';
import LearnerApp from './learner/LearnerApp';
import LoginPage from './auth/LoginPage';
import { getSession } from './auth/auth';

const root = createRoot(document.getElementById('root')!);
if (location.pathname.startsWith('/learn')) root.render(<LearnerApp />);
else {
  const renderAdmin = () => root.render(getSession() ? <AdminApp /> : <LoginPage onSuccess={renderAdmin} />);
  renderAdmin();
}

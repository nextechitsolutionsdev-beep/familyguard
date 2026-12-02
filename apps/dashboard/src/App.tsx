import { useTranslation } from 'react-i18next';
import { Navigate, Route, Routes } from 'react-router-dom';
import { useAuth } from './auth';
import Layout from './components/Layout';
import AddChildPage from './pages/AddChild';
import ChildPage from './pages/Child';
import FamilyPage from './pages/Family';
import LoginPage from './pages/Login';
import NotificationsPage from './pages/Notifications';
import RegisterPage from './pages/Register';
import SettingsPage from './pages/Settings';

export default function App() {
  const { me, loading } = useAuth();
  const { t } = useTranslation();
  if (loading) return <div className="center-screen">{t('common.loading')}</div>;

  if (!me) {
    return (
      <Routes>
        <Route path="/register" element={<RegisterPage />} />
        <Route path="*" element={<LoginPage />} />
      </Routes>
    );
  }
  return (
    <Layout>
      <Routes>
        <Route path="/" element={<FamilyPage />} />
        <Route path="/children/new" element={<AddChildPage />} />
        <Route path="/children/:childId/*" element={<ChildPage />} />
        <Route path="/notifications" element={<NotificationsPage />} />
        <Route path="/settings" element={<SettingsPage />} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes>
    </Layout>
  );
}

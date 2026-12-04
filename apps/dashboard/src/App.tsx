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
import AdminApp from './components/AdminApp';
import { useLocation } from 'react-router-dom';
import LegalPage from './pages/Legal';
import GetAppPage from './pages/GetApp';
import WelcomePage, { rememberedParent } from './pages/Welcome';

export default function App() {
  const { me, loading } = useAuth();
  const { t } = useTranslation();
  const { pathname } = useLocation();
  if (loading) return <div className="center-screen">{t('common.loading')}</div>;

  // The platform owner's dashboard is a separate site at /admin, outside the parent dashboard.
  if (pathname === '/admin' || pathname.startsWith('/admin/')) return <AdminApp />;

  if (!me) {
    // The Android app already asked "parent or child" before opening the dashboard.
    const inApp = !!(window as any).FamilyGuardApp;
    return (
      <Routes>
        <Route path="/register" element={<RegisterPage />} />
        <Route path="/login" element={<LoginPage />} />
        <Route path="/welcome" element={<WelcomePage />} />
        <Route path="/get-app" element={<GetAppPage />} />
        <Route path="/privacy" element={<LegalPage kind="privacy" />} />
        <Route path="/terms" element={<LegalPage kind="terms" />} />
        <Route path="*" element={inApp || rememberedParent() ? <LoginPage /> : <WelcomePage />} />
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
        <Route path="/privacy" element={<LegalPage kind="privacy" />} />
        <Route path="/terms" element={<LegalPage kind="terms" />} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes>
    </Layout>
  );
}

import { useTranslation } from 'react-i18next';
import { useAuth } from '../auth';
import AdminPage from '../pages/Admin';
import GoogleButton from './GoogleButton';
import LanguageSwitch from './LanguageSwitch';
import ThemeToggle from './ThemeToggle';

/**
 * The platform owner's dashboard: a separate site at /admin with its own header and sign-in.
 * It is not linked from the parent dashboard and never opens inside the Android app.
 * The server decides who is an admin (ADMIN_EMAILS); everyone else gets a plain "no access" page.
 */
export default function AdminApp() {
  const { t } = useTranslation();
  const { me, logout } = useAuth();

  if ((window as any).FamilyGuardApp) {
    return <div className="center-screen">{t('admin.webOnly')}</div>;
  }

  return (
    <div className="shell admin-shell">
      <header className="topbar">
        <span className="brand">
          <img src="/icon.svg" alt="" width={34} height={34} />
          <span>{t('admin.siteName')}</span>
        </span>
        <div className="row gap">
          <ThemeToggle />
          <LanguageSwitch compact />
          {me && (
            <button type="button" className="btn" onClick={() => void logout()}>
              {t('common.logout')}
            </button>
          )}
        </div>
      </header>
      <main className="content">{!me ? <AdminLogin /> : me.isAdmin ? <AdminPage /> : <NoAccess email={me.email} />}</main>
    </div>
  );
}

/** Google sign-in only: no password form on the admin site. */
function AdminLogin() {
  const { t } = useTranslation();
  return (
    <div className="card auth-card">
      <div className="auth-head">
        <h1>📊 {t('admin.siteName')}</h1>
        <p className="muted">{t('admin.signInHint')}</p>
      </div>
      <GoogleButton />
    </div>
  );
}

function NoAccess({ email }: { email: string }) {
  const { t } = useTranslation();
  return (
    <div className="card auth-card">
      <h2>{t('admin.noAccessTitle')}</h2>
      <p className="muted">{t('admin.noAccess', { email })}</p>
    </div>
  );
}

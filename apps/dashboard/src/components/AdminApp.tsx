import { FormEvent, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useAuth } from '../auth';
import { errorText } from '../format';
import AdminPage from '../pages/Admin';
import GoogleButton from './GoogleButton';
import LanguageSwitch from './LanguageSwitch';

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

function AdminLogin() {
  const { t } = useTranslation();
  const { login } = useAuth();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError('');
    try {
      await login(email, password);
    } catch (err) {
      setError(errorText(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="card auth-card" onSubmit={submit}>
      <div className="auth-head">
        <h1>📊 {t('admin.siteName')}</h1>
        <p className="muted">{t('admin.signInHint')}</p>
      </div>
      <GoogleButton />
      <label>
        {t('auth.email')}
        <input type="email" dir="ltr" autoComplete="email" required value={email} onChange={(e) => setEmail(e.target.value)} />
      </label>
      <label>
        {t('auth.password')}
        <input type="password" dir="ltr" autoComplete="current-password" required value={password} onChange={(e) => setPassword(e.target.value)} />
      </label>
      {error && <div className="alert error">{error}</div>}
      <button className="btn primary block" disabled={busy}>
        {busy ? t('common.loading') : t('auth.signIn')}
      </button>
    </form>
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

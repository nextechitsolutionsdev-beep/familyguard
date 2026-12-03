import { FormEvent, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { useAuth } from '../auth';
import GoogleButton from '../components/GoogleButton';
import LanguageSwitch from '../components/LanguageSwitch';
import { errorText } from '../format';

export default function RegisterPage() {
  const { t, i18n } = useTranslation();
  const { register } = useAuth();
  const [form, setForm] = useState({ displayName: '', email: '', password: '' });
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const set = (k: keyof typeof form) => (e: React.ChangeEvent<HTMLInputElement>) => setForm({ ...form, [k]: e.target.value });

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError('');
    try {
      await register({ ...form, locale: i18n.language === 'en' ? 'en' : 'ar' });
    } catch (err) {
      setError(errorText(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth-page">
      <form className="card auth-card" onSubmit={submit}>
        <div className="auth-head">
          <img src="/icon.svg" alt="" width={56} height={56} />
          <h1>{t('auth.register')}</h1>
        </div>
        <GoogleButton />
        <label>
          {t('auth.name')}
          <input required maxLength={80} value={form.displayName} onChange={set('displayName')} />
        </label>
        <label>
          {t('auth.email')}
          <input type="email" dir="ltr" autoComplete="email" required value={form.email} onChange={set('email')} />
        </label>
        <label>
          {t('auth.password')}
          <input type="password" dir="ltr" autoComplete="new-password" minLength={8} required value={form.password} onChange={set('password')} />
          <small className="muted">{t('auth.passwordHint')}</small>
        </label>
        {error && <div className="alert error">{error}</div>}
        <button className="btn primary block" disabled={busy}>
          {busy ? t('common.loading') : t('auth.createAccount')}
        </button>
        <p className="center muted">
          {t('auth.haveAccount')} <Link to="/login">{t('auth.signIn')}</Link>
        </p>
        <LanguageSwitch />
      </form>
    </div>
  );
}

import { FormEvent, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { api, ChildSummary } from '../api';
import { errorText } from '../format';

/** The child's own Gmail: the child signs in with it in the app to link their phone (no QR needed). */
export default function ChildGoogleCard({ child, onSaved }: { child: ChildSummary; onSaved: () => Promise<void> | void }) {
  const { t } = useTranslation();
  const [editing, setEditing] = useState(!child.googleEmail);
  const [email, setEmail] = useState(child.googleEmail ?? '');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  async function save(value: string | null) {
    setBusy(true);
    setError('');
    try {
      await api('PATCH', `/v1/children/${child.id}`, { googleEmail: value });
      await onSaved();
      setEditing(!value);
      if (!value) setEmail('');
    } catch (err) {
      setError(errorText(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="card">
      <h2>✉️ {t('childGoogle.title')}</h2>
      {child.googleEmail && !editing ? (
        <>
          <p className="big-text" dir="ltr">{child.googleEmail}</p>
          <p className="muted">{t('childGoogle.howTo', { name: child.name })}</p>
          <div className="row gap">
            <button type="button" className="btn" onClick={() => setEditing(true)}>{t('childGoogle.change')}</button>
            <button type="button" className="btn ghost danger" disabled={busy} onClick={() => save(null)}>{t('childGoogle.remove')}</button>
          </div>
        </>
      ) : (
        <form className="stack" onSubmit={(e: FormEvent) => { e.preventDefault(); void save(email.trim()); }}>
          <p className="muted">{t('childGoogle.hint', { name: child.name })}</p>
          <input type="email" dir="ltr" name="child-gmail" autoComplete="off" spellCheck={false} required placeholder="name@gmail.com" value={email} onChange={(e) => setEmail(e.target.value)} />
          <button className="btn primary" disabled={busy}>{t('common.save')}</button>
        </form>
      )}
      {error && <div className="alert error">{error}</div>}
    </section>
  );
}

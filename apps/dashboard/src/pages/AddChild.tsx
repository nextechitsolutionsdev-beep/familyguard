import { FormEvent, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate } from 'react-router-dom';
import { api, ChildSummary } from '../api';
import { useAuth } from '../auth';
import { errorText } from '../format';

/** Must match CONSENT_VERSION in apps/backend/src/children/children.controller.ts. */
const CONSENT_VERSION = '2026-11-v1';
const COLORS = ['#4f7cff', '#ff7a59', '#18b67a', '#a259ff', '#ffb020', '#ff4f8b'];
const COMMON_ZONES = ['Africa/Cairo', 'Asia/Riyadh', 'Asia/Dubai', 'Asia/Kuwait', 'Asia/Qatar', 'Europe/London', 'America/New_York'];

export default function AddChildPage() {
  const { t } = useTranslation();
  const { me } = useAuth();
  const navigate = useNavigate();
  const zones = useMemo(() => {
    const all: string[] = (Intl as any).supportedValuesOf?.('timeZone') ?? COMMON_ZONES;
    return [...COMMON_ZONES, ...all.filter((z) => !COMMON_ZONES.includes(z))];
  }, []);
  const [form, setForm] = useState({ name: '', googleEmail: '', birthYear: '', timezone: 'Africa/Cairo', avatarColor: COLORS[0], consent: false });
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError('');
    try {
      const child = await api<ChildSummary>('POST', `/v1/families/${me!.families[0].id}/children`, {
        name: form.name,
        googleEmail: form.googleEmail.trim() || null,
        birthYear: form.birthYear ? Number(form.birthYear) : null,
        timezone: form.timezone,
        avatarColor: form.avatarColor,
        consent: { accepted: form.consent, version: CONSENT_VERSION },
      });
      navigate(`/children/${child.id}/devices?pair=1`);
    } catch (err) {
      setError(errorText(err));
      setBusy(false);
    }
  }

  return (
    <form className="card narrow" onSubmit={submit}>
      <Link to="/" className="muted back-link">
        {t('common.back')}
      </Link>
      <h1>{t('child.new')}</h1>
      <label>
        {t('child.name')}
        <input required maxLength={60} value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} />
      </label>
      <label>
        {t('childGoogle.field')}
        <input type="email" dir="ltr" name="child-gmail" autoComplete="off" spellCheck={false} placeholder="name@gmail.com" value={form.googleEmail} onChange={(e) => setForm({ ...form, googleEmail: e.target.value })} />
        <small className="muted">{t('childGoogle.fieldHint')}</small>
      </label>
      <div className="swatches">
        {COLORS.map((c) => (
          <button
            key={c}
            type="button"
            aria-label={c}
            className={form.avatarColor === c ? 'swatch active' : 'swatch'}
            style={{ background: c }}
            onClick={() => setForm({ ...form, avatarColor: c })}
          />
        ))}
      </div>
      <label>
        {t('child.birthYear')}
        <input type="number" dir="ltr" min={2000} max={new Date().getFullYear()} value={form.birthYear} onChange={(e) => setForm({ ...form, birthYear: e.target.value })} />
      </label>
      <label>
        {t('child.timezone')}
        <select dir="ltr" value={form.timezone} onChange={(e) => setForm({ ...form, timezone: e.target.value })}>
          {zones.map((z) => (
            <option key={z} value={z}>
              {z}
            </option>
          ))}
        </select>
        <small className="muted">{t('child.timezoneHint')}</small>
      </label>
      <label className="check">
        <input type="checkbox" required checked={form.consent} onChange={(e) => setForm({ ...form, consent: e.target.checked })} />
        <span>{t('child.consent')}</span>
      </label>
      {error && <div className="alert error">{error}</div>}
      <button className="btn primary block" disabled={busy || !form.consent}>
        {t('child.create')}
      </button>
    </form>
  );
}

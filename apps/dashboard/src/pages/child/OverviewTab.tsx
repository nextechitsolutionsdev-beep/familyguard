import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { api, DailyUsage } from '../../api';
import { errorText, formatBytes, formatDuration, formatTime } from '../../format';
import { usePolling } from '../../usePolling';
import AppIcon from '../../components/AppIcon';
import type { ChildCtx } from '../Child';

type What = 'internet' | 'device';

export default function OverviewTab({ child, devices, refresh }: ChildCtx) {
  const { t } = useTranslation();
  const { data: usage } = usePolling(() => api<DailyUsage>('GET', `/v1/children/${child.id}/usage`), 30_000, [child.id]);
  const [choosing, setChoosing] = useState<What | null>(null);
  const [error, setError] = useState('');
  const pending = devices.length > 0 && devices.some((d) => !d.policyUpToDate);

  async function pause(what: What, minutes: number | null) {
    setChoosing(null);
    setError('');
    try {
      await api('POST', `/v1/children/${child.id}/${what}/pause`, { minutes });
      await refresh();
    } catch (e) {
      setError(errorText(e));
    }
  }
  async function resume(what: What) {
    setError('');
    try {
      await api('DELETE', `/v1/children/${child.id}/${what}/pause`);
      await refresh();
    } catch (e) {
      setError(errorText(e));
    }
  }

  const controls = [
    { what: 'internet' as const, icon: '🌐', on: child.controls.internetPaused, until: child.controls.internetPausedUntil, pauseLabel: t('controls.pauseInternet'), resumeLabel: t('controls.resumeInternet'), note: t('controls.internetPausedNote') },
    { what: 'device' as const, icon: '🔒', on: child.controls.devicePaused, until: child.controls.devicePausedUntil, pauseLabel: t('controls.pauseDevice'), resumeLabel: t('controls.resumeDevice'), note: t('controls.devicePausedNote') },
  ];

  return (
    <div className="stack">
      <section className="card">
        <h2>{t('controls.quick')}</h2>
        <div className="quick-grid">
          {controls.map((c) => (
            <div key={c.what} className={c.on ? 'quick active' : 'quick'}>
              <div className="quick-icon">{c.icon}</div>
              {c.on ? (
                <>
                  <strong>{c.pauseLabel}</strong>
                  <small>{c.until ? t('common.until', { time: formatTime(c.until) }) : t('common.untilResume')}</small>
                  <small className="muted">{c.note}</small>
                  <button className="btn primary" onClick={() => resume(c.what)}>
                    {c.resumeLabel}
                  </button>
                </>
              ) : choosing === c.what ? (
                <>
                  <strong>{t('controls.pauseFor')}</strong>
                  <div className="choice-row">
                    <button className="btn" onClick={() => pause(c.what, 30)}>{t('controls.m30')}</button>
                    <button className="btn" onClick={() => pause(c.what, 60)}>{t('controls.h1')}</button>
                    <button className="btn" onClick={() => pause(c.what, 120)}>{t('controls.h2')}</button>
                    <button className="btn" onClick={() => pause(c.what, null)}>{t('controls.indefinite')}</button>
                  </div>
                  <button className="btn ghost" onClick={() => setChoosing(null)}>{t('common.cancel')}</button>
                </>
              ) : (
                <button className="btn warn big" onClick={() => setChoosing(c.what)}>
                  {c.pauseLabel}
                </button>
              )}
            </div>
          ))}
        </div>
        {devices.length > 0 && <p className={pending ? 'sync pending' : 'sync ok'}>{pending ? `⏳ ${t('controls.pending')}` : `✓ ${t('controls.applied')}`}</p>}
        {error && <div className="alert error">{error}</div>}
      </section>

      <section className="card">
        <div className="stats big">
          <div>
            <span className="muted">{t('family.screenToday')}</span>
            <strong>{formatDuration(usage?.totals.screenSeconds ?? child.today.screenSeconds)}</strong>
          </div>
          <div>
            <span className="muted">{t('family.dataToday')}</span>
            <strong>{formatBytes(child.today.dataBytes)}</strong>
          </div>
        </div>
        <h3>{t('controls.topApps')}</h3>
        {!usage?.apps.length ? (
          <p className="muted">{t('controls.noUsage')}</p>
        ) : (
          <ul className="bars">
            {usage.apps
              .filter((a) => a.foregroundSeconds > 0)
              .slice(0, 6)
              .map((a) => (
                <li key={a.packageName}>
                  <span className="bar-label">
                    <AppIcon hash={a.iconHash} label={a.label ?? a.packageName} size={28} />
                    {a.label ?? a.packageName}
                  </span>
                  <span className="bar-track">
                    <span className="bar-fill" style={{ width: `${Math.max(4, (a.foregroundSeconds / usage.apps[0].foregroundSeconds) * 100)}%` }} />
                  </span>
                  <span className="bar-value">{formatDuration(a.foregroundSeconds)}</span>
                </li>
              ))}
          </ul>
        )}
      </section>
    </div>
  );
}

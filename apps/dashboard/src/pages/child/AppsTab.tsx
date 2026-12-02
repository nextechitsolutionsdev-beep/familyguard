import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { api, AppItem, RuleAction } from '../../api';
import AppIcon from '../../components/AppIcon';
import { useUi } from '../../components/ui';
import { errorText, formatDuration } from '../../format';
import { usePolling } from '../../usePolling';
import type { ChildCtx } from '../Child';

const ACTIONS: RuleAction[] = ['allow', 'always_allow', 'limit', 'block'];

export default function AppsTab({ child }: ChildCtx) {
  const { t } = useTranslation();
  const { data: apps, error, setData } = usePolling(() => api<AppItem[]>('GET', `/v1/children/${child.id}/apps`), 30_000, [child.id]);
  const ui = useUi();
  const [query, setQuery] = useState('');
  const [showSystem, setShowSystem] = useState(false);

  async function setRule(app: AppItem, action: RuleAction, minutes?: number) {
    const dailyLimitMinutes = action === 'limit' ? minutes ?? app.rule.dailyLimitMinutes ?? 60 : null;
    try {
      await api('PUT', `/v1/children/${child.id}/apps/${encodeURIComponent(app.packageName)}/rule`, { action, dailyLimitMinutes });
      setData((list) => list?.map((a) => (a.packageName === app.packageName ? { ...a, rule: { action, dailyLimitMinutes } } : a)) ?? null);
      ui.toast(`${app.label}: ${t(`apps.${action}`)} ✓`);
    } catch (e) {
      ui.toast(errorText(e), 'error');
    }
  }

  if (error && !apps) return <div className="alert error">{errorText(error)}</div>;
  if (!apps) return <p className="muted">{t('common.loading')}</p>;
  const q = query.trim().toLowerCase();
  const match = (a: AppItem) => !q || a.label.toLowerCase().includes(q) || a.packageName.toLowerCase().includes(q);
  // A system tool that already has a rule stays visible in the main list.
  const isMain = (a: AppItem) => a.kind !== 'system' || a.rule.action !== 'allow';
  const main = apps.filter((a) => isMain(a) && match(a));
  const system = apps.filter((a) => !isMain(a) && match(a));

  const row = (app: AppItem) => (
    <li key={app.packageName} className={`card app-row rule-${app.rule.action}`}>
      <div className="app-info">
        <AppIcon hash={app.iconHash} label={app.label} />
        <div>
          <strong>{app.label}</strong>
          <small className="muted">
            {t('apps.today', { time: formatDuration(app.todaySeconds) })}
            {app.todayBlockedAttempts > 0 && ` · ${t('apps.blockedAttempts', { count: app.todayBlockedAttempts })}`}
            {!app.installed && ` · ${t('apps.notInstalled')}`}
          </small>
        </div>
      </div>
      <div className="rule-controls">
        <div className="segmented" role="radiogroup" aria-label={app.label}>
          {ACTIONS.map((a) => (
            <button key={a} type="button" role="radio" aria-checked={app.rule.action === a} className={app.rule.action === a ? `active seg-${a}` : ''} onClick={() => setRule(app, a)}>
              {t(`apps.${a}`)}
            </button>
          ))}
        </div>
        {app.rule.action === 'limit' && (
          <label className="inline">
            <input
              type="number"
              dir="ltr"
              min={1}
              max={1440}
              defaultValue={app.rule.dailyLimitMinutes ?? 60}
              onBlur={(e) => {
                const v = Number(e.target.value);
                if (v >= 1 && v <= 1440 && v !== app.rule.dailyLimitMinutes) void setRule(app, 'limit', v);
              }}
            />
            {t('apps.limitMinutes')}
          </label>
        )}
      </div>
    </li>
  );

  return (
    <div className="stack">
      <p className="hint">ℹ️ {t('apps.standardNote')}</p>
      <input className="search" placeholder={t('apps.search')} value={query} onChange={(e) => setQuery(e.target.value)} />
      {apps.length === 0 && <div className="card empty">{t('apps.empty')}</div>}
      <ul className="app-list">{main.map(row)}</ul>
      {system.length > 0 && (
        <section className="system-apps">
          <button className="btn block system-toggle" onClick={() => setShowSystem(!showSystem)} aria-expanded={showSystem || !!q}>
            <span>{showSystem || q ? '▾' : '▸'}</span> {t('apps.systemApps', { count: system.length })}
          </button>
          {(showSystem || !!q) && (
            <>
              <p className="muted">{t('apps.systemHint')}</p>
              <ul className="app-list">{system.map(row)}</ul>
            </>
          )}
        </section>
      )}
    </div>
  );
}

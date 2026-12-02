import { FormEvent, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { api } from '../../api';
import { useUi } from '../../components/ui';
import { errorText } from '../../format';
import { usePolling } from '../../usePolling';
import type { ChildCtx } from '../Child';

interface WebState {
  adultFilter: boolean;
  safeSearch: boolean;
  rules: { domain: string; action: 'block' | 'allow' }[];
  blockedToday: { domain: string; count: number }[];
}

function Switch({ checked, onChange, label }: { checked: boolean; onChange: (v: boolean) => void; label: string }) {
  return (
    <button type="button" role="switch" aria-checked={checked} aria-label={label} className={checked ? 'switch on' : 'switch'} onClick={() => onChange(!checked)}>
      <span className="switch-knob" />
    </button>
  );
}

export default function WebTab({ child, devices }: ChildCtx) {
  const { t } = useTranslation();
  const ui = useUi();
  const { data, error, refresh, setData } = usePolling(() => api<WebState>('GET', `/v1/children/${child.id}/web`), 30_000, [child.id]);
  const [blockInput, setBlockInput] = useState('');
  const [allowInput, setAllowInput] = useState('');
  const [showAllow, setShowAllow] = useState(false);

  if (error && !data) return <div className="alert error">{errorText(error)}</div>;
  if (!data) return <p className="muted">{t('common.loading')}</p>;

  const vpnMissing = devices.some((d) => d.permissions.vpn === false);
  const privateDnsBad = devices.some((d) => d.permissions.privateDns === false);

  async function setSetting(patch: Partial<Pick<WebState, 'adultFilter' | 'safeSearch'>>) {
    try {
      setData(await api<WebState>('PUT', `/v1/children/${child.id}/web/settings`, patch));
      ui.toast(t('common.saved'));
    } catch (e) {
      ui.toast(errorText(e), 'error');
    }
  }

  async function addRule(e: FormEvent, action: 'block' | 'allow') {
    e.preventDefault();
    const domain = action === 'block' ? blockInput : allowInput;
    if (!domain.trim()) return;
    try {
      const r = await api<{ domain: string }>('POST', `/v1/children/${child.id}/web/rules`, { domain, action });
      if (action === 'block') setBlockInput('');
      else setAllowInput('');
      await refresh();
      ui.toast(action === 'block' ? t('web.blockedToast', { domain: r.domain }) : t('web.allowedToast', { domain: r.domain }));
    } catch (err) {
      ui.toast((err as any)?.code === 'INVALID_DOMAIN' ? t('web.invalid') : errorText(err), 'error');
    }
  }

  async function removeRule(domain: string) {
    try {
      await api('DELETE', `/v1/children/${child.id}/web/rules/${encodeURIComponent(domain)}`);
      await refresh();
      ui.toast(t('common.saved'));
    } catch (e) {
      ui.toast(errorText(e), 'error');
    }
  }

  const blocked = data.rules.filter((r) => r.action === 'block');
  const allowed = data.rules.filter((r) => r.action === 'allow');

  return (
    <div className="stack">
      {vpnMissing && <div className="alert warn">⚠️ {t('web.needVpn')}</div>}
      {privateDnsBad && <div className="alert warn">⚠️ {t('web.privateDns')}</div>}

      <section className="card setting-row">
        <div className="setting-text">
          <h2>🔞 {t('web.adult')}</h2>
          <p className="muted">{t('web.adultHint')}</p>
        </div>
        <Switch checked={data.adultFilter} onChange={(v) => setSetting({ adultFilter: v })} label={t('web.adult')} />
      </section>

      <section className="card setting-row">
        <div className="setting-text">
          <h2>🔍 {t('web.safeSearch')}</h2>
          <p className="muted">{t('web.safeSearchHint')}</p>
        </div>
        <Switch checked={data.safeSearch} onChange={(v) => setSetting({ safeSearch: v })} label={t('web.safeSearch')} />
      </section>

      <section className="card">
        <h2>⛔ {t('web.blockSite')}</h2>
        <p className="muted">{t('web.blockSiteHint')}</p>
        <form className="add-row" onSubmit={(e) => addRule(e, 'block')}>
          <input dir="ltr" inputMode="url" placeholder="example.com" value={blockInput} onChange={(e) => setBlockInput(e.target.value)} aria-label={t('web.blockSite')} />
          <button className="btn primary" disabled={!blockInput.trim()}>
            {t('web.block')}
          </button>
        </form>
        {blocked.length === 0 ? (
          <p className="muted">{t('web.noBlocked')}</p>
        ) : (
          <ul className="domain-list">
            {blocked.map((r) => (
              <li key={r.domain}>
                <span dir="ltr">{r.domain}</span>
                <button className="btn ghost danger" onClick={() => removeRule(r.domain)}>
                  {t('web.unblock')}
                </button>
              </li>
            ))}
          </ul>
        )}
      </section>

      <section className="card">
        <h2>📊 {t('web.attempts')}</h2>
        {data.blockedToday.length === 0 ? (
          <p className="muted">{t('web.noAttempts')}</p>
        ) : (
          <ul className="domain-list">
            {data.blockedToday.map((b) => (
              <li key={b.domain}>
                <span dir="ltr">{b.domain}</span>
                <span className="chip danger">{t('web.times', { count: b.count })}</span>
              </li>
            ))}
          </ul>
        )}
      </section>

      <section className="card">
        <button className="btn ghost block system-toggle" onClick={() => setShowAllow(!showAllow)} aria-expanded={showAllow}>
          <span>{showAllow ? '▾' : '▸'}</span> ✅ {t('web.allowTitle', { count: allowed.length })}
        </button>
        {showAllow && (
          <div className="stack">
            <p className="muted">{t('web.allowHint')}</p>
            <form className="add-row" onSubmit={(e) => addRule(e, 'allow')}>
              <input dir="ltr" inputMode="url" placeholder="example.com" value={allowInput} onChange={(e) => setAllowInput(e.target.value)} aria-label={t('web.allowTitle', { count: 0 })} />
              <button className="btn" disabled={!allowInput.trim()}>
                {t('web.allow')}
              </button>
            </form>
            <ul className="domain-list">
              {allowed.map((r) => (
                <li key={r.domain}>
                  <span dir="ltr">{r.domain}</span>
                  <button className="btn ghost danger" onClick={() => removeRule(r.domain)}>
                    {t('common.delete')}
                  </button>
                </li>
              ))}
            </ul>
          </div>
        )}
      </section>

      <p className="hint">ℹ️ {t('web.limits')}</p>
    </div>
  );
}

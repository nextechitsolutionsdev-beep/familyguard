import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useSearchParams } from 'react-router-dom';
import { api, Device } from '../../api';
import ChildGoogleCard from '../../components/ChildGoogleCard';
import QrCode from '../../components/QrCode';
import { useUi } from '../../components/ui';
import { errorText, formatRelative, formatTime } from '../../format';
import type { ChildCtx } from '../Child';

const PERMS = ['usageAccess', 'overlay', 'vpn', 'notifications', 'privateDns'];
const OFFLINE_CHOICES = [5, 10, 15, 30, 60, 120, 240, 720];

interface ServerInfo {
  publicUrl: string | null;
  lanUrls: string[];
}

/**
 * Address the child's phone should use. Priority: configured public URL (production),
 * then the address the parent is using right now, then the computer's Wi-Fi address.
 */
function pickServer(info: ServerInfo): { url: string; fromLocalhost: boolean } {
  if (info.publicUrl) return { url: info.publicUrl.replace(/\/$/, ''), fromLocalhost: false };
  const local = ['localhost', '127.0.0.1', '::1', '[::1]'].includes(window.location.hostname);
  if (!local) return { url: window.location.origin, fromLocalhost: false };
  return { url: info.lanUrls[0] ?? window.location.origin, fromLocalhost: true };
}

/** What the child app's scanner understands (also opens the app from the phone's normal camera). */
export const pairingLink = (server: string, code: string) => `familyguard://pair?s=${encodeURIComponent(server)}&c=${code}`;

export default function DevicesTab({ child, devices, refresh }: ChildCtx) {
  const { t } = useTranslation();
  const ui = useUi();
  const [params, setParams] = useSearchParams();
  const [pairing, setPairing] = useState<{ code: string; expiresAt: string; server: string; fromLocalhost: boolean } | null>(null);
  const [showManual, setShowManual] = useState(false);
  const [error, setError] = useState('');
  const countAtStart = useRef(devices.length);

  async function startPairing() {
    setError('');
    try {
      const [code, info] = await Promise.all([
        api<{ code: string; expiresAt: string }>('POST', `/v1/children/${child.id}/pairing-codes`),
        api<ServerInfo>('GET', '/v1/server-info'),
      ]);
      countAtStart.current = devices.length;
      const server = pickServer(info);
      setPairing({ ...code, server: server.url, fromLocalhost: server.fromLocalhost });
    } catch (e) {
      setError(errorText(e));
    }
  }

  useEffect(() => {
    if (params.get('pair') === '1') {
      setParams({}, { replace: true });
      void startPairing();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const justConnected = !!pairing && devices.length > countAtStart.current;
  const expired = !!pairing && new Date(pairing.expiresAt).getTime() < Date.now();

  async function remove(d: Device) {
    if (!(await ui.confirm(t('devices.removeConfirm'), { danger: true, confirmLabel: t('devices.remove') }))) return;
    await api('DELETE', `/v1/devices/${d.id}`);
    await refresh();
  }

  async function uninstall(d: Device) {
    if (!(await ui.confirm(t('devices.uninstallConfirm'), { danger: true, confirmLabel: t('devices.uninstall') }))) return;
    try {
      await api('POST', `/v1/devices/${d.id}/uninstall`);
      await refresh();
      ui.toast(t('devices.uninstallSent'));
    } catch (e) {
      ui.toast(errorText(e), 'error');
    }
  }

  async function setOfflineAlert(minutes: number) {
    try {
      await api('PUT', `/v1/children/${child.id}/settings`, { offlineAlertMinutes: minutes });
      await refresh();
      ui.toast(t('common.saved'));
    } catch (e) {
      ui.toast(errorText(e), 'error');
    }
  }

  return (
    <div className="stack">
      <ChildGoogleCard key={child.googleEmail ?? ''} child={child} onSaved={refresh} />
      {pairing ? (
        <section className="card pairing">
          <h2>{t('devices.pairTitle')}</h2>
          {justConnected ? (
            <div className="alert success big-alert">✓ {t('devices.connected')}</div>
          ) : (
            <>
              <div className="qr-grid">
                <div className="qr-step">
                  <h3>{t('devices.qrStep1Title')}</h3>
                  <QrCode value={`${pairing.server}/download/FamilyGuard-Child.apk`} label={t('devices.qrStep1Title')} size={200} />
                  <p>{t('devices.qrStep1')}</p>
                </div>
                <div className="qr-step highlight">
                  <h3>{t('devices.qrStep2Title')}</h3>
                  {expired ? (
                    <button className="btn primary big" onClick={startPairing}>
                      {t('devices.newCode')}
                    </button>
                  ) : (
                    <QrCode value={pairingLink(pairing.server, pairing.code)} label={t('devices.qrStep2Title')} size={240} />
                  )}
                  <p>{t('devices.qrStep2')}</p>
                  <small className="muted">{t('devices.expires', { time: formatTime(pairing.expiresAt) })}</small>
                </div>
              </div>
              <p className="muted center">📶 {t('devices.sameWifi')}</p>
              {pairing.fromLocalhost && <p className="hint">{t('devices.localhostWarning')}</p>}
              <button className="btn ghost" onClick={() => setShowManual(!showManual)} aria-expanded={showManual}>
                {showManual ? '▾' : '▸'} {t('devices.manualTitle')}
              </button>
              {showManual && (
                <div className="manual">
                  <span>{t('devices.manualServer')}</span>
                  <code className="big-code" dir="ltr">
                    {pairing.server}
                  </code>
                  <span>{t('devices.manualCode')}</span>
                  <code className="big-code pair-code" dir="ltr">
                    {pairing.code.slice(0, 4)}-{pairing.code.slice(4)}
                  </code>
                </div>
              )}
              <p className="muted pulse center">{t('devices.waiting')}</p>
            </>
          )}
          <button className="btn" onClick={() => setPairing(null)}>
            {t('common.close')}
          </button>
        </section>
      ) : (
        <button className="btn primary big" onClick={startPairing}>
          + {t('devices.add')}
        </button>
      )}
      {error && <div className="alert error">{error}</div>}
      {devices.length === 0 && !pairing && <div className="card empty">{t('devices.empty')}</div>}

      {devices.map((d) => {
        const missing = PERMS.filter((p) => d.permissions[p] === false);
        return (
          <section key={d.id} className={`card device ${d.online ? '' : 'is-offline'}`}>
            <div className="device-head">
              <div>
                <h3>📱 {[d.manufacturer, d.model].filter(Boolean).join(' ') || 'Android'}</h3>
                <span className="muted">
                  Android {d.osVersion ?? '?'} · {d.mode === 'protected' ? t('devices.modeProtected') : t('devices.modeStandard')}
                </span>
              </div>
              <span className={`status ${d.online ? 'on' : 'off'}`}>
                {d.online ? t('common.online') : t('common.lastSeen', { time: formatRelative(d.lastSeenAt) })}
              </span>
            </div>
            {!d.online && d.offlineReason && <div className="alert warn">{t(`devices.offlineReason.${d.offlineReason}`)}</div>}
            <div className="chips">
              {d.battery && (
                <span className={d.battery.level <= 15 && !d.battery.charging ? 'chip danger' : 'chip'}>
                  🔋 {t('devices.battery', { level: d.battery.level })}
                  {d.battery.charging ? ` · ${t('devices.charging')}` : ''}
                </span>
              )}
              <span className={d.policyUpToDate ? 'chip ok' : 'chip warn'}>{d.policyUpToDate ? t('devices.policyOk') : t('devices.policyOld')}</span>
              {d.uninstallProtection !== null && (
                <span className={d.uninstallProtection ? 'chip ok' : 'chip'}>
                  🛡️ {d.uninstallProtection ? t('devices.protectionOn') : t('devices.protectionOff')}
                </span>
              )}
            </div>
            <div className="chips">
              {PERMS.map((p) =>
                p in d.permissions ? (
                  <span key={p} className={d.permissions[p] ? 'chip ok' : 'chip danger'}>
                    {d.permissions[p] ? '✓' : '✕'} {t(`devices.perm.${p}`)}
                  </span>
                ) : null,
              )}
            </div>
            {missing.length > 0 && <div className="alert warn">{missing.map((p) => t('devices.missingPerm', { name: t(`devices.perm.${p}`) })).join(' · ')}</div>}
            <div className="device-actions">
              <button className="btn danger-solid" onClick={() => uninstall(d)}>
                🗑️ {t('devices.uninstall')}
              </button>
              <button className="btn ghost danger" onClick={() => remove(d)}>
                {t('devices.remove')}
              </button>
            </div>
          </section>
        );
      })}

      {devices.length > 0 && (
        <section className="card">
          <label>
            {t('devices.offlineAlert')}
            <select value={child.offlineAlertMinutes} onChange={(e) => setOfflineAlert(Number(e.target.value))}>
              {OFFLINE_CHOICES.map((m) => (
                <option key={m} value={m}>
                  {m < 60 ? `${m} ${t('common.minutes')}` : t('common.hours', { count: m / 60 })}
                </option>
              ))}
            </select>
          </label>
          <p className="muted">{t('devices.offlineAlertHint')}</p>
        </section>
      )}
    </div>
  );
}

import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { api } from '../api';
import { useUi } from '../components/ui';
import { errorText, formatRelative } from '../format';
import { usePolling } from '../usePolling';

interface Stats {
  parents: number;
  googleParents: number;
  families: number;
  children: number;
  childrenWithGmail: number;
  devices: { total: number; onlineNow: number; last24h: number; last7d: number };
  signups: { today: number; last7d: number; last30d: number; daily: { day: string; signups: number }[] };
  familiesWithRouterReport: number;
  routerModelsNeedSupport: number;
  subscriptions: { trial: number; active: number; expired: number; trialEnding7d: number };
  price: { monthly: number; currency: string } | null;
  monthlyRevenue: number | null;
}
type SubStatus = 'trial' | 'active' | 'expired';
interface FamilyRow {
  id: string;
  name: string;
  ownerEmail: string | null;
  google: boolean;
  createdAt: string;
  children: number;
  devices: number;
  lastSeenAt: string | null;
  routers: string | null;
  status: SubStatus;
  trialEndsAt: string;
  subscribedUntil: string | null;
}
interface AdminMap {
  pages: { path: string; forms: PageMap['forms'] }[];
}
interface RouterModel {
  vendor: string;
  model: string | null;
  families: number;
  opens: number;
  supported: boolean;
  firmwares: string | null;
  gateway: string | null;
  loginPath: string | null;
  pageMap: PageMap | null;
  adminMap: AdminMap | null;
  lastSeenAt: string;
}
interface PageMap {
  forms: { action: string; method: string; fields: { name: string; type: string }[] }[];
  paths: string[];
}
interface RouterNeed {
  vendor: string;
  model: string | null;
  families: number;
  opens: number;
  firmwares: string | null;
  gateways: string | null;
  pageTitle: string | null;
  serverHeader: string | null;
  loginPath: string | null;
  pageMap: PageMap | null;
  adminMap: AdminMap | null;
  lastSeenAt: string;
}
interface RouterRecent {
  email: string;
  vendor: string;
  model: string | null;
  firmware: string | null;
  pageTitle: string | null;
  supported: boolean;
  lastSeenAt: string;
}

/** Platform owner's dashboard (only visible to ADMIN_EMAILS; the API returns 404 to everyone else). */
export default function AdminPage() {
  const { t } = useTranslation();
  const [tab, setTab] = useState<'overview' | 'families' | 'routers'>('overview');
  const [q, setQ] = useState('');
  const { data: stats, refresh: refreshStats } = usePolling(() => api<Stats>('GET', '/v1/admin/stats'), 30_000);
  const { data: families, refresh: refreshFamilies } = usePolling(() => api<FamilyRow[]>('GET', `/v1/admin/families?q=${encodeURIComponent(q)}`), 60_000, [q]);
  const { data: routers } = usePolling(() => api<{ needSupport: RouterNeed[]; models: RouterModel[]; recent: RouterRecent[] }>('GET', '/v1/admin/routers'), 60_000);

  const ui = useUi();
  const money = (n: number, cur: string) => `${n.toLocaleString()} ${cur}`;

  async function addMonths(f: FamilyRow, months: number) {
    const msg = months === 0 ? t('admin.sub.confirmCancel', { name: f.name }) : t('admin.sub.confirmAdd', { name: f.name, n: months });
    if (!(await ui.confirm(msg, { danger: months === 0 }))) return;
    try {
      await api('POST', `/v1/admin/families/${f.id}/subscription`, { months });
      ui.toast(t('common.saved'));
      void refreshFamilies();
      void refreshStats();
    } catch (err) {
      ui.toast(errorText(err), 'error');
    }
  }

  const max = Math.max(1, ...(stats?.signups.daily.map((d) => d.signups) ?? [1]));

  return (
    <div className="stack">
      <h1>📊 {t('admin.title')}</h1>
      <div className="tabs" role="tablist">
        {(['overview', 'families', 'routers'] as const).map((k) => (
          <button key={k} role="tab" aria-selected={tab === k} className={tab === k ? 'tab active' : 'tab'} onClick={() => setTab(k)}>
            {t(`admin.tabs.${k}`)}
          </button>
        ))}
      </div>

      {tab === 'overview' && stats && (
        <>
          <div className="admin-tiles">
            <Tile icon="👨‍👩‍👧" value={stats.families} label={t('admin.families')} />
            <Tile icon="🧑" value={stats.parents} label={t('admin.parents')} sub={t('admin.viaGoogle', { n: stats.googleParents })} />
            <Tile icon="🧒" value={stats.children} label={t('admin.children')} sub={t('admin.withGmail', { n: stats.childrenWithGmail })} />
            <Tile icon="📱" value={stats.devices.total} label={t('admin.devices')} sub={t('admin.onlineNow', { n: stats.devices.onlineNow })} />
            <Tile icon="✅" value={stats.devices.last24h} label={t('admin.active24h')} sub={t('admin.active7d', { n: stats.devices.last7d })} />
            <Tile icon="🆕" value={stats.signups.today} label={t('admin.signupsToday')} sub={t('admin.signupsMore', { w: stats.signups.last7d, m: stats.signups.last30d })} />
            <Tile icon="📶" value={stats.familiesWithRouterReport} label={t('admin.routerFamilies')} />
            <Tile icon="🧩" value={stats.routerModelsNeedSupport} label={t('admin.need.tile')} />
          </div>
          <h2>{t('admin.sub.title')}</h2>
          <div className="admin-tiles">
            <Tile icon="⏳" value={stats.subscriptions.trial} label={t('admin.sub.trial')} sub={t('admin.sub.ending7d', { n: stats.subscriptions.trialEnding7d })} />
            <Tile icon="💳" value={stats.subscriptions.active} label={t('admin.sub.active')} />
            <Tile icon="⛔" value={stats.subscriptions.expired} label={t('admin.sub.expired')} />
            <Tile
              icon="💰"
              value={stats.monthlyRevenue != null && stats.price ? money(stats.monthlyRevenue, stats.price.currency) : '—'}
              label={t('admin.sub.revenue')}
              sub={stats.price ? t('admin.sub.perFamily', { price: money(stats.price.monthly, stats.price.currency) }) : t('admin.sub.noPrice')}
            />
          </div>
          <PriceCard current={stats.price} onSaved={() => void refreshStats()} />
          <section className="card">
            <h2>{t('admin.signupsChart')}</h2>
            <div className="admin-bars" role="img" aria-label={t('admin.signupsChart')}>
              {stats.signups.daily.map((d) => (
                <div key={d.day} className="admin-bar" title={`${d.day}: ${d.signups}`}>
                  <span style={{ height: `${(d.signups / max) * 100}%` }} />
                </div>
              ))}
            </div>
            <p className="muted small">{t('admin.last30')}</p>
          </section>
        </>
      )}

      {tab === 'families' && (
        <section className="card">
          <input type="search" placeholder={t('admin.search')} value={q} onChange={(e) => setQ(e.target.value)} dir="auto" />
          <div className="table-wrap">
            <table className="admin-table">
              <thead>
                <tr>
                  <th>{t('admin.col.family')}</th>
                  <th>{t('admin.col.email')}</th>
                  <th>{t('admin.col.children')}</th>
                  <th>{t('admin.col.devices')}</th>
                  <th>{t('admin.col.lastSeen')}</th>
                  <th>{t('admin.col.router')}</th>
                  <th>{t('admin.col.joined')}</th>
                  <th>{t('admin.col.subscription')}</th>
                </tr>
              </thead>
              <tbody>
                {families?.map((f) => (
                  <tr key={f.id}>
                    <td>{f.name}</td>
                    <td dir="ltr">{f.ownerEmail}{f.google ? ' (G)' : ''}</td>
                    <td>{f.children}</td>
                    <td>{f.devices}</td>
                    <td>{f.lastSeenAt ? formatRelative(f.lastSeenAt) : '—'}</td>
                    <td dir="ltr">{f.routers ?? '—'}</td>
                    <td>{new Date(f.createdAt).toLocaleDateString()}</td>
                    <td>
                      <span className={`pill ${f.status === 'active' ? 'ok' : f.status === 'trial' ? 'info' : 'warn'}`}>{t(`admin.sub.${f.status}`)}</span>
                      <small className="muted">
                        {f.status === 'active' && f.subscribedUntil
                          ? t('admin.sub.until', { date: new Date(f.subscribedUntil).toLocaleDateString() })
                          : t('admin.sub.trialUntil', { date: new Date(f.trialEndsAt).toLocaleDateString() })}
                      </small>
                      <div className="row gap">
                        <button type="button" className="btn small-btn" onClick={() => void addMonths(f, 1)}>{t('admin.sub.addMonth')}</button>
                        {f.subscribedUntil && (
                          <button type="button" className="btn small-btn" onClick={() => void addMonths(f, 0)}>{t('admin.sub.cancel')}</button>
                        )}
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {families?.length === 0 && <p className="muted">{t('admin.none')}</p>}
        </section>
      )}

      {tab === 'routers' && routers && (
        <>
          <section className="card">
            <h2>🧩 {t('admin.need.title')}</h2>
            <p className="muted small">{t('admin.need.hint')}</p>
            {routers.needSupport.length === 0 && <p className="muted">{t('admin.none')}</p>}
            <div className="stack">
              {routers.needSupport.map((m) => (
                <NeedRow key={`${m.vendor}|${m.model}`} m={m} />
              ))}
            </div>
          </section>
          <section className="card">
            <h2>{t('admin.routerModels')}</h2>
            <p className="muted small">{t('admin.routerHint')}</p>
            <div className="table-wrap">
              <table className="admin-table">
                <thead>
                  <tr>
                    <th>{t('admin.col.router')}</th>
                    <th>{t('admin.col.families')}</th>
                    <th>{t('admin.col.opens')}</th>
                    <th>{t('admin.col.firmware')}</th>
                    <th>{t('admin.col.status')}</th>
                    <th>{t('admin.need.pages')}</th>
                  </tr>
                </thead>
                <tbody>
                  {routers.models.map((m) => (
                    <tr key={`${m.vendor}|${m.model}`}>
                      <td dir="ltr">{m.vendor} {m.model ?? '?'}</td>
                      <td>{m.families}</td>
                      <td>{m.opens}</td>
                      <td dir="ltr" className="small">{m.firmwares ?? '—'}</td>
                      <td>{m.supported ? <span className="pill ok">{t('admin.supported')}</span> : <span className="pill warn">{t('admin.notSupported')}</span>}</td>
                      <td>
                        {m.adminMap || m.pageMap ? (
                          <CopyButton data={m} label={m.adminMap ? t('admin.need.pagesN', { n: m.adminMap.pages.length }) : t('admin.need.copyShort')} />
                        ) : (
                          '—'
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            {routers.models.length === 0 && <p className="muted">{t('admin.none')}</p>}
          </section>
          <section className="card">
            <h2>{t('admin.routerRecent')}</h2>
            <div className="table-wrap">
              <table className="admin-table">
                <thead>
                  <tr>
                    <th>{t('admin.col.email')}</th>
                    <th>{t('admin.col.router')}</th>
                    <th>{t('admin.col.pageTitle')}</th>
                    <th>{t('admin.col.lastSeen')}</th>
                  </tr>
                </thead>
                <tbody>
                  {routers.recent.map((r, i) => (
                    <tr key={i}>
                      <td dir="ltr">{r.email}</td>
                      <td dir="ltr">{r.vendor} {r.model ?? '?'} {r.firmware ?? ''}</td>
                      <td dir="ltr" className="small">{r.pageTitle ?? '—'}</td>
                      <td>{formatRelative(r.lastSeenAt)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </section>
        </>
      )}
    </div>
  );
}

/** One router model that no adapter handles yet, with the shape of its login page to build one from. */
/** Copies a router's details as JSON, to hand to the developer who writes its adapter. */
function CopyButton({ data, label }: { data: unknown; label: string }) {
  const { t } = useTranslation();
  const ui = useUi();
  async function copy() {
    try {
      await navigator.clipboard.writeText(JSON.stringify(data, null, 2));
      ui.toast(t('admin.need.copied'));
    } catch {
      ui.toast(t('admin.need.copyFailed'), 'error');
    }
  }
  return (
    <button className="btn small-btn" onClick={() => void copy()}>
      📋 {label}
    </button>
  );
}

function NeedRow({ m }: { m: RouterNeed }) {
  const { t } = useTranslation();
  return (
    <details className="need-row">
      <summary>
        <span dir="ltr" className="need-name">{m.vendor} {m.model ?? '?'}</span>
        <span className="pill warn">{t('admin.need.homes', { n: m.families })}</span>
        <span className="muted small">{t('admin.need.opens', { n: m.opens })} · {formatRelative(m.lastSeenAt)}</span>
      </summary>
      <div className="need-body" dir="ltr">
        <dl>
          <dt>{t('admin.col.firmware')}</dt><dd>{m.firmwares ?? '—'}</dd>
          <dt>{t('admin.need.gateway')}</dt><dd>{m.gateways ?? '—'}</dd>
          <dt>{t('admin.col.pageTitle')}</dt><dd>{m.pageTitle ?? '—'}</dd>
          <dt>{t('admin.need.server')}</dt><dd>{m.serverHeader ?? '—'}</dd>
          <dt>{t('admin.need.loginPath')}</dt><dd>{m.loginPath ?? '—'}</dd>
        </dl>
        {m.pageMap?.forms.map((f, i) => (
          <div key={i} className="small">
            <b>{f.method.toUpperCase()} {f.action || '(same page)'}</b>
            <div className="muted">{f.fields.map((x) => `${x.name}:${x.type}`).join('  ·  ') || '—'}</div>
          </div>
        ))}
        {!!m.pageMap?.paths.length && <div className="muted small need-paths">{m.pageMap.paths.join('  ')}</div>}
        {!m.pageMap && <p className="muted small">{t('admin.need.noMap')}</p>}
        {m.adminMap && <p className="muted small">{t('admin.need.pagesN', { n: m.adminMap.pages.length })}</p>}
        <CopyButton data={m} label={t('admin.need.copy')} />
      </div>
    </details>
  );
}

/** The subscription price, used only to estimate income (payments are not taken here). */
function PriceCard({ current, onSaved }: { current: Stats['price']; onSaved: () => void }) {
  const { t } = useTranslation();
  const ui = useUi();
  const [value, setValue] = useState(current ? String(current.monthly) : '');
  const [busy, setBusy] = useState(false);
  async function save() {
    const monthly = Number(value);
    if (!value || !Number.isFinite(monthly) || monthly < 0) return;
    setBusy(true);
    try {
      await api('PUT', '/v1/admin/settings/price', { monthly, currency: current?.currency ?? 'EGP' });
      ui.toast(t('common.saved'));
      onSaved();
    } catch (err) {
      ui.toast(errorText(err), 'error');
    } finally {
      setBusy(false);
    }
  }
  return (
    <section className="card">
      <h2>{t('admin.sub.priceTitle')}</h2>
      <p className="muted small">{t('admin.sub.priceHint')}</p>
      <div className="row gap">
        <input type="number" min={0} step="0.01" inputMode="decimal" dir="ltr" value={value} onChange={(e) => setValue(e.target.value)} style={{ maxWidth: 160 }} />
        <span>{current?.currency ?? 'EGP'}</span>
        <button type="button" className="btn primary" disabled={busy} onClick={() => void save()}>{t('common.save')}</button>
      </div>
    </section>
  );
}

function Tile({ icon, value, label, sub }: { icon: string; value: number | string; label: string; sub?: string }) {
  return (
    <div className="card admin-tile">
      <span className="admin-tile-icon" aria-hidden>{icon}</span>
      <strong className="admin-tile-value">{value.toLocaleString()}</strong>
      <span>{label}</span>
      {sub && <small className="muted">{sub}</small>}
    </div>
  );
}

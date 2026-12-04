import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { api } from '../api';
import { formatRelative } from '../format';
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
}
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
}
interface RouterModel {
  vendor: string;
  model: string | null;
  families: number;
  opens: number;
  supported: boolean;
  firmwares: string | null;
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
  const { data: stats } = usePolling(() => api<Stats>('GET', '/v1/admin/stats'), 30_000);
  const { data: families } = usePolling(() => api<FamilyRow[]>('GET', `/v1/admin/families?q=${encodeURIComponent(q)}`), 60_000, [q]);
  const { data: routers } = usePolling(() => api<{ models: RouterModel[]; recent: RouterRecent[] }>('GET', '/v1/admin/routers'), 60_000);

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
          </div>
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

function Tile({ icon, value, label, sub }: { icon: string; value: number; label: string; sub?: string }) {
  return (
    <div className="card admin-tile">
      <span className="admin-tile-icon" aria-hidden>{icon}</span>
      <strong className="admin-tile-value">{value.toLocaleString()}</strong>
      <span>{label}</span>
      {sub && <small className="muted">{sub}</small>}
    </div>
  );
}

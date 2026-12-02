import { useTranslation } from 'react-i18next';
import { Link, NavLink, Route, Routes, useNavigate, useParams } from 'react-router-dom';
import { api, ChildSummary, Device } from '../api';
import StatusBanner from '../components/StatusBanner';
import { useUi } from '../components/ui';
import { errorText } from '../format';
import { usePolling } from '../usePolling';
import AppsTab from './child/AppsTab';
import DevicesTab from './child/DevicesTab';
import InternetTab from './child/InternetTab';
import OverviewTab from './child/OverviewTab';
import WebTab from './child/WebTab';

export interface ChildCtx {
  child: ChildSummary;
  devices: Device[];
  refresh: () => Promise<void>;
}

export default function ChildPage() {
  const { childId } = useParams();
  const { t } = useTranslation();
  const navigate = useNavigate();
  const ui = useUi();
  const { data, error, refresh } = usePolling(
    async () => {
      const [child, devices] = await Promise.all([
        api<ChildSummary>('GET', `/v1/children/${childId}`),
        api<Device[]>('GET', `/v1/children/${childId}/devices`),
      ]);
      return { child, devices };
    },
    5_000,
    [childId],
  );

  if (error && !data) return <div className="alert error">{errorText(error)}</div>;
  if (!data) return <p className="muted">{t('common.loading')}</p>;
  const ctx: ChildCtx = { ...data, refresh };

  async function remove() {
    if (!(await ui.confirm(t('child.deleteConfirm', { name: data!.child.name }), { danger: true, confirmLabel: t('child.deleteChild') }))) return;
    await api('DELETE', `/v1/children/${childId}`);
    navigate('/');
  }

  const tab = (to: string, label: string) => (
    <NavLink end to={to} className={({ isActive }) => (isActive ? 'tab active' : 'tab')}>
      {label}
    </NavLink>
  );

  return (
    <div>
      <Link to="/" className="muted back-link">
        {t('common.back')}
      </Link>
      <div className="page-head">
        <div className="child-title">
          <span className="avatar big" style={{ background: data.child.avatarColor }}>
            {data.child.name.slice(0, 1)}
          </span>
          <h1>{data.child.name}</h1>
        </div>
        <button className="btn ghost danger" onClick={remove}>
          {t('child.deleteChild')}
        </button>
      </div>
      <StatusBanner child={data.child} devices={data.devices} />
      <nav className="tabs">
        {tab(`/children/${childId}`, t('child.tabs.overview'))}
        {tab(`/children/${childId}/apps`, t('child.tabs.apps'))}
        {tab(`/children/${childId}/web`, t('child.tabs.web'))}
        {tab(`/children/${childId}/internet`, t('child.tabs.internet'))}
        {tab(`/children/${childId}/devices`, t('child.tabs.devices'))}
      </nav>
      <Routes>
        <Route index element={<OverviewTab {...ctx} />} />
        <Route path="apps" element={<AppsTab {...ctx} />} />
        <Route path="web" element={<WebTab {...ctx} />} />
        <Route path="internet" element={<InternetTab {...ctx} />} />
        <Route path="devices" element={<DevicesTab {...ctx} />} />
      </Routes>
    </div>
  );
}

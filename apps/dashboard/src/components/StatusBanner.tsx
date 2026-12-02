import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { ChildSummary, Device } from '../api';
import { formatRelative } from '../format';

const PERMS = ['usageAccess', 'overlay', 'vpn', 'notifications', 'privateDns'];

/** One plain sentence answering "is my child protected right now?" */
export default function StatusBanner({ child, devices }: { child: ChildSummary; devices: Device[] }) {
  const { t } = useTranslation();
  let tone: 'ok' | 'warn' | 'info' = 'ok';
  let icon = '✅';
  let title = t('status.allGood');
  let hint = t('status.allGoodHint');
  let action: { to: string; label: string } | null = null;

  const offline = devices.filter((d) => !d.online);
  const missingPerms = devices.some((d) => PERMS.some((p) => d.permissions[p] === false));

  if (devices.length === 0) {
    tone = 'info';
    icon = '📱';
    title = t('status.noDevice');
    hint = t('status.noDeviceHint');
    action = { to: `/children/${child.id}/devices?pair=1`, label: t('status.linkPhone') };
  } else if (offline.length === devices.length) {
    tone = 'warn';
    icon = '📴';
    const d = offline[0];
    title = t('status.offline');
    hint = `${t('status.offlineHint', { time: formatRelative(d.lastSeenAt) })} ${d.offlineReason ? t(`devices.offlineReason.${d.offlineReason}`) : ''}`;
  } else if (missingPerms) {
    tone = 'warn';
    icon = '⚠️';
    title = t('status.permissions');
    hint = t('status.permissionsHint');
  }

  return (
    <section className={`status-banner ${tone}`} role="status">
      <span className="status-icon" aria-hidden>
        {icon}
      </span>
      <div className="status-text">
        <strong>{title}</strong>
        <span>{hint}</span>
      </div>
      {action && (
        <Link className="btn primary" to={action.to}>
          {action.label}
        </Link>
      )}
    </section>
  );
}

import { useTranslation } from 'react-i18next';
import { api, NotificationItem } from '../api';
import { formatDuration, formatRelative } from '../format';
import { usePolling } from '../usePolling';

const ICONS: Record<string, string> = {
  device_enrolled: '📱',
  device_offline: '📴',
  device_offline_long: '🚨',
  device_online: '✅',
  device_rebooted: '🔄',
  vpn_revoked: '🌐',
  permission_lost: '⚠️',
  uninstall_protection_off: '🛡️',
  clock_changed: '⏰',
  app_installed: '🆕',
  quota_reached: '📶',
  web_blocked: '🔞',
};
const SERIOUS = new Set(['device_offline_long', 'uninstall_protection_off', 'vpn_revoked', 'permission_lost', 'web_blocked']);

export default function NotificationsPage() {
  const { t, i18n } = useTranslation();
  const { data, refresh } = usePolling(() => api<{ unreadCount: number; items: NotificationItem[] }>('GET', '/v1/notifications?limit=100'), 15_000);

  async function markAll() {
    await api('POST', '/v1/notifications/read-all');
    await refresh();
  }

  const text = (n: NotificationItem) => {
    const permission = n.payload.permission ? t(`devices.perm.${n.payload.permission}`, { defaultValue: n.payload.permission }) : '';
    return t(`notifications.types.${n.type}`, {
      defaultValue: n.type,
      child: n.childName ?? '',
      model: n.payload.model ?? n.deviceModel ?? '',
      label: n.payload.label ?? n.payload.packageName ?? '',
      hours: n.payload.hours ?? 24,
      sites: Array.isArray(n.payload.sites) ? n.payload.sites.join('، ') + (n.payload.more ? ` (+${n.payload.more})` : '') : '',
      permission,
    });
  };

  /** Plain-language "what does this mean / what do I do" line under serious alerts. */
  const detail = (n: NotificationItem) => {
    const parts: string[] = [];
    if (n.payload.reason && n.payload.reason !== 'unknown') parts.push(t(`notifications.reason.${n.payload.reason}`));
    else if (i18n.exists(`notifications.explain.${n.type}`)) parts.push(t(`notifications.explain.${n.type}`));
    if (n.type === 'device_online' && n.payload.offlineMinutes) parts.push(t('notifications.backAfter', { time: formatDuration(n.payload.offlineMinutes * 60) }));
    return parts.join(' ');
  };

  return (
    <div className="stack">
      <div className="page-head">
        <h1>{t('common.notifications')}</h1>
        {!!data?.unreadCount && (
          <button className="btn" onClick={markAll}>
            {t('notifications.markAll')}
          </button>
        )}
      </div>
      {data?.items.length === 0 && <div className="card empty">{t('notifications.empty')}</div>}
      <ul className="notif-list">
        {data?.items.map((n) => (
          <li key={n.id} className={`card notif ${n.read ? '' : 'unread'} ${SERIOUS.has(n.type) ? 'serious' : ''}`}>
            <span className="notif-icon" aria-hidden>
              {ICONS[n.type] ?? '🔔'}
            </span>
            <div className="notif-body">
              <strong>{text(n)}</strong>
              {detail(n) && <span className="muted">{detail(n)}</span>}
              <small className="muted">{formatRelative(n.createdAt)}</small>
            </div>
          </li>
        ))}
      </ul>
    </div>
  );
}

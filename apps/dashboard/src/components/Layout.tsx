import { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, NavLink } from 'react-router-dom';
import { api, tokens } from '../api';
import { useAuth } from '../auth';
import { usePolling } from '../usePolling';

/** Icons always come with a text label: easier for non-technical and older parents. */
export default function Layout({ children }: { children: ReactNode }) {
  const { t } = useTranslation();
  const { me } = useAuth();
  const { data } = usePolling(() => api<{ unreadCount: number }>('GET', '/v1/notifications?limit=1'), 15_000);
  const unread = data?.unreadCount ?? 0;

  const items = [
    { to: '/', icon: '🏠', label: t('common.home'), end: true },
    { to: '/notifications', icon: '🔔', label: t('common.notifications'), badge: unread },
    { to: '/settings', icon: '⚙️', label: t('common.settings') },
    ...(me?.isAdmin ? [{ to: '/admin', icon: '📊', label: t('admin.nav') }] : []),
  ];

  // Router management lives in the Android app (a web page cannot talk to the home router).
  const app = (window as any).FamilyGuardApp;
  const routerButton = (cls: string) =>
    app?.openRouter ? (
      <button type="button" className={cls} onClick={() => app.openRouter(tokens.access ?? '')}>
        <span aria-hidden className="nav-icon">📶</span>
        <span>{t('router.nav')}</span>
      </button>
    ) : null;

  return (
    <div className="shell">
      <header className="topbar">
        <Link to="/" className="brand">
          <img src="/icon.svg" alt="" width={34} height={34} />
          <span>{t('app.name')}</span>
        </Link>
        <nav className="topnav" aria-label="main">
          {items.map((i) => (
            <NavLink key={i.to} to={i.to} end={i.end} className="nav-item">
              <span aria-hidden className="nav-icon">
                {i.icon}
                {!!i.badge && <span className="badge">{i.badge > 99 ? '99+' : i.badge}</span>}
              </span>
              <span>{i.label}</span>
            </NavLink>
          ))}
          {routerButton('nav-item nav-button')}
        </nav>
      </header>
      <main className="content">{children}</main>
      {/* Bottom bar on phones: big, thumb-friendly targets. */}
      <nav className="bottomnav" aria-label="main-mobile">
        {items.map((i) => (
          <NavLink key={i.to} to={i.to} end={i.end} className="bottom-item">
            <span aria-hidden className="nav-icon">
              {i.icon}
              {!!i.badge && <span className="badge">{i.badge > 99 ? '99+' : i.badge}</span>}
            </span>
            <span>{i.label}</span>
          </NavLink>
        ))}
        {routerButton('bottom-item nav-button')}
      </nav>
    </div>
  );
}

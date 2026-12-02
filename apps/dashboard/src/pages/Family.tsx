import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { api, ChildSummary } from '../api';
import { useAuth } from '../auth';
import { errorText, formatBytes, formatDuration, formatRelative } from '../format';
import { usePolling } from '../usePolling';

export default function FamilyPage() {
  const { t } = useTranslation();
  const { me } = useAuth();
  const familyId = me!.families[0]?.id;
  const { data: children, error } = usePolling(() => api<ChildSummary[]>('GET', `/v1/families/${familyId}/children`), 10_000, [familyId]);

  return (
    <div className="stack">
      <div className="page-head">
        <h1>{t('family.title')}</h1>
        {!!children?.length && (
          <Link to="/children/new" className="btn primary">
            + {t('family.addChild')}
          </Link>
        )}
      </div>
      {error ? <div className="alert error">{errorText(error)}</div> : null}
      {!children && !error && <p className="muted">{t('common.loading')}</p>}
      {children?.length === 0 && (
        <div className="card empty">
          <span className="empty-icon" aria-hidden>
            👨‍👩‍👧
          </span>
          <p>{t('family.empty')}</p>
          <Link to="/children/new" className="btn primary big">
            + {t('family.addChild')}
          </Link>
        </div>
      )}
      <div className="grid">
        {children?.map((c) => (
          <ChildCard key={c.id} child={c} />
        ))}
      </div>
    </div>
  );
}

function ChildCard({ child: c }: { child: ChildSummary }) {
  const { t } = useTranslation();
  const online = c.onlineCount > 0;
  const state = c.deviceCount === 0 ? 'none' : online ? 'on' : 'off';
  const sentence =
    state === 'none' ? t('family.state.noDevice') : state === 'on' ? t('family.state.ok') : t('family.state.offline', { time: formatRelative(c.lastSeenAt) });

  return (
    <Link to={`/children/${c.id}`} className={`card child-card state-${state}`}>
      <div className="child-card-head">
        <span className="avatar" style={{ background: c.avatarColor }}>
          {c.name.slice(0, 1)}
        </span>
        <div className="child-card-title">
          <h2>{c.name}</h2>
          <span className={`status ${state}`}>{sentence}</span>
        </div>
      </div>
      <div className="stats">
        <div>
          <span className="stat-label">{t('family.screenToday')}</span>
          <strong>{formatDuration(c.today.screenSeconds)}</strong>
        </div>
        <div>
          <span className="stat-label">{t('family.dataToday')}</span>
          <strong>
            {formatBytes(c.today.dataBytes)}
            {c.controls.dailyQuotaMb ? <small className="muted"> / {formatBytes(c.controls.dailyQuotaMb * 1024 * 1024)}</small> : null}
          </strong>
        </div>
      </div>
      {(c.controls.internetPaused || c.controls.devicePaused) && (
        <div className="chips">
          {c.controls.internetPaused && <span className="chip warn">🌐 {t('family.internetPaused')}</span>}
          {c.controls.devicePaused && <span className="chip warn">🔒 {t('family.devicePaused')}</span>}
        </div>
      )}
      <span className="card-cta">{t('family.open')}</span>
    </Link>
  );
}

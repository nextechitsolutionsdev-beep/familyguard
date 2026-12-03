import { useTranslation } from 'react-i18next';
import { useNavigate } from 'react-router-dom';
import LanguageSwitch from '../components/LanguageSwitch';

export const ROLE_KEY = 'fg.role';
export const rememberedParent = () => localStorage.getItem(ROLE_KEY) === 'parent';

/** First screen in a browser: is this a parent, or someone setting up a child's phone? */
export default function WelcomePage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  return (
    <div className="auth-page">
      <div className="card auth-card">
        <div className="auth-head">
          <img src="/icon.svg" alt="" width={56} height={56} />
          <h1>{t('app.name')}</h1>
          <p className="muted">{t('welcome.question')}</p>
        </div>
        <button
          type="button"
          className="role-card"
          onClick={() => {
            localStorage.setItem(ROLE_KEY, 'parent');
            navigate('/login');
          }}
        >
          <span className="role-emoji" aria-hidden>👨‍👩‍👧</span>
          <span>
            <strong>{t('welcome.parent')}</strong>
            <small>{t('welcome.parentDesc')}</small>
          </span>
        </button>
        <button type="button" className="role-card" onClick={() => navigate('/get-app')}>
          <span className="role-emoji" aria-hidden>📱</span>
          <span>
            <strong>{t('welcome.child')}</strong>
            <small>{t('welcome.childDesc')}</small>
          </span>
        </button>
        <LanguageSwitch />
      </div>
    </div>
  );
}

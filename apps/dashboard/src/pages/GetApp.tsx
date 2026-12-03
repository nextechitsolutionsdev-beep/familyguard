import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import LanguageSwitch from '../components/LanguageSwitch';
import QrCode from '../components/QrCode';

/** For a child's phone: the app must be installed there (a website cannot protect a phone). */
export default function GetAppPage() {
  const { t } = useTranslation();
  const apkUrl = `${window.location.origin}/download/FamilyGuard-Child.apk`;
  const isAndroid = /Android/i.test(navigator.userAgent);
  return (
    <div className="auth-page">
      <div className="card auth-card">
        <div className="auth-head">
          <img src="/icon.svg" alt="" width={56} height={56} />
          <h1>{t('getApp.title')}</h1>
          <p className="muted">{t('getApp.why')}</p>
        </div>
        {isAndroid ? (
          <a className="btn primary big" href={apkUrl}>
            ⬇️ {t('getApp.download')}
          </a>
        ) : (
          <div className="center stack">
            <p>{t('getApp.scan')}</p>
            <div style={{ display: 'grid', placeItems: 'center' }}>
              <QrCode value={apkUrl} size={200} label={t('getApp.download')} />
            </div>
          </div>
        )}
        <ol className="steps">
          <li>{t('getApp.step1')}</li>
          <li>{t('getApp.step2')}</li>
          <li>{t('getApp.step3')}</li>
        </ol>
        <p className="muted small">{t('getApp.iphone')}</p>
        <p className="center">
          <Link to="/welcome">{t('common.back')}</Link>
        </p>
        <LanguageSwitch />
      </div>
    </div>
  );
}

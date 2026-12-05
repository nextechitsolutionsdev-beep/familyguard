import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useAuth } from '../auth';
import LanguageSwitch from '../components/LanguageSwitch';
import { applyTextSize, getTextSize, TEXT_SIZES, TextSize } from '../textSize';
import { setThemeChoice, ThemeChoice, themeChoice, THEMES } from '../theme';

const THEME_ICONS: Record<ThemeChoice, string> = { system: '📱', light: '☀️', dark: '🌙' };

export default function SettingsPage() {
  const { t } = useTranslation();
  const { me, logout } = useAuth();
  const [size, setSize] = useState<TextSize>(getTextSize());
  const [theme, setTheme] = useState<ThemeChoice>(themeChoice());
  useEffect(() => {
    const sync = () => setTheme(themeChoice());
    window.addEventListener('fg-theme', sync);
    return () => window.removeEventListener('fg-theme', sync);
  }, []);

  return (
    <div className="stack narrow-col">
      <h1>{t('settings.title')}</h1>
      <section className="card">
        <h2>{t('settings.textSize')}</h2>
        <p className="muted">{t('settings.textSizeHint')}</p>
        <div className="size-options" role="radiogroup">
          {(Object.keys(TEXT_SIZES) as TextSize[]).map((s) => (
            <button
              key={s}
              role="radio"
              aria-checked={size === s}
              className={size === s ? 'size-option active' : 'size-option'}
              style={{ fontSize: `${TEXT_SIZES[s]}px` }}
              onClick={() => {
                setSize(s);
                applyTextSize(s);
              }}
            >
              <span className="size-sample">أ A</span>
              {t(`settings.sizes.${s}`)}
            </button>
          ))}
        </div>
      </section>
      <section className="card">
        <h2>{t('settings.theme')}</h2>
        <div className="size-options" role="radiogroup">
          {THEMES.map((c) => (
            <button
              key={c}
              role="radio"
              aria-checked={theme === c}
              className={theme === c ? 'size-option active' : 'size-option'}
              onClick={() => {
                setTheme(c);
                setThemeChoice(c);
              }}
            >
              <span className="size-sample" aria-hidden>{THEME_ICONS[c]}</span>
              {t(`settings.themes.${c}`)}
            </button>
          ))}
        </div>
        <p className="muted">{t('settings.themeHint')}</p>
      </section>
      <section className="card">
        <h2>{t('common.language')}</h2>
        <LanguageSwitch />
        <p className="muted">{t('settings.languageHint')}</p>
      </section>
      {(window as any).FamilyGuardApp && (
        <section className="card">
          <h2>📱 {t('settings.appMode')}</h2>
          <p className="muted">{t('settings.appModeHint')}</p>
          <button className="btn" onClick={() => (window as any).FamilyGuardApp.switchToChildMode()}>
            {t('settings.switchToChild')}
          </button>
        </section>
      )}
      <section className="card">
        <h2>{t('settings.profile')}</h2>
        <p className="big-text">{me?.displayName}</p>
        <p className="muted" dir="ltr">
          {me?.email}
        </p>
        <button className="btn ghost danger" onClick={logout}>
          {t('common.logout')}
        </button>
      </section>
    </div>
  );
}

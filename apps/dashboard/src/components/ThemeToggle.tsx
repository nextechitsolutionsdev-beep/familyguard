import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { setThemeChoice, ThemeChoice, themeChoice } from '../theme';

const NEXT: Record<ThemeChoice, ThemeChoice> = { system: 'light', light: 'dark', dark: 'system' };
const ICON: Record<ThemeChoice, string> = { system: '📱', light: '☀️', dark: '🌙' };

/** One tap switches Automatic → Light → Dark. The label says what is on now. */
export default function ThemeToggle() {
  const { t } = useTranslation();
  const [choice, setChoice] = useState<ThemeChoice>(themeChoice());
  // Stay in step when the choice changes elsewhere (Settings page).
  useEffect(() => {
    const sync = () => setChoice(themeChoice());
    window.addEventListener('fg-theme', sync);
    return () => window.removeEventListener('fg-theme', sync);
  }, []);
  const label = `${t('settings.theme')}: ${t(`settings.themes.${choice}`)}`;
  return (
    <button
      type="button"
      className="theme-toggle"
      title={label}
      aria-label={label}
      onClick={() => {
        const next = NEXT[choice];
        setChoice(next);
        setThemeChoice(next);
      }}
    >
      <span aria-hidden>{ICON[choice]}</span>
      <span className="theme-toggle-text">{t(`settings.themes.${choice}`)}</span>
    </button>
  );
}

import { useTranslation } from 'react-i18next';
import { api, tokens } from '../api';
import { applyLanguage, Lang, LANGUAGES } from '../i18n';

/** Switches the dashboard language (and direction). Also saves it to the parent's account. */
export default function LanguageSwitch({ compact = false }: { compact?: boolean }) {
  const { i18n, t } = useTranslation();
  const change = (lang: Lang) => {
    applyLanguage(lang);
    if (tokens.access) void api('PATCH', '/v1/me', { locale: lang }).catch(() => undefined);
  };
  return (
    <div className={compact ? 'lang-switch compact' : 'lang-switch'} role="group" aria-label={t('common.language')}>
      {LANGUAGES.map((l) => (
        <button key={l.code} type="button" className={i18n.language === l.code ? 'active' : ''} onClick={() => change(l.code)}>
          {compact ? l.code.toUpperCase() : l.label}
        </button>
      ))}
    </div>
  );
}

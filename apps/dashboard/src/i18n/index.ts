import i18n from 'i18next';
import { initReactI18next } from 'react-i18next';
import ar from './ar.json';
import en from './en.json';

/**
 * Translation setup. To add a language: create xx.json with the same keys,
 * add it to `resources` and to LANGUAGES (with its text direction).
 */
export const LANGUAGES = [
  { code: 'ar', label: 'العربية', dir: 'rtl' },
  { code: 'en', label: 'English', dir: 'ltr' },
] as const;
export type Lang = (typeof LANGUAGES)[number]['code'];

const STORAGE_KEY = 'fg.lang';

function initialLanguage(): Lang {
  const saved = localStorage.getItem(STORAGE_KEY);
  if (saved && LANGUAGES.some((l) => l.code === saved)) return saved as Lang;
  return 'ar'; // Arabic is the default for Egypt and Arab countries.
}

/** Applies language + text direction to the whole page (RTL for Arabic). */
export function applyLanguage(lang: Lang) {
  const meta = LANGUAGES.find((l) => l.code === lang)!;
  document.documentElement.lang = lang;
  document.documentElement.dir = meta.dir;
  localStorage.setItem(STORAGE_KEY, lang);
  void i18n.changeLanguage(lang);
}

void i18n.use(initReactI18next).init({
  resources: { ar: { translation: ar }, en: { translation: en } },
  lng: initialLanguage(),
  fallbackLng: 'en',
  interpolation: { escapeValue: false },
});
applyLanguage(i18n.language as Lang);

/** Locale used for numbers/dates: Egyptian Arabic or English. */
export const intlLocale = () => (i18n.language === 'ar' ? 'ar-EG' : 'en-GB');

export default i18n;

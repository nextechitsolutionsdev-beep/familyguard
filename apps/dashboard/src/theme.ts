/**
 * Light / dark theme. The default ("system") follows the phone or computer setting and updates live
 * when it changes. The choice is kept on this device only (like the language before sign-in).
 * Inside the Android app the choice is also passed to the native screens (Router, pairing).
 */
export const THEMES = ['system', 'light', 'dark'] as const;
export type ThemeChoice = (typeof THEMES)[number];

const STORAGE_KEY = 'fg.theme';
const media = typeof window !== 'undefined' && window.matchMedia ? window.matchMedia('(prefers-color-scheme: dark)') : null;

export function themeChoice(): ThemeChoice {
  const saved = localStorage.getItem(STORAGE_KEY);
  return (THEMES as readonly string[]).includes(saved ?? '') ? (saved as ThemeChoice) : 'system';
}

function resolved(choice: ThemeChoice): 'light' | 'dark' {
  if (choice === 'system') return media?.matches ? 'dark' : 'light';
  return choice;
}

function paint() {
  const mode = resolved(themeChoice());
  document.documentElement.dataset.theme = mode;
  document.querySelector('meta[name="theme-color"]')?.setAttribute('content', mode === 'dark' ? '#18222f' : '#3557e6');
}

export function setThemeChoice(choice: ThemeChoice) {
  localStorage.setItem(STORAGE_KEY, choice);
  window.dispatchEvent(new Event('fg-theme'));
  paint();
  try {
    (window as any).FamilyGuardApp?.setTheme?.(choice);
  } catch {
    /* older app versions have no setTheme */
  }
}

paint();
media?.addEventListener?.('change', paint);

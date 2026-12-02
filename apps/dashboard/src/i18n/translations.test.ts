import { describe, expect, it } from 'vitest';
import ar from './ar.json';
import en from './en.json';

/** Flattens {"a":{"b":"x"}} into ["a.b"]. */
function keys(obj: Record<string, unknown>, prefix = ''): string[] {
  return Object.entries(obj).flatMap(([k, v]) =>
    v && typeof v === 'object' ? keys(v as Record<string, unknown>, `${prefix}${k}.`) : [`${prefix}${k}`],
  );
}

// i18next plural forms differ per language (Arabic has more), so compare base keys.
const base = (k: string) => k.replace(/_(zero|one|two|few|many|other)$/, '');

describe('translations', () => {
  it('Arabic and English have exactly the same keys', () => {
    expect([...new Set(keys(ar).map(base))].sort()).toEqual([...new Set(keys(en).map(base))].sort());
  });

  it('no translation is empty', () => {
    for (const [name, lang] of [['ar', ar], ['en', en]] as const) {
      const flat = keys(lang);
      for (const k of flat) {
        const value = k.split('.').reduce<any>((o, p) => o[p], lang);
        expect(`${name}:${k}:${String(value).trim().length > 0}`).toBe(`${name}:${k}:true`);
      }
    }
  });

  it('every API error code used by the backend has a message', () => {
    for (const code of ['INVALID_CREDENTIALS', 'EMAIL_TAKEN', 'VALIDATION_ERROR', 'RATE_LIMITED', 'APP_PROTECTED', 'UNAUTHORIZED', 'NETWORK']) {
      expect((ar.errors as Record<string, string>)[code]).toBeTruthy();
      expect((en.errors as Record<string, string>)[code]).toBeTruthy();
    }
  });
});

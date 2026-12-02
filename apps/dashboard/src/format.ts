import i18n, { intlLocale } from './i18n';

const num = (n: number, digits = 0) => new Intl.NumberFormat(intlLocale(), { maximumFractionDigits: digits }).format(n);

/** "1h 25m" / "١ س ٢٥ د" style durations. */
export function formatDuration(seconds: number): string {
  const ar = i18n.language === 'ar';
  const h = Math.floor(seconds / 3600);
  const m = Math.round((seconds % 3600) / 60);
  if (h === 0) return ar ? `${num(m)} دقيقة` : `${num(m)} min`;
  return ar ? `${num(h)} س ${num(m)} د` : `${num(h)}h ${num(m)}m`;
}

/** Bytes in MB/GB, localized. */
export function formatBytes(bytes: number): string {
  const ar = i18n.language === 'ar';
  const mb = bytes / (1024 * 1024);
  if (mb >= 1024) return `${num(mb / 1024, 2)} ${ar ? 'جيجا' : 'GB'}`;
  return `${num(mb, mb < 10 ? 1 : 0)} ${ar ? 'ميجا' : 'MB'}`;
}

export function formatTime(iso: string): string {
  return new Intl.DateTimeFormat(intlLocale(), { hour: 'numeric', minute: '2-digit' }).format(new Date(iso));
}

export function formatRelative(iso: string | null): string {
  if (!iso) return i18n.t('common.never');
  const diff = (new Date(iso).getTime() - Date.now()) / 1000;
  const rtf = new Intl.RelativeTimeFormat(intlLocale(), { numeric: 'auto' });
  const abs = Math.abs(diff);
  if (abs < 60) return rtf.format(Math.round(diff), 'second');
  if (abs < 3600) return rtf.format(Math.round(diff / 60), 'minute');
  if (abs < 86400) return rtf.format(Math.round(diff / 3600), 'hour');
  return rtf.format(Math.round(diff / 86400), 'day');
}

export function formatDay(date: string): string {
  return new Intl.DateTimeFormat(intlLocale(), { weekday: 'short' }).format(new Date(`${date}T12:00:00Z`));
}

/** Translates an API error code into the user's language. */
export function errorText(err: unknown): string {
  const code = (err as any)?.code ?? 'UNKNOWN';
  return i18n.exists(`errors.${code}`) ? i18n.t(`errors.${code}`) : i18n.t('errors.UNKNOWN');
}

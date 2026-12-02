import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { api, DailyUsage, WeekUsage } from '../../api';
import { useUi } from '../../components/ui';
import { errorText, formatBytes, formatDay } from '../../format';
import { usePolling } from '../../usePolling';
import type { ChildCtx } from '../Child';

export default function InternetTab({ child, refresh }: ChildCtx) {
  const { t } = useTranslation();
  const { data: today } = usePolling(() => api<DailyUsage>('GET', `/v1/children/${child.id}/usage`), 30_000, [child.id]);
  const { data: week } = usePolling(() => api<WeekUsage>('GET', `/v1/children/${child.id}/usage/week`), 60_000, [child.id]);
  const quota = child.controls.dailyQuotaMb;
  const [enabled, setEnabled] = useState(quota !== null);
  const [amount, setAmount] = useState(quota ? (quota >= 1024 && quota % 1024 === 0 ? quota / 1024 : quota) : 1);
  const [unit, setUnit] = useState<'mb' | 'gb'>(quota && quota % 1024 !== 0 ? 'mb' : 'gb');
  const ui = useUi();

  useEffect(() => setEnabled(quota !== null), [quota]);

  async function save() {
    const mb = enabled ? Math.round(unit === 'gb' ? amount * 1024 : amount) : null;
    try {
      await api('PUT', `/v1/children/${child.id}/internet/quota`, { dailyQuotaMb: mb });
      await refresh();
      ui.toast(t('common.saved'));
    } catch (e) {
      ui.toast(errorText(e), 'error');
    }
  }

  const used = (today?.totals.wifiBytes ?? 0) + (today?.totals.mobileBytes ?? 0);
  const quotaBytes = quota ? quota * 1024 * 1024 : null;
  const pct = quotaBytes ? Math.min(100, (used / quotaBytes) * 100) : 0;
  const maxDay = Math.max(1, ...(week?.days.map((d) => d.dataBytes) ?? [1]));

  return (
    <div className="stack">
      <section className="card">
        <h2>{t('internet.usedToday')}</h2>
        <div className="stats big">
          <div>
            <span className="muted">{t('internet.wifi')}</span>
            <strong>{formatBytes(today?.totals.wifiBytes ?? 0)}</strong>
          </div>
          <div>
            <span className="muted">{t('internet.mobile')}</span>
            <strong>{formatBytes(today?.totals.mobileBytes ?? 0)}</strong>
          </div>
        </div>
        {quotaBytes && (
          <>
            <div className="meter" aria-valuenow={Math.round(pct)} role="meter">
              <span className={pct >= 100 ? 'meter-fill over' : 'meter-fill'} style={{ width: `${pct}%` }} />
            </div>
            <p className="muted">
              {formatBytes(used)} / {formatBytes(quotaBytes)} · {used >= quotaBytes ? t('internet.exceeded') : t('internet.remaining', { value: formatBytes(quotaBytes - used) })}
            </p>
          </>
        )}
      </section>

      <section className="card">
        <h2>{t('internet.quota')}</h2>
        <p className="muted">{t('internet.quotaHint')}</p>
        <label className="check">
          <input type="checkbox" checked={!enabled} onChange={(e) => setEnabled(!e.target.checked)} />
          <span>{t('internet.noQuota')}</span>
        </label>
        {enabled && (
          <div className="inline-row">
            <input type="number" dir="ltr" min={1} step="any" value={amount} onChange={(e) => setAmount(Number(e.target.value))} />
            <select value={unit} onChange={(e) => setUnit(e.target.value as 'mb' | 'gb')}>
              <option value="mb">{t('internet.mb')}</option>
              <option value="gb">{t('internet.gb')}</option>
            </select>
          </div>
        )}
        <button className="btn primary" onClick={save}>
          {t('common.save')}
        </button>
      </section>

      <section className="card">
        <h2>{t('internet.week')}</h2>
        <div className="week-chart">
          {week?.days.map((d) => (
            <div key={d.date} className="week-col" title={formatBytes(d.dataBytes)}>
              <span className="week-value">{d.dataBytes > 0 ? formatBytes(d.dataBytes) : ''}</span>
              <span className="week-bar" style={{ height: `${(d.dataBytes / maxDay) * 100}%` }} />
              <span className="week-day">{formatDay(d.date)}</span>
            </div>
          ))}
        </div>
      </section>
    </div>
  );
}

import { Injectable } from '@nestjs/common';
import { notFound } from '../common/errors';
import { DatabaseService, Queryable } from '../database/database.service';

/**
 * The "effective policy document" sent to child devices.
 * Devices enforce it locally (also offline), so it must be self-contained.
 * Shape is versioned by `schemaVersion`; keep in sync with the Android `PolicyDocument` model.
 */
export interface PolicyDocument {
  schemaVersion: 1;
  version: number;
  childId: string;
  timezone: string;
  generatedAt: string;
  device: { paused: boolean; pausedUntil: string | null };
  internet: { paused: boolean; pausedUntil: string | null; dailyQuotaMb: number | null };
  blockNewApps: boolean;
  apps: { packageName: string; action: 'block' | 'limit' | 'always_allow'; dailyLimitMinutes: number | null }[];
  /** Website filtering, enforced by the DNS filter in the phone's local VPN. */
  web: { adultFilter: boolean; safeSearch: boolean; blockedDomains: string[]; allowedDomains: string[] };
}

/** A pause is active if it is switched on and its end time (if any) is still in the future. */
export function isActive(paused: boolean, until: Date | null, now = new Date()): boolean {
  return paused && (until === null || until.getTime() > now.getTime());
}

@Injectable()
export class PolicyService {
  constructor(private readonly db: DatabaseService) {}

  /** Must be called (in the same transaction) after every change that affects the policy. */
  async bumpVersion(childId: string, q: Queryable = this.db): Promise<number> {
    const { rows } = await q.query('UPDATE children SET policy_version = policy_version + 1 WHERE id = $1 RETURNING policy_version', [
      childId,
    ]);
    return rows[0].policy_version;
  }

  async getVersion(childId: string): Promise<number> {
    const { rows } = await this.db.query('SELECT policy_version FROM children WHERE id = $1', [childId]);
    if (!rows.length) throw notFound('child');
    return rows[0].policy_version;
  }

  async compile(childId: string): Promise<PolicyDocument> {
    const { rows } = await this.db.query(
      `SELECT c.id, c.timezone, c.policy_version, cc.*
         FROM children c JOIN child_controls cc ON cc.child_id = c.id
        WHERE c.id = $1 AND c.deleted_at IS NULL`,
      [childId],
    );
    if (!rows.length) throw notFound('child');
    const c = rows[0];
    const rules = await this.db.query(
      `SELECT app_ref, action, daily_limit_minutes FROM app_rules
        WHERE child_id = $1 AND platform = 'android' ORDER BY app_ref`,
      [childId],
    );
    const web = await this.db.query('SELECT domain, action FROM web_rules WHERE child_id = $1 ORDER BY domain', [childId]);
    const now = new Date();
    const devicePaused = isActive(c.device_paused, c.device_paused_until, now);
    const internetPaused = isActive(c.internet_paused, c.internet_paused_until, now);
    return {
      schemaVersion: 1,
      version: c.policy_version,
      childId: c.id,
      timezone: c.timezone,
      generatedAt: now.toISOString(),
      device: { paused: devicePaused, pausedUntil: devicePaused && c.device_paused_until ? c.device_paused_until.toISOString() : null },
      internet: {
        paused: internetPaused,
        pausedUntil: internetPaused && c.internet_paused_until ? c.internet_paused_until.toISOString() : null,
        dailyQuotaMb: c.daily_quota_mb,
      },
      blockNewApps: c.block_new_apps,
      apps: rules.rows.map((r) => ({ packageName: r.app_ref, action: r.action, dailyLimitMinutes: r.daily_limit_minutes })),
      web: {
        adultFilter: c.web_adult_filter,
        safeSearch: c.web_safe_search,
        blockedDomains: web.rows.filter((r) => r.action === 'block').map((r) => r.domain),
        allowedDomains: web.rows.filter((r) => r.action === 'allow').map((r) => r.domain),
      },
    };
  }
}

import { Body, Controller, Delete, Get, Param, ParseUUIDPipe, Post, Put, UseGuards } from '@nestjs/common';
import { z } from 'zod';
import { AccessService } from '../access/access.service';
import { ParentAuthGuard } from '../auth/parent-auth.guard';
import { AuditService } from '../common/audit.service';
import { AppError, parse } from '../common/errors';
import { AuthUser, CurrentUser } from '../common/request';
import { DatabaseService } from '../database/database.service';
import { PolicyService } from '../policy/policy.service';

export const PACKAGE_NAME = z.string().regex(/^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+$/, 'Invalid package name').max(255);

const pauseSchema = z.object({ minutes: z.number().int().min(1).max(7 * 24 * 60).nullish() });
const quotaSchema = z.object({ dailyQuotaMb: z.number().int().min(1).max(1048576).nullable() });
const settingsSchema = z
  .object({
    blockNewApps: z.boolean().optional(),
    /** Minutes of silence before "phone offline" alert (5 min .. 24 h). */
    offlineAlertMinutes: z.number().int().min(5).max(1440).optional(),
  })
  .refine((v) => v.blockNewApps !== undefined || v.offlineAlertMinutes !== undefined, { message: 'Nothing to update' });
const ruleSchema = z
  .object({
    action: z.enum(['allow', 'block', 'limit', 'always_allow']),
    dailyLimitMinutes: z.number().int().min(1).max(1440).nullish(),
  })
  .refine((r) => r.action !== 'limit' || !!r.dailyLimitMinutes, { message: 'dailyLimitMinutes is required for limit', path: ['dailyLimitMinutes'] });

/** Packages that must never be blocked (phone, emergency, settings, FamilyGuard itself). */
export const PROTECTED_PACKAGES = new Set([
  'com.familyguard.child',
  'com.android.phone',
  'com.android.server.telecom',
  'com.android.emergency',
  'com.google.android.dialer',
  'com.samsung.android.dialer',
  'com.android.dialer',
  'com.android.settings',
  'com.android.systemui',
]);

@Controller('v1/children/:childId')
@UseGuards(ParentAuthGuard)
export class ControlsController {
  constructor(
    private readonly db: DatabaseService,
    private readonly access: AccessService,
    private readonly policy: PolicyService,
    private readonly audit: AuditService,
  ) {}

  /** The exact policy the child's devices will enforce (useful for the dashboard and debugging). */
  @Get('policy')
  async getPolicy(@CurrentUser() user: AuthUser, @Param('childId', ParseUUIDPipe) childId: string) {
    await this.access.assertChildAccess(user.id, childId);
    return this.policy.compile(childId);
  }

  @Post('internet/pause')
  pauseInternet(@CurrentUser() u: AuthUser, @Param('childId', ParseUUIDPipe) childId: string, @Body() body: unknown) {
    const { minutes } = parse(pauseSchema, body);
    return this.setPause(u, childId, 'internet', true, minutes ?? null);
  }

  @Delete('internet/pause')
  resumeInternet(@CurrentUser() u: AuthUser, @Param('childId', ParseUUIDPipe) childId: string) {
    return this.setPause(u, childId, 'internet', false, null);
  }

  @Post('device/pause')
  pauseDevice(@CurrentUser() u: AuthUser, @Param('childId', ParseUUIDPipe) childId: string, @Body() body: unknown) {
    const { minutes } = parse(pauseSchema, body);
    return this.setPause(u, childId, 'device', true, minutes ?? null);
  }

  @Delete('device/pause')
  resumeDevice(@CurrentUser() u: AuthUser, @Param('childId', ParseUUIDPipe) childId: string) {
    return this.setPause(u, childId, 'device', false, null);
  }

  @Put('internet/quota')
  async setQuota(@CurrentUser() u: AuthUser, @Param('childId', ParseUUIDPipe) childId: string, @Body() body: unknown) {
    const child = await this.access.assertChildAccess(u.id, childId);
    const { dailyQuotaMb } = parse(quotaSchema, body);
    await this.db.tx(async (q) => {
      await q.query('UPDATE child_controls SET daily_quota_mb = $2, updated_at = now() WHERE child_id = $1', [childId, dailyQuotaMb]);
      await this.policy.bumpVersion(childId, q);
      await this.audit.log({ familyId: child.family_id, actorType: 'user', actorId: u.id, action: 'internet.quota', targetType: 'child', targetId: childId, metadata: { dailyQuotaMb } }, q);
    });
    return this.policy.compile(childId);
  }

  @Put('settings')
  async setSettings(@CurrentUser() u: AuthUser, @Param('childId', ParseUUIDPipe) childId: string, @Body() body: unknown) {
    const child = await this.access.assertChildAccess(u.id, childId);
    const input = parse(settingsSchema, body);
    await this.db.tx(async (q) => {
      if (input.blockNewApps !== undefined) {
        await q.query('UPDATE child_controls SET block_new_apps = $2, updated_at = now() WHERE child_id = $1', [childId, input.blockNewApps]);
        await this.policy.bumpVersion(childId, q);
      }
      if (input.offlineAlertMinutes !== undefined) {
        await q.query('UPDATE children SET offline_alert_minutes = $2 WHERE id = $1', [childId, input.offlineAlertMinutes]);
      }
      await this.audit.log({ familyId: child.family_id, actorType: 'user', actorId: u.id, action: 'settings.update', targetType: 'child', targetId: childId, metadata: input }, q);
    });
    return this.policy.compile(childId);
  }

  /** Apps installed on the child's devices, merged with rules and today's usage. */
  @Get('apps')
  async listApps(@CurrentUser() u: AuthUser, @Param('childId', ParseUUIDPipe) childId: string) {
    await this.access.assertChildAccess(u.id, childId);
    const { rows } = await this.db.query(
      `WITH installed AS (
         SELECT a.app_ref, max(a.label) AS label, bool_and(a.is_system) AS is_system, min(a.first_seen_at) AS first_seen_at,
                -- most "visible" kind wins across devices; any known icon
                CASE WHEN bool_or(a.kind = 'important') THEN 'important' WHEN bool_or(a.kind = 'system') THEN 'system' ELSE 'essential' END AS kind,
                max(a.icon_hash) AS icon_hash
           FROM device_apps a JOIN devices d ON d.id = a.device_id
          WHERE d.child_id = $1 AND d.status = 'active' AND a.removed_at IS NULL
          GROUP BY a.app_ref
       ), today AS (
         SELECT u.app_ref, sum(u.foreground_seconds)::int AS seconds, sum(u.blocked_attempts)::int AS blocked
           FROM usage_daily u JOIN devices d ON d.id = u.device_id JOIN children c ON c.id = d.child_id
          WHERE d.child_id = $1 AND u.local_date = (now() AT TIME ZONE c.timezone)::date
          GROUP BY u.app_ref
       )
       SELECT COALESCE(i.app_ref, r.app_ref) AS app_ref, i.label, COALESCE(i.is_system,false) AS is_system,
              i.first_seen_at, (i.app_ref IS NOT NULL) AS installed, COALESCE(i.kind, 'important') AS kind, i.icon_hash,
              r.action, r.daily_limit_minutes, COALESCE(t.seconds,0) AS seconds_today, COALESCE(t.blocked,0) AS blocked_today
         FROM installed i
         FULL OUTER JOIN (SELECT * FROM app_rules WHERE child_id = $1 AND platform = 'android') r ON r.app_ref = i.app_ref
         LEFT JOIN today t ON t.app_ref = COALESCE(i.app_ref, r.app_ref)
        ORDER BY seconds_today DESC, lower(COALESCE(i.label, r.app_ref))`,
      [childId],
    );
    // Phone/settings/home-screen apps can't be blocked, so they are not shown at all.
    return rows
      .filter((r) => r.kind !== 'essential' && !PROTECTED_PACKAGES.has(r.app_ref))
      .map((r) => ({
      packageName: r.app_ref,
      kind: r.kind as 'important' | 'system',
      iconHash: r.icon_hash as string | null,
      label: r.label ?? r.app_ref,
      isSystem: r.is_system,
      installed: r.installed,
      protected: PROTECTED_PACKAGES.has(r.app_ref),
      rule: r.action ? { action: r.action, dailyLimitMinutes: r.daily_limit_minutes } : { action: 'allow', dailyLimitMinutes: null },
      todaySeconds: r.seconds_today,
      todayBlockedAttempts: r.blocked_today,
      firstSeenAt: r.first_seen_at ? new Date(r.first_seen_at).toISOString() : null,
    }));
  }

  @Put('apps/:packageName/rule')
  async setRule(
    @CurrentUser() u: AuthUser,
    @Param('childId', ParseUUIDPipe) childId: string,
    @Param('packageName') rawPackage: string,
    @Body() body: unknown,
  ) {
    const child = await this.access.assertChildAccess(u.id, childId);
    const packageName = parse(PACKAGE_NAME, rawPackage);
    const rule = parse(ruleSchema, body);
    if (PROTECTED_PACKAGES.has(packageName) && (rule.action === 'block' || rule.action === 'limit')) {
      throw new AppError(400, 'APP_PROTECTED', 'This app is required by the phone and cannot be blocked');
    }
    await this.db.tx(async (q) => {
      if (rule.action === 'allow') {
        await q.query("DELETE FROM app_rules WHERE child_id = $1 AND platform = 'android' AND app_ref = $2", [childId, packageName]);
      } else {
        await q.query(
          `INSERT INTO app_rules (child_id, platform, app_ref, action, daily_limit_minutes)
           VALUES ($1,'android',$2,$3,$4)
           ON CONFLICT (child_id, platform, app_ref)
           DO UPDATE SET action = EXCLUDED.action, daily_limit_minutes = EXCLUDED.daily_limit_minutes, updated_at = now()`,
          [childId, packageName, rule.action, rule.action === 'limit' ? rule.dailyLimitMinutes : null],
        );
      }
      await this.policy.bumpVersion(childId, q);
      await this.audit.log({ familyId: child.family_id, actorType: 'user', actorId: u.id, action: 'app_rule.set', targetType: 'app', targetId: packageName, metadata: rule }, q);
    });
    return { packageName, rule: { action: rule.action, dailyLimitMinutes: rule.action === 'limit' ? rule.dailyLimitMinutes : null } };
  }

  private async setPause(u: AuthUser, childId: string, what: 'internet' | 'device', on: boolean, minutes: number | null) {
    const child = await this.access.assertChildAccess(u.id, childId);
    await this.db.tx(async (q) => {
      // Column names come from a fixed whitelist ('internet' | 'device'), never from user input.
      await q.query(
        `UPDATE child_controls SET ${what}_paused = $2,
                ${what}_paused_until = CASE WHEN $2 AND $3::int IS NOT NULL THEN now() + make_interval(mins => $3::int) ELSE NULL END,
                updated_at = now()
          WHERE child_id = $1`,
        [childId, on, minutes],
      );
      await this.policy.bumpVersion(childId, q);
      await this.audit.log({ familyId: child.family_id, actorType: 'user', actorId: u.id, action: `${what}.${on ? 'pause' : 'resume'}`, targetType: 'child', targetId: childId, metadata: { minutes } }, q);
    });
    return this.policy.compile(childId);
  }
}

import { Body, Controller, Delete, Get, HttpCode, Param, ParseUUIDPipe, Patch, Post, UseGuards } from '@nestjs/common';
import { z } from 'zod';
import { AccessService } from '../access/access.service';
import { ParentAuthGuard } from '../auth/parent-auth.guard';
import { AuditService } from '../common/audit.service';
import { AppError, parse } from '../common/errors';
import { AuthUser, CurrentUser } from '../common/request';
import { DatabaseService } from '../database/database.service';
import { ONLINE_WINDOW_SECONDS } from '../devices/devices.controller';

/** Current version of the guardian-consent text shown in the dashboard. */
export const CONSENT_VERSION = '2026-11-v1';

const isValidTimezone = (tz: string) => {
  try {
    new Intl.DateTimeFormat('en', { timeZone: tz });
    return true;
  } catch {
    return false;
  }
};

const timezone = z.string().max(64).refine(isValidTimezone, 'Unknown time zone');
const color = z.string().regex(/^#[0-9a-fA-F]{6}$/);

/** The child's own Google account (optional): lets the child link their phone by signing in with it. */
const googleEmail = z.string().trim().toLowerCase().email().max(254).nullish();

const createSchema = z.object({
  name: z.string().trim().min(1).max(60),
  googleEmail,
  birthYear: z.number().int().min(1990).max(2100).nullish(),
  timezone: timezone.default('Africa/Cairo'),
  avatarColor: color.optional(),
  consent: z.object({ accepted: z.literal(true), version: z.string().max(40) }),
});
const updateSchema = z.object({
  name: z.string().trim().min(1).max(60).optional(),
  googleEmail,
  birthYear: z.number().int().min(1990).max(2100).nullish(),
  timezone: timezone.optional(),
  avatarColor: color.optional(),
});

@Controller('v1')
@UseGuards(ParentAuthGuard)
export class ChildrenController {
  constructor(
    private readonly db: DatabaseService,
    private readonly access: AccessService,
    private readonly audit: AuditService,
  ) {}

  /** Family overview: every child with live status and today's totals. */
  @Get('families/:familyId/children')
  async list(@CurrentUser() user: AuthUser, @Param('familyId', ParseUUIDPipe) familyId: string) {
    await this.access.assertFamilyMember(user.id, familyId);
    const { rows } = await this.db.query(
      `SELECT c.id, c.name, c.google_email, c.birth_year, c.timezone, c.avatar_color, c.policy_version, c.offline_alert_minutes,
              cc.internet_paused, cc.internet_paused_until, cc.device_paused, cc.device_paused_until, cc.daily_quota_mb,
              (SELECT count(*) FROM devices d WHERE d.child_id = c.id AND d.status = 'active')::int AS device_count,
              (SELECT count(*) FROM devices d WHERE d.child_id = c.id AND d.status = 'active'
                  AND d.last_seen_at > now() - make_interval(secs => $2))::int AS online_count,
              (SELECT max(d.last_seen_at) FROM devices d WHERE d.child_id = c.id AND d.status = 'active') AS last_seen_at,
              (SELECT COALESCE(sum(u.foreground_seconds),0) FROM usage_daily u JOIN devices d ON d.id = u.device_id
                  WHERE d.child_id = c.id AND u.local_date = (now() AT TIME ZONE c.timezone)::date)::int AS screen_seconds_today,
              (SELECT COALESCE(sum(x.rx_bytes + x.tx_bytes),0) FROM data_usage_daily x JOIN devices d ON d.id = x.device_id
                  WHERE d.child_id = c.id AND x.local_date = (now() AT TIME ZONE c.timezone)::date)::bigint AS data_bytes_today
         FROM children c JOIN child_controls cc ON cc.child_id = c.id
        WHERE c.family_id = $1 AND c.deleted_at IS NULL
        ORDER BY c.created_at`,
      [familyId, ONLINE_WINDOW_SECONDS],
    );
    return rows.map(toChildSummary);
  }

  @Post('families/:familyId/children')
  async create(@CurrentUser() user: AuthUser, @Param('familyId', ParseUUIDPipe) familyId: string, @Body() body: unknown) {
    await this.access.assertFamilyMember(user.id, familyId);
    const input = parse(createSchema, body);
    const childId = await this.db.tx(async (q) => {
      const { rows } = await q.query(
        `INSERT INTO children (family_id, name, birth_year, timezone, avatar_color, google_email)
         VALUES ($1,$2,$3,$4,COALESCE($5,'#4f7cff'),$6) RETURNING id`,
        [familyId, input.name, input.birthYear ?? null, input.timezone, input.avatarColor ?? null, input.googleEmail ?? null],
      ).catch(emailTaken);
      const id: string = rows[0].id;
      await q.query('INSERT INTO child_controls (child_id) VALUES ($1)', [id]);
      await q.query('INSERT INTO guardian_consents (family_id, child_id, user_id, consent_version) VALUES ($1,$2,$3,$4)', [
        familyId,
        id,
        user.id,
        input.consent.version,
      ]);
      await this.audit.log({ familyId, actorType: 'user', actorId: user.id, action: 'child.create', targetType: 'child', targetId: id }, q);
      return id;
    });
    return this.get(user, childId);
  }

  @Get('children/:childId')
  async get(@CurrentUser() user: AuthUser, @Param('childId', ParseUUIDPipe) childId: string) {
    const child = await this.access.assertChildAccess(user.id, childId);
    const all = await this.list(user, child.family_id);
    return all.find((c) => c.id === childId);
  }

  @Patch('children/:childId')
  async update(@CurrentUser() user: AuthUser, @Param('childId', ParseUUIDPipe) childId: string, @Body() body: unknown) {
    const child = await this.access.assertChildAccess(user.id, childId);
    const input = parse(updateSchema, body);
    await this.db.tx(async (q) => {
      await q.query(
        `UPDATE children SET name = COALESCE($2,name), timezone = COALESCE($3,timezone), avatar_color = COALESCE($4,avatar_color),
                birth_year = CASE WHEN $5::boolean THEN $6 ELSE birth_year END,
                google_email = CASE WHEN $7::boolean THEN $8 ELSE google_email END,
                policy_version = policy_version + CASE WHEN $3 IS NOT NULL THEN 1 ELSE 0 END
          WHERE id = $1`,
        [childId, input.name ?? null, input.timezone ?? null, input.avatarColor ?? null, input.birthYear !== undefined, input.birthYear ?? null,
         input.googleEmail !== undefined, input.googleEmail ?? null],
      ).catch(emailTaken);
      await this.audit.log({ familyId: child.family_id, actorType: 'user', actorId: user.id, action: 'child.update', targetType: 'child', targetId: childId, metadata: input }, q);
    });
    return this.get(user, childId);
  }

  @Delete('children/:childId')
  @HttpCode(204)
  async remove(@CurrentUser() user: AuthUser, @Param('childId', ParseUUIDPipe) childId: string) {
    const child = await this.access.assertChildAccess(user.id, childId);
    await this.db.tx(async (q) => {
      await q.query('UPDATE children SET deleted_at = now() WHERE id = $1', [childId]);
      await q.query("UPDATE devices SET status = 'retired', retired_at = now() WHERE child_id = $1 AND status = 'active'", [childId]);
      await this.audit.log({ familyId: child.family_id, actorType: 'user', actorId: user.id, action: 'child.delete', targetType: 'child', targetId: childId }, q);
    });
  }
}

const iso = (d: Date | null) => (d ? new Date(d).toISOString() : null);
const active = (on: boolean, until: Date | null) => on && (!until || new Date(until).getTime() > Date.now());

/** Unique-index violation on children.google_email -> a readable error. */
function emailTaken(err: any): never {
  if (err?.code === '23505' && String(err?.constraint ?? '').includes('google_email')) {
    throw new AppError(409, 'CHILD_EMAIL_TAKEN', 'This Google account is already linked to another child');
  }
  throw err;
}

export function toChildSummary(r: any) {
  return {
    id: r.id,
    name: r.name,
    googleEmail: r.google_email ?? null,
    birthYear: r.birth_year,
    timezone: r.timezone,
    avatarColor: r.avatar_color,
    policyVersion: r.policy_version,
    offlineAlertMinutes: r.offline_alert_minutes,
    deviceCount: r.device_count,
    onlineCount: r.online_count,
    lastSeenAt: iso(r.last_seen_at),
    today: { screenSeconds: r.screen_seconds_today, dataBytes: r.data_bytes_today },
    controls: {
      internetPaused: active(r.internet_paused, r.internet_paused_until),
      internetPausedUntil: active(r.internet_paused, r.internet_paused_until) ? iso(r.internet_paused_until) : null,
      devicePaused: active(r.device_paused, r.device_paused_until),
      devicePausedUntil: active(r.device_paused, r.device_paused_until) ? iso(r.device_paused_until) : null,
      dailyQuotaMb: r.daily_quota_mb,
    },
  };
}

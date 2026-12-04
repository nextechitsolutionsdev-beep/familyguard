import { createHash } from 'node:crypto';
import { Body, Controller, Get, Headers, HttpCode, Post, Put, Res, UseGuards } from '@nestjs/common';
import { Response } from 'express';
import { z } from 'zod';
import { GoogleService } from '../auth/google.service';
import { AuditService } from '../common/audit.service';
import { normalizeCode, randomToken, sha256 } from '../common/crypto';
import { AppError, parse } from '../common/errors';
import { RateLimit } from '../common/rate-limit';
import { AuthDevice, CurrentDevice } from '../common/request';
import { PACKAGE_NAME } from '../controls/controls.controller';
import { DatabaseService, Queryable } from '../database/database.service';
import { NotificationsService, NotificationType } from '../notifications/notifications.service';
import { PolicyService } from '../policy/policy.service';
import { baseDomain } from '../web/web.controller';
import { DeviceAuthGuard } from './device-auth.guard';

const text = (max: number) => z.string().trim().max(max);
const localDate = z.string().regex(/^\d{4}-\d{2}-\d{2}$/);

const deviceInfo = {
  mode: z.enum(['standard', 'protected']).default('standard'),
  device: z.object({
    model: text(100).optional(),
    manufacturer: text(100).optional(),
    osVersion: text(40).optional(),
    sdkInt: z.number().int().min(1).max(100).optional(),
    appVersion: text(40).optional(),
    /** SHA-256 of the phone's Android ID, computed on the phone. Only used so one phone gets one free trial. */
    installId: z.string().regex(/^[0-9a-f]{64}$/).nullish(),
  }),
  capabilities: z.array(text(40)).max(50).default([]),
};
const enrollSchema = z.object({ pairingCode: z.string().min(4).max(20), ...deviceInfo });
const googleEnrollSchema = z.object({ credential: z.string().min(20).max(4096), ...deviceInfo });
type DeviceInfo = Omit<z.infer<typeof enrollSchema>, 'pairingCode'>;

const heartbeatSchema = z.object({
  policyVersion: z.number().int().min(0).nullish(),
  appVersion: text(40).optional(),
  mode: z.enum(['standard', 'protected']).optional(),
  permissions: z.record(z.string().max(40), z.boolean()).default({}),
  vpnActive: z.boolean().optional(),
  capabilities: z.array(text(40)).max(50).optional(),
  battery: z.object({ level: z.number().int().min(0).max(100), charging: z.boolean() }).optional(),
  /** Device-admin "uninstall protection" switched on (Standard Mode, optional). */
  uninstallProtection: z.boolean().optional(),
});

const appsSchema = z.object({
  apps: z
    .array(
      z.object({
        packageName: PACKAGE_NAME,
        label: text(200).min(1),
        isSystem: z.boolean().default(false),
        kind: z.enum(['essential', 'important', 'system']).default('important'),
        iconHash: z.string().regex(/^[0-9a-f]{64}$/).nullish(),
      }),
    )
    .max(3000),
});

/** PNG icons, at most 64 KB each; the server recomputes the hash (clients can't choose it). */
const iconsSchema = z.object({
  icons: z.array(z.object({ hash: z.string().regex(/^[0-9a-f]{64}$/), png: z.string().max(90_000) })).min(1).max(50),
});
const PNG_MAGIC = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);

const counter = z.number().int().min(0).max(2_000_000_000);
const bytes = z.number().int().min(0).max(Number.MAX_SAFE_INTEGER);
const usageSchema = z.object({
  days: z
    .array(
      z.object({
        localDate,
        apps: z
          .array(z.object({ packageName: PACKAGE_NAME, foregroundSeconds: counter, launches: counter.default(0), blockedAttempts: counter.default(0) }))
          .max(3000)
          .default([]),
        data: z
          .array(z.object({ packageName: z.union([PACKAGE_NAME, z.literal('_other')]), network: z.enum(['wifi', 'mobile']), rxBytes: bytes, txBytes: bytes }))
          .max(6000)
          .default([]),
        /** Blocked website attempts (domain -> count); never the normal browsing history. */
        web: z
          .array(z.object({ domain: z.string().max(253).regex(/^[a-z0-9.-]+$/), count: counter }))
          .max(2000)
          .default([]),
      }),
    )
    .min(1)
    .max(10),
});

const EVENT_TYPES = [
  'vpn_revoked', 'vpn_restored', 'clock_changed', 'quota_reached', 'service_started', 'app_blocked', 'tamper_suspected',
  'device_shutdown', 'device_booted', 'admin_enabled', 'admin_disabled',
] as const;
/** Device event -> parent alert type. Events not listed are only recorded. */
const NOTIFY_EVENTS: Record<string, NotificationType> = {
  vpn_revoked: 'vpn_revoked',
  clock_changed: 'clock_changed',
  quota_reached: 'quota_reached',
  device_booted: 'device_rebooted',
  admin_disabled: 'uninstall_protection_off',
};
const eventsSchema = z.object({
  events: z
    .array(z.object({ type: z.enum(EVENT_TYPES), occurredAt: z.string().datetime({ offset: true }), payload: z.record(z.unknown()).default({}) }))
    .min(1)
    .max(200),
});

/** API used only by the FamilyGuard child app on the child's phone. */
@Controller('device/v1')
export class DeviceApiController {
  constructor(
    private readonly db: DatabaseService,
    private readonly policy: PolicyService,
    private readonly notifications: NotificationsService,
    private readonly audit: AuditService,
    private readonly google: GoogleService,
  ) {}

  /** Links a phone to a child using the one-time code shown in the parent dashboard. */
  @Post('enroll')
  @RateLimit(10, 60)
  async enroll(@Body() body: unknown) {
    const input = parse(enrollSchema, body);
    const secret = randomToken(32);
    return this.db.tx(async (q) => {
      const { rows } = await q.query(
        `UPDATE pairing_codes SET used_at = now()
          WHERE code_hash = $1 AND used_at IS NULL AND expires_at > now()
          RETURNING child_id`,
        [sha256(normalizeCode(input.pairingCode))],
      );
      if (!rows.length) throw new AppError(400, 'INVALID_PAIRING_CODE', 'The code is wrong or has expired');
      const childId: string = rows[0].child_id;
      const child = await q.query('SELECT id, name, family_id FROM children WHERE id = $1 AND deleted_at IS NULL', [childId]);
      if (!child.rows.length) throw new AppError(400, 'INVALID_PAIRING_CODE');
      return this.createDevice(q, child.rows[0], input, secret, 'device.enroll');
    });
  }

  /**
   * Links a phone by the child signing in with their own Google account, which the parent
   * registered on the child's profile. Proof of the account replaces the one-time code.
   */
  @Post('enroll/google')
  @RateLimit(10, 60)
  async enrollWithGoogle(@Body() body: unknown) {
    const input = parse(googleEnrollSchema, body);
    const identity = await this.google.verify(input.credential);
    const secret = randomToken(32);
    return this.db.tx(async (q) => {
      const child = await q.query(
        'SELECT id, name, family_id FROM children WHERE lower(google_email) = lower($1) AND deleted_at IS NULL',
        [identity.email],
      );
      if (!child.rows.length) {
        throw new AppError(404, 'CHILD_EMAIL_NOT_FOUND', 'No child profile uses this Google account', { email: identity.email });
      }
      return this.createDevice(q, child.rows[0], input, secret, 'device.enroll_google');
    });
  }

  /** Creates the device record for a child and returns its bearer token (shown once). */
  private async createDevice(q: Queryable, child: { id: string; name: string; family_id: string }, input: DeviceInfo, secret: string, action: string) {
    const childId = child.id;
    const d = input.device;
    const dev = await q.query(
      `INSERT INTO devices (child_id, model, manufacturer, os_version, sdk_int, app_version, mode, secret_hash, capabilities, last_seen_at)
       VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9, now()) RETURNING id`,
      [childId, d.model ?? null, d.manufacturer ?? null, d.osVersion ?? null, d.sdkInt ?? null, d.appVersion ?? null, input.mode, sha256(secret), JSON.stringify(input.capabilities)],
    );
    const deviceId: string = dev.rows[0].id;
    if (d.installId) await this.applyTrialLimit(q, deviceId, child.family_id, d.installId);
    await this.notifications.notifyForDevice(deviceId, 'device_enrolled', { model: d.model ?? null }, q);
    await this.audit.log({ familyId: child.family_id, actorType: 'device', actorId: deviceId, action, targetType: 'child', targetId: childId }, q);
    return { deviceId, deviceToken: `${deviceId}.${secret}`, child: { id: childId, name: child.name } };
  }

  /** One free trial per phone: a phone already used in a trial cannot start a fresh 30 days in a new account. */
  private async applyTrialLimit(q: Queryable, deviceId: string, familyId: string, installId: string) {
    const hw = sha256(`trial:${installId}`);
    await q.query('UPDATE devices SET hw_hash = $2 WHERE id = $1', [deviceId, hw]);
    await q.query('INSERT INTO device_trials (hw_hash, first_family_id) VALUES ($1, $2) ON CONFLICT (hw_hash) DO NOTHING', [hw, familyId]);
    await q.query(
      `UPDATE families f SET trial_ends_at = least(f.trial_ends_at, t.first_seen_at + interval '30 days')
         FROM device_trials t WHERE t.hw_hash = $2 AND f.id = $1`,
      [familyId, hw],
    );
  }

  /** Returns the signed-off policy; 304 when the device already has this version (ETag). */
  @Get('policy')
  @UseGuards(DeviceAuthGuard)
  async getPolicy(@CurrentDevice() dev: AuthDevice, @Headers('if-none-match') ifNoneMatch: string | undefined, @Res({ passthrough: true }) res: Response) {
    const version = await this.policy.getVersion(dev.childId);
    const etag = `"v${version}"`;
    res.setHeader('ETag', etag);
    res.setHeader('Cache-Control', 'no-store');
    if (ifNoneMatch === etag) {
      res.status(304);
      return;
    }
    return this.policy.compile(dev.childId);
  }

  @Post('heartbeat')
  @HttpCode(200)
  @UseGuards(DeviceAuthGuard)
  async heartbeat(@CurrentDevice() dev: AuthDevice, @Body() body: unknown) {
    const hb = parse(heartbeatSchema, body);
    await this.db.tx(async (q) => {
      const prev = await q.query('SELECT permission_state FROM devices WHERE id = $1 FOR UPDATE', [dev.id]);
      const before: Record<string, boolean> = prev.rows[0]?.permission_state ?? {};
      await q.query(
        `UPDATE devices SET permission_state = $2, vpn_active = COALESCE($3, vpn_active), app_version = COALESCE($4, app_version),
                last_policy_version_applied = COALESCE($5, last_policy_version_applied), mode = COALESCE($6, mode),
                capabilities = COALESCE($7, capabilities), battery_level = COALESCE($8, battery_level),
                charging = COALESCE($9, charging), uninstall_protection = COALESCE($10, uninstall_protection)
          WHERE id = $1`,
        [
          dev.id, JSON.stringify(hb.permissions), hb.vpnActive ?? null, hb.appVersion ?? null, hb.policyVersion ?? null, hb.mode ?? null,
          hb.capabilities ? JSON.stringify(hb.capabilities) : null, hb.battery?.level ?? null, hb.battery?.charging ?? null, hb.uninstallProtection ?? null,
        ],
      );
      // Alert the parent once when a permission that was granted is taken away.
      for (const [name, granted] of Object.entries(hb.permissions)) {
        if (before[name] === true && granted === false) {
          await this.notifications.notifyForDevice(dev.id, 'permission_lost', { permission: name }, q);
        }
      }
    });
    return { serverTime: new Date().toISOString(), policyVersion: await this.policy.getVersion(dev.childId) };
  }

  /** Full snapshot of launchable apps on the phone. */
  @Put('apps')
  @UseGuards(DeviceAuthGuard)
  async putApps(@CurrentDevice() dev: AuthDevice, @Body() body: unknown) {
    const { apps } = parse(appsSchema, body);
    const unique = [...new Map(apps.map((a) => [a.packageName, a])).values()];
    const refs = unique.map((a) => a.packageName);
    const result = await this.db.tx(async (q) => {
      const had = await q.query('SELECT count(*)::int AS n FROM device_apps WHERE device_id = $1', [dev.id]);
      const upsert = await q.query(
        `INSERT INTO device_apps (device_id, app_ref, label, is_system, kind, icon_hash)
         SELECT $1, t.ref, t.label, t.sys, t.kind, t.icon
           FROM unnest($2::text[], $3::text[], $4::boolean[], $5::text[], $6::text[]) AS t(ref, label, sys, kind, icon)
         ON CONFLICT (device_id, app_ref)
         DO UPDATE SET label = EXCLUDED.label, is_system = EXCLUDED.is_system, kind = EXCLUDED.kind,
                       icon_hash = COALESCE(EXCLUDED.icon_hash, device_apps.icon_hash), removed_at = NULL, updated_at = now()
         RETURNING app_ref, label, kind, (xmax = 0) AS inserted`,
        [dev.id, refs, unique.map((a) => a.label), unique.map((a) => a.isSystem), unique.map((a) => a.kind), unique.map((a) => a.iconHash ?? null)],
      );
      await q.query('UPDATE device_apps SET removed_at = now() WHERE device_id = $1 AND removed_at IS NULL AND NOT (app_ref = ANY($2::text[]))', [dev.id, refs]);
      const added = upsert.rows.filter((r) => r.inserted);
      // The first inventory is the baseline; afterwards each new app is reported to the parent.
      if (had.rows[0].n > 0) {
        for (const a of added.filter((x) => x.kind !== 'essential')) {
          await this.notifications.notifyForDevice(dev.id, 'app_installed', { packageName: a.app_ref, label: a.label }, q);
        }
      }
      // Tell the phone which icons we don't have yet, so it uploads only those.
      const hashes = [...new Set(unique.map((a) => a.iconHash).filter((h): h is string => !!h))];
      const known = hashes.length ? await q.query('SELECT hash FROM app_icons WHERE hash = ANY($1::text[])', [hashes]) : { rows: [] };
      const knownSet = new Set(known.rows.map((r: any) => r.hash));
      return { count: unique.length, newApps: had.rows[0].n > 0 ? added.length : 0, missingIcons: hashes.filter((h) => !knownSet.has(h)) };
    });
    return result;
  }

  @Put('icons')
  @UseGuards(DeviceAuthGuard)
  async putIcons(@CurrentDevice() _dev: AuthDevice, @Body() body: unknown) {
    const { icons } = parse(iconsSchema, body);
    let stored = 0;
    for (const icon of icons) {
      const png = Buffer.from(icon.png, 'base64');
      if (png.length > 64 * 1024 || !png.subarray(0, 8).equals(PNG_MAGIC)) continue;
      const hash = createHash('sha256').update(png).digest('hex');
      if (hash !== icon.hash) continue;
      const r = await this.db.query('INSERT INTO app_icons (hash, png) VALUES ($1,$2) ON CONFLICT (hash) DO NOTHING', [hash, png]);
      stored += r.rowCount ?? 0;
    }
    return { stored };
  }

  /** Daily running totals; re-sending the same day overwrites (idempotent, no double counting). */
  @Post('usage')
  @HttpCode(200)
  @UseGuards(DeviceAuthGuard)
  async postUsage(@CurrentDevice() dev: AuthDevice, @Body() body: unknown) {
    const { days } = parse(usageSchema, body);
    const today = new Date();
    for (const day of days) {
      const diffDays = (today.getTime() - new Date(`${day.localDate}T12:00:00Z`).getTime()) / 86_400_000;
      if (Number.isNaN(diffDays) || diffDays < -2 || diffDays > 10) throw new AppError(400, 'VALIDATION_ERROR', `localDate out of range: ${day.localDate}`);
    }
    await this.db.tx(async (q) => {
      for (const day of days) {
        if (day.apps.length) {
          await q.query(
            `INSERT INTO usage_daily (device_id, local_date, app_ref, foreground_seconds, launches, blocked_attempts)
             SELECT $1, $2::date, t.ref, t.fg, t.l, t.b FROM unnest($3::text[], $4::int[], $5::int[], $6::int[]) AS t(ref, fg, l, b)
             ON CONFLICT (device_id, local_date, app_ref) DO UPDATE SET foreground_seconds = EXCLUDED.foreground_seconds,
                launches = EXCLUDED.launches, blocked_attempts = EXCLUDED.blocked_attempts, updated_at = now()`,
            [dev.id, day.localDate, day.apps.map((a) => a.packageName), day.apps.map((a) => Math.min(a.foregroundSeconds, 86400)), day.apps.map((a) => a.launches), day.apps.map((a) => a.blockedAttempts)],
          );
        }
        if (day.web.length) {
          const res = await q.query(
            `INSERT INTO web_block_daily (device_id, local_date, domain, count)
             SELECT $1, $2::date, t.domain, t.cnt FROM unnest($3::text[], $4::int[]) AS t(domain, cnt)
             ON CONFLICT (device_id, local_date, domain) DO UPDATE SET count = EXCLUDED.count, updated_at = now()
             RETURNING domain, (xmax = 0) AS inserted`,
            [dev.id, day.localDate, day.web.map((w) => w.domain), day.web.map((w) => w.count)],
          );
          // One alert per upload listing the sites tried for the first time today.
          const fresh = [...new Set(res.rows.filter((r) => r.inserted).map((r) => baseDomain(r.domain)))];
          if (fresh.length) {
            const seen = await q.query(
              `SELECT DISTINCT domain FROM web_block_daily WHERE device_id = $1 AND local_date = $2::date AND NOT (domain = ANY($3::text[]))`,
              [dev.id, day.localDate, res.rows.filter((r) => r.inserted).map((r) => r.domain)],
            );
            const already = new Set(seen.rows.map((r) => baseDomain(r.domain)));
            const sites = fresh.filter((d) => !already.has(d));
            if (sites.length) await this.notifications.notifyForDevice(dev.id, 'web_blocked', { sites: sites.slice(0, 5), more: Math.max(0, sites.length - 5) }, q);
          }
        }
        if (day.data.length) {
          await q.query(
            `INSERT INTO data_usage_daily (device_id, local_date, app_ref, network, rx_bytes, tx_bytes)
             SELECT $1, $2::date, t.ref, t.net, t.rx, t.tx FROM unnest($3::text[], $4::text[], $5::bigint[], $6::bigint[]) AS t(ref, net, rx, tx)
             ON CONFLICT (device_id, local_date, app_ref, network) DO UPDATE SET rx_bytes = EXCLUDED.rx_bytes, tx_bytes = EXCLUDED.tx_bytes, updated_at = now()`,
            [dev.id, day.localDate, day.data.map((d) => d.packageName), day.data.map((d) => d.network), day.data.map((d) => d.rxBytes), day.data.map((d) => d.txBytes)],
          );
        }
      }
    });
    return { accepted: days.length };
  }

  @Post('events')
  @HttpCode(200)
  @UseGuards(DeviceAuthGuard)
  async postEvents(@CurrentDevice() dev: AuthDevice, @Body() body: unknown) {
    const { events } = parse(eventsSchema, body);
    await this.db.tx(async (q) => {
      for (const e of events) {
        await q.query('INSERT INTO device_events (device_id, type, payload, occurred_at) VALUES ($1,$2,$3,$4)', [dev.id, e.type, e.payload, e.occurredAt]);
        if (e.type === 'device_shutdown') {
          await q.query('UPDATE devices SET last_shutdown_at = GREATEST(COALESCE(last_shutdown_at, $2), $2) WHERE id = $1', [dev.id, e.occurredAt]);
        }
        if (e.type === 'device_booted') {
          await q.query('UPDATE devices SET last_boot_at = GREATEST(COALESCE(last_boot_at, $2), $2) WHERE id = $1', [dev.id, e.occurredAt]);
        }
        const alert = NOTIFY_EVENTS[e.type];
        if (alert) await this.notifications.notifyForDevice(dev.id, alert, { ...e.payload, occurredAt: e.occurredAt }, q);
      }
    });
    return { accepted: events.length };
  }
}

import { Body, Controller, Get, HttpCode, Param, ParseUUIDPipe, Post, Put, Query, UseGuards } from '@nestjs/common';
import { z } from 'zod';
import { ParentAuthGuard } from '../auth/parent-auth.guard';
import { AuditService } from '../common/audit.service';
import { AppError, parse } from '../common/errors';
import { AuthUser, CurrentUser } from '../common/request';
import { DatabaseService } from '../database/database.service';
import { ONLINE_WINDOW_SECONDS } from '../devices/devices.controller';
import { AdminGuard } from './admin.guard';

/** Accounts created by automated tests are never counted. */
const REAL_USERS = `SELECT id FROM users WHERE deleted_at IS NULL AND email NOT ILIKE '%@familyguard.test'`;
const REAL_FAMILIES = `SELECT DISTINCT m.family_id FROM family_members m WHERE m.user_id IN (${REAL_USERS})`;
/** 'active' = paid, 'trial' = free 30 days, 'expired' = trial over and not paid. */
const STATUS = `CASE WHEN f.subscribed_until > now() THEN 'active' WHEN f.trial_ends_at > now() THEN 'trial' ELSE 'expired' END`;

const priceSchema = z.object({ monthly: z.number().min(0).max(100000), currency: z.string().trim().toUpperCase().regex(/^[A-Z]{3}$/).default('EGP') });
const subscriptionSchema = z.object({ months: z.number().int().min(0).max(36) });

export interface Price {
  monthly: number;
  currency: string;
}

/** Platform-owner dashboard: growth and usage numbers, subscriptions, families list, routers customers have. */
@Controller('v1/admin')
@UseGuards(ParentAuthGuard, AdminGuard)
export class AdminController {
  constructor(
    private readonly db: DatabaseService,
    private readonly audit: AuditService,
  ) {}

  private async price(): Promise<Price | null> {
    const { rows } = await this.db.query(`SELECT value FROM app_settings WHERE key = 'price'`);
    return rows[0]?.value ?? null;
  }

  @Get('stats')
  async stats() {
    const { rows } = await this.db.query(
      `SELECT
         (SELECT count(*) FROM (${REAL_USERS}) u)::int AS parents,
         (SELECT count(*) FROM users WHERE id IN (${REAL_USERS}) AND google_sub IS NOT NULL)::int AS google_parents,
         (SELECT count(*) FROM (${REAL_FAMILIES}) f)::int AS families,
         (SELECT count(*) FROM children WHERE deleted_at IS NULL AND family_id IN (${REAL_FAMILIES}))::int AS children,
         (SELECT count(*) FROM children WHERE deleted_at IS NULL AND google_email IS NOT NULL AND family_id IN (${REAL_FAMILIES}))::int AS children_with_gmail,
         (SELECT count(*) FROM devices d JOIN children c ON c.id = d.child_id
           WHERE d.status = 'active' AND c.deleted_at IS NULL AND c.family_id IN (${REAL_FAMILIES}))::int AS devices,
         (SELECT count(*) FROM devices d JOIN children c ON c.id = d.child_id
           WHERE d.status = 'active' AND c.family_id IN (${REAL_FAMILIES}) AND d.last_seen_at > now() - make_interval(secs => $1))::int AS devices_online,
         (SELECT count(*) FROM devices d JOIN children c ON c.id = d.child_id
           WHERE d.status = 'active' AND c.family_id IN (${REAL_FAMILIES}) AND d.last_seen_at > now() - interval '24 hours')::int AS devices_24h,
         (SELECT count(*) FROM devices d JOIN children c ON c.id = d.child_id
           WHERE d.status = 'active' AND c.family_id IN (${REAL_FAMILIES}) AND d.last_seen_at > now() - interval '7 days')::int AS devices_7d,
         (SELECT count(*) FROM users WHERE id IN (${REAL_USERS}) AND created_at >= date_trunc('day', now() AT TIME ZONE 'Africa/Cairo') AT TIME ZONE 'Africa/Cairo')::int AS signups_today,
         (SELECT count(*) FROM users WHERE id IN (${REAL_USERS}) AND created_at > now() - interval '7 days')::int AS signups_7d,
         (SELECT count(*) FROM users WHERE id IN (${REAL_USERS}) AND created_at > now() - interval '30 days')::int AS signups_30d,
         (SELECT count(DISTINCT family_id) FROM router_reports WHERE family_id IN (${REAL_FAMILIES}))::int AS families_with_router_report,
         (SELECT count(*) FROM (SELECT 1 FROM router_reports WHERE family_id IN (${REAL_FAMILIES})
             GROUP BY vendor, model HAVING NOT bool_or(supported)) x)::int AS router_models_need_support`,
      [ONLINE_WINDOW_SECONDS],
    );
    const daily = await this.db.query(
      `SELECT to_char(d, 'YYYY-MM-DD') AS day,
              (SELECT count(*) FROM users u WHERE u.id IN (${REAL_USERS})
                 AND (u.created_at AT TIME ZONE 'Africa/Cairo')::date = d)::int AS signups
         FROM generate_series((now() AT TIME ZONE 'Africa/Cairo')::date - 29, (now() AT TIME ZONE 'Africa/Cairo')::date, interval '1 day') d
        ORDER BY d`,
    );
    const subs = await this.db.query(
      `SELECT count(*) FILTER (WHERE st = 'trial')::int AS trial,
              count(*) FILTER (WHERE st = 'active')::int AS active,
              count(*) FILTER (WHERE st = 'expired')::int AS expired,
              count(*) FILTER (WHERE st = 'trial' AND trial_ends_at < now() + interval '7 days')::int AS trial_ending_7d
         FROM (SELECT ${STATUS} AS st, f.trial_ends_at FROM families f WHERE f.id IN (${REAL_FAMILIES})) x`,
    );
    const price = await this.price();
    const s = subs.rows[0];
    const r = rows[0];
    return {
      subscriptions: { trial: s.trial, active: s.active, expired: s.expired, trialEnding7d: s.trial_ending_7d },
      price,
      monthlyRevenue: price ? Math.round(price.monthly * s.active * 100) / 100 : null,
      parents: r.parents,
      googleParents: r.google_parents,
      families: r.families,
      children: r.children,
      childrenWithGmail: r.children_with_gmail,
      devices: { total: r.devices, onlineNow: r.devices_online, last24h: r.devices_24h, last7d: r.devices_7d },
      signups: { today: r.signups_today, last7d: r.signups_7d, last30d: r.signups_30d, daily: daily.rows },
      familiesWithRouterReport: r.families_with_router_report,
      routerModelsNeedSupport: r.router_models_need_support,
    };
  }

  @Get('families')
  async families(@Query('q') q?: string) {
    const search = (q ?? '').trim().slice(0, 100);
    const { rows } = await this.db.query(
      `SELECT f.id, f.name, f.created_at, f.trial_ends_at, f.subscribed_until, ${STATUS} AS status,
              (SELECT u.email FROM family_members m JOIN users u ON u.id = m.user_id WHERE m.family_id = f.id AND m.role = 'owner' LIMIT 1) AS owner_email,
              (SELECT u.google_sub IS NOT NULL FROM family_members m JOIN users u ON u.id = m.user_id WHERE m.family_id = f.id AND m.role = 'owner' LIMIT 1) AS google,
              (SELECT count(*) FROM children c WHERE c.family_id = f.id AND c.deleted_at IS NULL)::int AS children,
              (SELECT count(*) FROM devices d JOIN children c ON c.id = d.child_id WHERE c.family_id = f.id AND d.status = 'active')::int AS devices,
              (SELECT max(d.last_seen_at) FROM devices d JOIN children c ON c.id = d.child_id WHERE c.family_id = f.id AND d.status = 'active') AS last_seen_at,
              (SELECT string_agg(DISTINCT trim(r.vendor || ' ' || r.model), ', ') FROM router_reports r WHERE r.family_id = f.id) AS routers
         FROM families f
        WHERE f.id IN (${REAL_FAMILIES})
          AND ($1 = '' OR f.name ILIKE '%' || $1 || '%' OR EXISTS (
                SELECT 1 FROM family_members m JOIN users u ON u.id = m.user_id WHERE m.family_id = f.id AND u.email ILIKE '%' || $1 || '%'))
        ORDER BY f.created_at DESC
        LIMIT 300`,
      [search],
    );
    return rows.map((r) => ({
      id: r.id,
      name: r.name,
      ownerEmail: r.owner_email,
      google: !!r.google,
      createdAt: r.created_at?.toISOString?.() ?? r.created_at,
      children: r.children,
      devices: r.devices,
      lastSeenAt: r.last_seen_at ? new Date(r.last_seen_at).toISOString() : null,
      routers: r.routers ?? null,
      status: r.status as 'trial' | 'active' | 'expired',
      trialEndsAt: new Date(r.trial_ends_at).toISOString(),
      subscribedUntil: r.subscribed_until ? new Date(r.subscribed_until).toISOString() : null,
    }));
  }

  /** Subscription price (per family per month), used to estimate monthly income. */
  @Put('settings/price')
  async setPrice(@CurrentUser() user: AuthUser, @Body() body: unknown) {
    const price = parse(priceSchema, body);
    await this.db.query(
      `INSERT INTO app_settings (key, value) VALUES ('price', $1) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()`,
      [JSON.stringify(price)],
    );
    await this.audit.log({ familyId: null, actorType: 'user', actorId: user.id, action: 'admin.price_set', metadata: price });
    return price;
  }

  /**
   * Manually adds paid months to a family (e.g. paid by cash / transfer before Google Play billing exists).
   * months = 0 cancels the subscription.
   */
  @Post('families/:familyId/subscription')
  @HttpCode(200)
  async setSubscription(@CurrentUser() user: AuthUser, @Param('familyId', ParseUUIDPipe) familyId: string, @Body() body: unknown) {
    const { months } = parse(subscriptionSchema, body);
    const { rows } = await this.db.query(
      `UPDATE families f SET subscribed_until = CASE WHEN $2::int = 0 THEN NULL
                ELSE greatest(coalesce(f.subscribed_until, now()), now()) + make_interval(months => $2::int) END
        WHERE f.id = $1 RETURNING f.subscribed_until, ${STATUS} AS status`,
      [familyId, months],
    );
    if (!rows.length) throw new AppError(404, 'FAMILY_NOT_FOUND');
    await this.audit.log({ familyId, actorType: 'user', actorId: user.id, action: 'admin.subscription_set', targetType: 'family', targetId: familyId, metadata: { months } });
    return { status: rows[0].status, subscribedUntil: rows[0].subscribed_until ? new Date(rows[0].subscribed_until).toISOString() : null };
  }

  /** Routers customers have, most common first: what to support next. */
  @Get('routers')
  async routers() {
    const models = await this.db.query(
      `SELECT g.*, l.page_map, l.admin_map, l.login_path, l.gateway
         FROM (SELECT vendor, model, count(DISTINCT family_id)::int AS families, sum(times_opened)::int AS opens,
                      bool_or(supported) AS supported, max(last_seen_at) AS last_seen_at,
                      string_agg(DISTINCT NULLIF(firmware, ''), ', ') AS firmwares
                 FROM router_reports WHERE family_id IN (${REAL_FAMILIES})
                GROUP BY vendor, model) g
         LEFT JOIN LATERAL (SELECT page_map, admin_map, login_path, gateway FROM router_reports r
                             WHERE r.vendor = g.vendor AND r.model = g.model AND r.family_id IN (${REAL_FAMILIES})
                             ORDER BY (r.admin_map IS NULL), r.last_seen_at DESC LIMIT 1) l ON true
        ORDER BY g.families DESC, g.last_seen_at DESC`,
    );
    const recent = await this.db.query(
      `SELECT r.vendor, r.model, r.firmware, r.page_title, r.supported, r.last_seen_at, u.email
         FROM router_reports r JOIN users u ON u.id = r.user_id
        WHERE r.family_id IN (${REAL_FAMILIES})
        ORDER BY r.last_seen_at DESC LIMIT 200`,
    );
    // Models no adapter handles yet, most homes first, with the latest page shape to build an adapter from.
    const needSupport = await this.db.query(
      `SELECT g.vendor, g.model, g.families, g.opens, g.firmwares, g.gateways, g.last_seen_at,
              l.page_title, l.server_header, l.login_path, l.page_map, l.admin_map
         FROM (SELECT vendor, model, count(DISTINCT family_id)::int AS families, sum(times_opened)::int AS opens,
                      string_agg(DISTINCT NULLIF(firmware, ''), ', ') AS firmwares,
                      string_agg(DISTINCT gateway, ', ') AS gateways, max(last_seen_at) AS last_seen_at
                 FROM router_reports
                WHERE family_id IN (${REAL_FAMILIES})
                GROUP BY vendor, model
               HAVING NOT bool_or(supported)) g
         JOIN LATERAL (SELECT page_title, server_header, login_path, page_map, admin_map FROM router_reports r
                        WHERE r.vendor = g.vendor AND r.model = g.model AND r.family_id IN (${REAL_FAMILIES})
                        ORDER BY (r.page_map IS NULL), r.last_seen_at DESC LIMIT 1) l ON true
        ORDER BY g.families DESC, g.last_seen_at DESC
        LIMIT 200`,
    );
    return {
      needSupport: needSupport.rows.map((m) => ({
        vendor: m.vendor,
        model: m.model || null,
        families: m.families,
        opens: m.opens,
        firmwares: m.firmwares,
        gateways: m.gateways,
        pageTitle: m.page_title,
        serverHeader: m.server_header,
        loginPath: m.login_path,
        pageMap: m.page_map,
        adminMap: m.admin_map,
        lastSeenAt: new Date(m.last_seen_at).toISOString(),
      })),
      models: models.rows.map((m) => ({
        vendor: m.vendor,
        model: m.model || null,
        families: m.families,
        opens: m.opens,
        supported: m.supported,
        firmwares: m.firmwares,
        gateway: m.gateway,
        loginPath: m.login_path,
        pageMap: m.page_map,
        adminMap: m.admin_map,
        lastSeenAt: new Date(m.last_seen_at).toISOString(),
      })),
      recent: recent.rows.map((r) => ({
        email: r.email,
        vendor: r.vendor,
        model: r.model || null,
        firmware: r.firmware || null,
        pageTitle: r.page_title,
        supported: r.supported,
        lastSeenAt: new Date(r.last_seen_at).toISOString(),
      })),
    };
  }
}

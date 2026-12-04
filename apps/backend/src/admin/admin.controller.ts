import { Controller, Get, Query, UseGuards } from '@nestjs/common';
import { ParentAuthGuard } from '../auth/parent-auth.guard';
import { DatabaseService } from '../database/database.service';
import { ONLINE_WINDOW_SECONDS } from '../devices/devices.controller';
import { AdminGuard } from './admin.guard';

/** Accounts created by automated tests are never counted. */
const REAL_USERS = `SELECT id FROM users WHERE deleted_at IS NULL AND email NOT ILIKE '%@familyguard.test'`;
const REAL_FAMILIES = `SELECT DISTINCT m.family_id FROM family_members m WHERE m.user_id IN (${REAL_USERS})`;

/** Platform-owner dashboard: growth and usage numbers, families list, routers customers have. Read-only. */
@Controller('v1/admin')
@UseGuards(ParentAuthGuard, AdminGuard)
export class AdminController {
  constructor(private readonly db: DatabaseService) {}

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
         (SELECT count(DISTINCT family_id) FROM router_reports WHERE family_id IN (${REAL_FAMILIES}))::int AS families_with_router_report`,
      [ONLINE_WINDOW_SECONDS],
    );
    const daily = await this.db.query(
      `SELECT to_char(d, 'YYYY-MM-DD') AS day,
              (SELECT count(*) FROM users u WHERE u.id IN (${REAL_USERS})
                 AND (u.created_at AT TIME ZONE 'Africa/Cairo')::date = d)::int AS signups
         FROM generate_series((now() AT TIME ZONE 'Africa/Cairo')::date - 29, (now() AT TIME ZONE 'Africa/Cairo')::date, interval '1 day') d
        ORDER BY d`,
    );
    const r = rows[0];
    return {
      parents: r.parents,
      googleParents: r.google_parents,
      families: r.families,
      children: r.children,
      childrenWithGmail: r.children_with_gmail,
      devices: { total: r.devices, onlineNow: r.devices_online, last24h: r.devices_24h, last7d: r.devices_7d },
      signups: { today: r.signups_today, last7d: r.signups_7d, last30d: r.signups_30d, daily: daily.rows },
      familiesWithRouterReport: r.families_with_router_report,
    };
  }

  @Get('families')
  async families(@Query('q') q?: string) {
    const search = (q ?? '').trim().slice(0, 100);
    const { rows } = await this.db.query(
      `SELECT f.id, f.name, f.created_at,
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
    }));
  }

  /** Routers customers have, most common first: what to support next. */
  @Get('routers')
  async routers() {
    const models = await this.db.query(
      `SELECT vendor, model, count(DISTINCT family_id)::int AS families, sum(times_opened)::int AS opens,
              bool_or(supported) AS supported, max(last_seen_at) AS last_seen_at,
              string_agg(DISTINCT NULLIF(firmware, ''), ', ') AS firmwares
         FROM router_reports WHERE family_id IN (${REAL_FAMILIES})
        GROUP BY vendor, model
        ORDER BY families DESC, last_seen_at DESC`,
    );
    const recent = await this.db.query(
      `SELECT r.vendor, r.model, r.firmware, r.page_title, r.supported, r.last_seen_at, u.email
         FROM router_reports r JOIN users u ON u.id = r.user_id
        WHERE r.family_id IN (${REAL_FAMILIES})
        ORDER BY r.last_seen_at DESC LIMIT 200`,
    );
    return {
      models: models.rows.map((m) => ({
        vendor: m.vendor,
        model: m.model || null,
        families: m.families,
        opens: m.opens,
        supported: m.supported,
        firmwares: m.firmwares,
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

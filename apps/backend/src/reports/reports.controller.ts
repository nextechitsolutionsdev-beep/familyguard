import { Controller, Get, Param, ParseUUIDPipe, Query, UseGuards } from '@nestjs/common';
import { z } from 'zod';
import { AccessService } from '../access/access.service';
import { ParentAuthGuard } from '../auth/parent-auth.guard';
import { parse } from '../common/errors';
import { AuthUser, CurrentUser } from '../common/request';
import { PROTECTED_PACKAGES } from '../controls/controls.controller';
import { DatabaseService } from '../database/database.service';

const dateParam = z.string().regex(/^\d{4}-\d{2}-\d{2}$/).optional();

@Controller('v1/children/:childId/usage')
@UseGuards(ParentAuthGuard)
export class ReportsController {
  constructor(
    private readonly db: DatabaseService,
    private readonly access: AccessService,
  ) {}

  /** One day (in the child's time zone): screen time and data per app, summed over the child's devices. */
  @Get()
  async daily(@CurrentUser() u: AuthUser, @Param('childId', ParseUUIDPipe) childId: string, @Query('date') rawDate?: string) {
    const child = await this.access.assertChildAccess(u.id, childId);
    const date = rawDate === undefined ? await this.today(child.timezone) : parse(dateParam, rawDate);
    const { rows } = await this.db.query(
      `WITH devs AS (SELECT id FROM devices WHERE child_id = $1),
       screen AS (
         SELECT app_ref, sum(foreground_seconds)::int AS seconds, sum(launches)::int AS launches, sum(blocked_attempts)::int AS blocked
           FROM usage_daily WHERE device_id IN (SELECT id FROM devs) AND local_date = $2::date GROUP BY app_ref
       ), data AS (
         SELECT app_ref,
                sum(CASE WHEN network = 'wifi' THEN rx_bytes + tx_bytes ELSE 0 END)::bigint AS wifi,
                sum(CASE WHEN network = 'mobile' THEN rx_bytes + tx_bytes ELSE 0 END)::bigint AS mobile
           FROM data_usage_daily WHERE device_id IN (SELECT id FROM devs) AND local_date = $2::date GROUP BY app_ref
       ), labels AS (
         SELECT app_ref, max(label) AS label, max(icon_hash) AS icon_hash, bool_and(kind = 'essential') AS essential
           FROM device_apps WHERE device_id IN (SELECT id FROM devs) GROUP BY app_ref
       )
       SELECT COALESCE(s.app_ref, d.app_ref) AS app_ref, l.label, l.icon_hash, COALESCE(l.essential, false) AS essential,
              COALESCE(s.seconds,0) AS seconds, COALESCE(s.launches,0) AS launches, COALESCE(s.blocked,0) AS blocked,
              COALESCE(d.wifi,0) AS wifi, COALESCE(d.mobile,0) AS mobile
         FROM screen s FULL OUTER JOIN data d ON d.app_ref = s.app_ref
         LEFT JOIN labels l ON l.app_ref = COALESCE(s.app_ref, d.app_ref)
        ORDER BY seconds DESC, (COALESCE(d.wifi,0) + COALESCE(d.mobile,0)) DESC`,
      [childId, date],
    );
    // The home screen and phone apps are not "apps the child used", so they are left out.
    const apps = rows.filter((r) => !r.essential && !PROTECTED_PACKAGES.has(r.app_ref)).map((r) => ({
      packageName: r.app_ref,
      iconHash: r.icon_hash as string | null,
      label: r.app_ref === '_other' ? null : (r.label ?? r.app_ref),
      foregroundSeconds: r.seconds,
      launches: r.launches,
      blockedAttempts: r.blocked,
      wifiBytes: r.wifi,
      mobileBytes: r.mobile,
    }));
    return {
      date,
      timezone: child.timezone,
      totals: {
        screenSeconds: apps.reduce((s, a) => s + a.foregroundSeconds, 0),
        wifiBytes: apps.reduce((s, a) => s + a.wifiBytes, 0),
        mobileBytes: apps.reduce((s, a) => s + a.mobileBytes, 0),
        blockedAttempts: apps.reduce((s, a) => s + a.blockedAttempts, 0),
      },
      apps,
    };
  }

  /** Seven days ending at `end` (default: today): per-day totals for charts. */
  @Get('week')
  async weekly(@CurrentUser() u: AuthUser, @Param('childId', ParseUUIDPipe) childId: string, @Query('end') rawEnd?: string) {
    const child = await this.access.assertChildAccess(u.id, childId);
    const end = rawEnd === undefined ? await this.today(child.timezone) : parse(dateParam, rawEnd);
    const { rows } = await this.db.query(
      `WITH days AS (SELECT generate_series($2::date - 6, $2::date, interval '1 day')::date AS day),
       devs AS (SELECT id FROM devices WHERE child_id = $1)
       SELECT to_char(days.day, 'YYYY-MM-DD') AS day,
              COALESCE((SELECT sum(foreground_seconds) FROM usage_daily WHERE device_id IN (SELECT id FROM devs) AND local_date = days.day), 0)::int AS seconds,
              COALESCE((SELECT sum(rx_bytes + tx_bytes) FROM data_usage_daily WHERE device_id IN (SELECT id FROM devs) AND local_date = days.day), 0)::bigint AS bytes
         FROM days ORDER BY days.day`,
      [childId, end],
    );
    return { end, timezone: child.timezone, days: rows.map((r) => ({ date: r.day, screenSeconds: r.seconds, dataBytes: r.bytes })) };
  }

  private async today(tz: string): Promise<string> {
    const { rows } = await this.db.query(`SELECT to_char((now() AT TIME ZONE $1)::date, 'YYYY-MM-DD') AS d`, [tz]);
    return rows[0].d;
  }
}

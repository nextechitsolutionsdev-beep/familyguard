import { Body, Controller, HttpCode, Post, UseGuards } from '@nestjs/common';
import { z } from 'zod';
import { ParentAuthGuard } from '../auth/parent-auth.guard';
import { AppError, parse } from '../common/errors';
import { RateLimit } from '../common/rate-limit';
import { AuthUser, CurrentUser } from '../common/request';
import { DatabaseService } from '../database/database.service';

const s = (max: number) => z.string().trim().max(max);
const formShape = z
  .object({ action: s(200), method: s(10), fields: z.array(z.object({ name: s(60), type: s(20) }).strict()).max(40) })
  .strict();

const reportSchema = z.object({
  vendor: s(40).min(1),
  model: s(60).default(''),
  firmware: s(80).default(''),
  pageTitle: s(120).nullish(),
  serverHeader: s(120).nullish(),
  adapterId: s(40).nullish(),
  // Home-network router address only (e.g. 192.168.1.1).
  gateway: z
    .string()
    .regex(/^(10\.\d{1,3}\.\d{1,3}\.\d{1,3}|192\.168\.\d{1,3}\.\d{1,3}|172\.(1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3})$/)
    .nullish()
    .catch(null),
  loginPath: s(200).nullish(),
  // Shape of the login page: form addresses, field names and types. There is no place for values.
  pageMap: z.object({ forms: z.array(formShape).max(6), paths: z.array(s(200)).max(60) }).strict().nullish(),
});

const adminMapSchema = z.object({
  vendor: s(40).min(1),
  model: s(60).default(''),
  firmware: s(80).default(''),
  adminMap: z.object({ pages: z.array(z.object({ path: s(200), forms: z.array(formShape).max(6) }).strict()).max(80) }).strict(),
});

/**
 * The app reports which router a family has when the parent opens the Router section:
 * vendor / model / firmware, the router's home-network address and the shape of its login page
 * (never the router password, user name, any field value or the connected devices).
 */
@Controller('v1')
@UseGuards(ParentAuthGuard)
export class RouterReportsController {
  constructor(private readonly db: DatabaseService) {}

  @Post('router-reports')
  @HttpCode(204)
  @RateLimit(30, 60)
  async report(@CurrentUser() user: AuthUser, @Body() body: unknown) {
    const r = parse(reportSchema, body);
    const fam = await this.db.query('SELECT family_id FROM family_members WHERE user_id = $1 ORDER BY family_id LIMIT 1', [user.id]);
    if (!fam.rows.length) throw new AppError(404, 'FAMILY_NOT_FOUND');
    await this.db.query(
      `INSERT INTO router_reports (family_id, user_id, vendor, model, firmware, page_title, server_header, adapter_id, supported, gateway, login_path, page_map)
       VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12)
       ON CONFLICT (family_id, vendor, model, firmware) DO UPDATE
         SET times_opened = router_reports.times_opened + 1, last_seen_at = now(), user_id = EXCLUDED.user_id,
             page_title = EXCLUDED.page_title, server_header = EXCLUDED.server_header,
             adapter_id = EXCLUDED.adapter_id, supported = EXCLUDED.supported,
             gateway = COALESCE(EXCLUDED.gateway, router_reports.gateway),
             login_path = COALESCE(EXCLUDED.login_path, router_reports.login_path),
             page_map = COALESCE(EXCLUDED.page_map, router_reports.page_map)`,
      [
        fam.rows[0].family_id,
        user.id,
        r.vendor,
        r.model,
        r.firmware,
        r.pageTitle ?? null,
        r.serverHeader ?? null,
        r.adapterId ?? null,
        !!r.adapterId,
        r.gateway ?? null,
        r.loginPath ?? null,
        r.pageMap ? JSON.stringify(r.pageMap) : null,
      ],
    );
  }

  /** After the parent signed in to the router: the shape of its admin pages (names only, never values). */
  @Post('router-reports/admin-map')
  @HttpCode(204)
  @RateLimit(10, 60)
  async adminMap(@CurrentUser() user: AuthUser, @Body() body: unknown) {
    const r = parse(adminMapSchema, body);
    const fam = await this.db.query('SELECT family_id FROM family_members WHERE user_id = $1 ORDER BY family_id LIMIT 1', [user.id]);
    if (!fam.rows.length) throw new AppError(404, 'FAMILY_NOT_FOUND');
    await this.db.query(
      `INSERT INTO router_reports (family_id, user_id, vendor, model, firmware, admin_map, times_opened)
       VALUES ($1,$2,$3,$4,$5,$6,0)
       ON CONFLICT (family_id, vendor, model, firmware) DO UPDATE SET admin_map = EXCLUDED.admin_map`,
      [fam.rows[0].family_id, user.id, r.vendor, r.model, r.firmware, JSON.stringify(r.adminMap)],
    );
  }
}

import { Body, Controller, HttpCode, Post, UseGuards } from '@nestjs/common';
import { z } from 'zod';
import { ParentAuthGuard } from '../auth/parent-auth.guard';
import { AppError, parse } from '../common/errors';
import { RateLimit } from '../common/rate-limit';
import { AuthUser, CurrentUser } from '../common/request';
import { DatabaseService } from '../database/database.service';

const s = (max: number) => z.string().trim().max(max);
const reportSchema = z.object({
  vendor: s(40).min(1),
  model: s(60).default(''),
  firmware: s(80).default(''),
  pageTitle: s(120).nullish(),
  serverHeader: s(120).nullish(),
  adapterId: s(40).nullish(),
});

/**
 * The app reports which router a family has when the parent opens the Router section:
 * vendor / model / firmware only (never the router password, devices or addresses).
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
      `INSERT INTO router_reports (family_id, user_id, vendor, model, firmware, page_title, server_header, adapter_id, supported)
       VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9)
       ON CONFLICT (family_id, vendor, model, firmware) DO UPDATE
         SET times_opened = router_reports.times_opened + 1, last_seen_at = now(), user_id = EXCLUDED.user_id,
             page_title = EXCLUDED.page_title, server_header = EXCLUDED.server_header,
             adapter_id = EXCLUDED.adapter_id, supported = EXCLUDED.supported`,
      [fam.rows[0].family_id, user.id, r.vendor, r.model, r.firmware, r.pageTitle ?? null, r.serverHeader ?? null, r.adapterId ?? null, !!r.adapterId],
    );
  }
}

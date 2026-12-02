import { Body, Controller, Delete, Get, HttpCode, Param, ParseUUIDPipe, Post, Put, UseGuards } from '@nestjs/common';
import { z } from 'zod';
import { AccessService } from '../access/access.service';
import { ParentAuthGuard } from '../auth/parent-auth.guard';
import { AuditService } from '../common/audit.service';
import { AppError, parse } from '../common/errors';
import { AuthUser, CurrentUser } from '../common/request';
import { DatabaseService } from '../database/database.service';
import { PolicyService } from '../policy/policy.service';

const HOSTNAME = /^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$/;

/**
 * Turns whatever the parent typed into a domain: "https://www.Example.com/page?x=1" -> "example.com".
 * Returns null when it isn't a valid domain name.
 */
export function normalizeDomain(input: string): string | null {
  let s = input.trim().toLowerCase();
  s = s.replace(/^[a-z][a-z0-9+.-]*:\/\//, ''); // scheme
  s = s.split(/[/?#]/)[0]; // path, query, fragment
  s = s.replace(/^[^@]*@/, ''); // user info
  s = s.replace(/:\d+$/, ''); // port
  s = s.replace(/\.$/, '');
  if (s.startsWith('www.')) s = s.slice(4);
  try {
    // Arabic/international domain names -> punycode (what DNS actually uses).
    s = new URL(`http://${s}`).hostname;
  } catch {
    return null;
  }
  if (s.length > 253 || !HOSTNAME.test(s) || /^\d+(\.\d+){3}$/.test(s)) return null;
  return s;
}

/**
 * The site a hostname belongs to, for grouping: "thumbs.xnxx-cdn.com" -> "xnxx-cdn.com",
 * "www.google.com.eg" -> "google.com.eg". (Approximation without the full public-suffix list.)
 */
export function baseDomain(host: string): string {
  const parts = host.toLowerCase().split('.').filter(Boolean);
  if (parts.length <= 2) return parts.join('.');
  const tld = parts[parts.length - 1];
  const second = parts[parts.length - 2];
  const countrySecondLevel = tld.length === 2 && ['com', 'net', 'org', 'gov', 'edu', 'co', 'ac', 'or', 'ne', 'go'].includes(second);
  return parts.slice(countrySecondLevel ? -3 : -2).join('.');
}

const settingsSchema = z
  .object({ adultFilter: z.boolean().optional(), safeSearch: z.boolean().optional() })
  .refine((v) => v.adultFilter !== undefined || v.safeSearch !== undefined, { message: 'Nothing to update' });
const ruleSchema = z.object({ domain: z.string().min(1).max(300), action: z.enum(['block', 'allow']) });

@Controller('v1/children/:childId/web')
@UseGuards(ParentAuthGuard)
export class WebController {
  constructor(
    private readonly db: DatabaseService,
    private readonly access: AccessService,
    private readonly policy: PolicyService,
    private readonly audit: AuditService,
  ) {}

  /** Filter settings, the parent's lists and today's blocked attempts. */
  @Get()
  async get(@CurrentUser() u: AuthUser, @Param('childId', ParseUUIDPipe) childId: string) {
    const child = await this.access.assertChildAccess(u.id, childId);
    const controls = await this.db.query('SELECT web_adult_filter, web_safe_search FROM child_controls WHERE child_id = $1', [childId]);
    const rules = await this.db.query('SELECT domain, action, created_at FROM web_rules WHERE child_id = $1 ORDER BY created_at DESC', [childId]);
    const blocked = await this.db.query(
      `SELECT w.domain, sum(w.count)::int AS count FROM web_block_daily w JOIN devices d ON d.id = w.device_id
        WHERE d.child_id = $1 AND w.local_date = (now() AT TIME ZONE $2)::date
        GROUP BY w.domain ORDER BY count DESC LIMIT 500`,
      [childId, child.timezone],
    );
    // Group sub-addresses (cdn/thumb servers) under the site they belong to.
    const grouped = new Map<string, number>();
    for (const r of blocked.rows) grouped.set(baseDomain(r.domain), (grouped.get(baseDomain(r.domain)) ?? 0) + r.count);
    return {
      adultFilter: controls.rows[0].web_adult_filter,
      safeSearch: controls.rows[0].web_safe_search,
      rules: rules.rows.map((r) => ({ domain: r.domain, action: r.action })),
      blockedToday: [...grouped.entries()].map(([domain, count]) => ({ domain, count })).sort((a, b) => b.count - a.count),
    };
  }

  @Put('settings')
  async settings(@CurrentUser() u: AuthUser, @Param('childId', ParseUUIDPipe) childId: string, @Body() body: unknown) {
    const child = await this.access.assertChildAccess(u.id, childId);
    const input = parse(settingsSchema, body);
    await this.db.tx(async (q) => {
      await q.query(
        `UPDATE child_controls SET web_adult_filter = COALESCE($2, web_adult_filter), web_safe_search = COALESCE($3, web_safe_search),
                updated_at = now() WHERE child_id = $1`,
        [childId, input.adultFilter ?? null, input.safeSearch ?? null],
      );
      await this.policy.bumpVersion(childId, q);
      await this.audit.log({ familyId: child.family_id, actorType: 'user', actorId: u.id, action: 'web.settings', targetType: 'child', targetId: childId, metadata: input }, q);
    });
    return this.get(u, childId);
  }

  /** Adds (or switches) a domain on the block / allow list. */
  @Post('rules')
  async addRule(@CurrentUser() u: AuthUser, @Param('childId', ParseUUIDPipe) childId: string, @Body() body: unknown) {
    const child = await this.access.assertChildAccess(u.id, childId);
    const input = parse(ruleSchema, body);
    const domain = normalizeDomain(input.domain);
    if (!domain) throw new AppError(400, 'INVALID_DOMAIN', 'This is not a valid website address');
    await this.db.tx(async (q) => {
      const count = await q.query('SELECT count(*)::int AS n FROM web_rules WHERE child_id = $1', [childId]);
      if (count.rows[0].n >= 2000) throw new AppError(400, 'TOO_MANY_RULES');
      await q.query(
        `INSERT INTO web_rules (child_id, domain, action) VALUES ($1,$2,$3)
         ON CONFLICT (child_id, domain) DO UPDATE SET action = EXCLUDED.action, created_at = now()`,
        [childId, domain, input.action],
      );
      await this.policy.bumpVersion(childId, q);
      await this.audit.log({ familyId: child.family_id, actorType: 'user', actorId: u.id, action: 'web.rule', targetType: 'domain', targetId: domain, metadata: { action: input.action } }, q);
    });
    return { domain, action: input.action };
  }

  @Delete('rules/:domain')
  @HttpCode(204)
  async removeRule(@CurrentUser() u: AuthUser, @Param('childId', ParseUUIDPipe) childId: string, @Param('domain') raw: string) {
    const child = await this.access.assertChildAccess(u.id, childId);
    const domain = normalizeDomain(raw);
    if (!domain) throw new AppError(400, 'INVALID_DOMAIN');
    await this.db.tx(async (q) => {
      const r = await q.query('DELETE FROM web_rules WHERE child_id = $1 AND domain = $2', [childId, domain]);
      if (r.rowCount) await this.policy.bumpVersion(childId, q);
      await this.audit.log({ familyId: child.family_id, actorType: 'user', actorId: u.id, action: 'web.rule.remove', targetType: 'domain', targetId: domain }, q);
    });
  }
}

import { CanActivate, ExecutionContext, Inject, Injectable } from '@nestjs/common';
import { AppError } from '../common/errors';
import { AppRequest } from '../common/request';
import { AppConfig, CONFIG } from '../config/config';
import { DatabaseService } from '../database/database.service';

/** Platform-owner emails (ADMIN_EMAILS, comma-separated, case-insensitive). */
export const adminEmails = (config: AppConfig) =>
  new Set(config.ADMIN_EMAILS.split(',').map((e) => e.trim().toLowerCase()).filter(Boolean));

/**
 * Platform owner only. Must run after ParentAuthGuard. Everyone else gets 404, so the admin area
 * does not reveal that it exists.
 */
@Injectable()
export class AdminGuard implements CanActivate {
  constructor(
    private readonly db: DatabaseService,
    @Inject(CONFIG) private readonly config: AppConfig,
  ) {}

  async canActivate(ctx: ExecutionContext): Promise<boolean> {
    const req = ctx.switchToHttp().getRequest<AppRequest>();
    const admins = adminEmails(this.config);
    if (!req.user || !admins.size) throw new AppError(404, 'ROUTE_NOT_FOUND');
    const { rows } = await this.db.query('SELECT lower(email) AS email FROM users WHERE id = $1 AND deleted_at IS NULL', [req.user.id]);
    if (!rows.length || !admins.has(rows[0].email)) throw new AppError(404, 'ROUTE_NOT_FOUND');
    return true;
  }
}

import { CanActivate, ExecutionContext, Injectable, SetMetadata } from '@nestjs/common';
import { Reflector } from '@nestjs/core';
import { Request } from 'express';
import { AppError } from './errors';

const KEY = 'rate-limit';

/** Limits how often one IP may call a route (e.g. login, pairing) — brute-force protection. */
export const RateLimit = (limit: number, windowSeconds: number) => SetMetadata(KEY, { limit, windowSeconds });

/**
 * Simple in-memory fixed-window limiter. Good enough for a single server instance.
 * TODO(P5): move to Redis when running more than one instance.
 */
@Injectable()
export class RateLimitGuard implements CanActivate {
  private readonly hits = new Map<string, { count: number; resetAt: number }>();

  constructor(private readonly reflector: Reflector) {}

  canActivate(ctx: ExecutionContext): boolean {
    const rule = this.reflector.get<{ limit: number; windowSeconds: number }>(KEY, ctx.getHandler());
    if (!rule) return true;
    const req = ctx.switchToHttp().getRequest<Request>();
    const key = `${ctx.getClass().name}.${ctx.getHandler().name}:${req.ip}`;
    const now = Date.now();
    const entry = this.hits.get(key);
    if (!entry || entry.resetAt <= now) {
      this.hits.set(key, { count: 1, resetAt: now + rule.windowSeconds * 1000 });
      if (this.hits.size > 50_000) this.prune(now);
      return true;
    }
    entry.count++;
    if (entry.count > rule.limit) {
      throw new AppError(429, 'RATE_LIMITED', 'Too many attempts, please wait and try again');
    }
    return true;
  }

  private prune(now: number) {
    for (const [k, v] of this.hits) if (v.resetAt <= now) this.hits.delete(k);
  }
}

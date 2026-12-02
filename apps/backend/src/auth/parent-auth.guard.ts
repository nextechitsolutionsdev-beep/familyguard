import { CanActivate, ExecutionContext, Injectable } from '@nestjs/common';
import { AppError } from '../common/errors';
import { AppRequest } from '../common/request';
import { AuthService } from './auth.service';

/** Requires `Authorization: Bearer <access token>` from a signed-in parent. */
@Injectable()
export class ParentAuthGuard implements CanActivate {
  constructor(private readonly auth: AuthService) {}

  async canActivate(ctx: ExecutionContext): Promise<boolean> {
    const req = ctx.switchToHttp().getRequest<AppRequest>();
    const header = req.headers.authorization ?? '';
    const [scheme, token] = header.split(' ');
    if (scheme !== 'Bearer' || !token) throw new AppError(401, 'UNAUTHORIZED', 'Please sign in');
    req.user = { id: await this.auth.verifyAccessToken(token) };
    return true;
  }
}

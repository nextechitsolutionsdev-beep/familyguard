import { createParamDecorator, ExecutionContext } from '@nestjs/common';
import { Request } from 'express';

export interface AuthUser {
  id: string;
}

export interface AuthDevice {
  id: string;
  childId: string;
  familyId: string;
}

export interface AppRequest extends Request {
  user?: AuthUser;
  device?: AuthDevice;
}

/** Injects the authenticated parent (set by ParentAuthGuard). */
export const CurrentUser = createParamDecorator((_: unknown, ctx: ExecutionContext): AuthUser => {
  return ctx.switchToHttp().getRequest<AppRequest>().user!;
});

/** Injects the authenticated child device (set by DeviceAuthGuard). */
export const CurrentDevice = createParamDecorator((_: unknown, ctx: ExecutionContext): AuthDevice => {
  return ctx.switchToHttp().getRequest<AppRequest>().device!;
});

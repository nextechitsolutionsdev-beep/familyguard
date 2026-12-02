import { CanActivate, ExecutionContext, Injectable } from '@nestjs/common';
import { safeEqualHex, sha256 } from '../common/crypto';
import { AppError } from '../common/errors';
import { AppRequest } from '../common/request';
import { DatabaseService } from '../database/database.service';
import { NotificationsService } from '../notifications/notifications.service';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * Authenticates a child device: `Authorization: Device <deviceId>.<secret>`.
 * The secret is issued once at enrollment and stored only as a SHA-256 hash.
 * Every authenticated call also counts as "the device is alive".
 * TODO(P5): upgrade to Android Keystore key-pair signed tokens (see architecture doc §5.2).
 */
@Injectable()
export class DeviceAuthGuard implements CanActivate {
  constructor(
    private readonly db: DatabaseService,
    private readonly notifications: NotificationsService,
  ) {}

  async canActivate(ctx: ExecutionContext): Promise<boolean> {
    const req = ctx.switchToHttp().getRequest<AppRequest>();
    const [scheme, token] = (req.headers.authorization ?? '').split(' ');
    const dot = token?.indexOf('.') ?? -1;
    if (scheme !== 'Device' || dot < 0) throw new AppError(401, 'DEVICE_UNAUTHORIZED');
    const deviceId = token.slice(0, dot);
    const secret = token.slice(dot + 1);
    if (!UUID.test(deviceId) || !secret) throw new AppError(401, 'DEVICE_UNAUTHORIZED');

    const { rows } = await this.db.query(
      `SELECT d.id, d.child_id, d.secret_hash, d.status, d.offline_notified, d.last_seen_at, d.uninstall_requested, c.family_id
         FROM devices d JOIN children c ON c.id = d.child_id WHERE d.id = $1`,
      [deviceId],
    );
    const d = rows[0];
    if (!d || !safeEqualHex(d.secret_hash, sha256(secret))) throw new AppError(401, 'DEVICE_UNAUTHORIZED');
    // A retired device (removed by the parent) gets a distinct code so the app can reset itself.
    if (d.status !== 'active') throw new AppError(401, d.uninstall_requested ? 'DEVICE_UNINSTALL' : 'DEVICE_RETIRED');

    await this.db.query('UPDATE devices SET last_seen_at = now(), offline_notified = false, offline_long_notified = false WHERE id = $1', [
      deviceId,
    ]);
    // Only announce "back online" if we had announced "offline" before (avoids noise).
    if (d.offline_notified) {
      const minutes = d.last_seen_at ? Math.round((Date.now() - new Date(d.last_seen_at).getTime()) / 60_000) : null;
      await this.notifications.notifyForDevice(deviceId, 'device_online', { offlineMinutes: minutes });
    }

    req.device = { id: d.id, childId: d.child_id, familyId: d.family_id };
    return true;
  }
}

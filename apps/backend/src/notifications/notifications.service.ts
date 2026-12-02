import { Inject, Injectable, Logger, OnModuleDestroy, OnModuleInit } from '@nestjs/common';
import { AppConfig, CONFIG } from '../config/config';
import { DatabaseService, Queryable } from '../database/database.service';

/** Parent-facing alert types. The dashboard translates each type into Arabic/English. */
export type NotificationType =
  | 'device_enrolled'
  | 'device_offline'
  | 'device_offline_long'
  | 'device_online'
  | 'device_rebooted'
  | 'vpn_revoked'
  | 'permission_lost'
  | 'uninstall_protection_off'
  | 'clock_changed'
  | 'app_installed'
  | 'quota_reached'
  | 'web_blocked';

/** Best guess of why a phone stopped checking in. Never certain: the phone can't tell us once it's silent. */
export type OfflineReason = 'shutdown' | 'battery' | 'unknown';

export function guessOfflineReason(d: {
  last_seen_at: Date | string | null;
  last_shutdown_at: Date | string | null;
  battery_level: number | null;
  charging: boolean | null;
}): OfflineReason {
  const seen = d.last_seen_at ? new Date(d.last_seen_at).getTime() : 0;
  const shutdown = d.last_shutdown_at ? new Date(d.last_shutdown_at).getTime() : 0;
  // The phone told us "I'm shutting down" within 2 minutes of its last contact.
  if (shutdown && shutdown >= seen - 2 * 60_000) return 'shutdown';
  if (d.battery_level !== null && d.battery_level <= 5 && !d.charging) return 'battery';
  return 'unknown';
}

@Injectable()
export class NotificationsService implements OnModuleInit, OnModuleDestroy {
  private readonly logger = new Logger('Notifications');
  private timer?: NodeJS.Timeout;

  constructor(
    private readonly db: DatabaseService,
    @Inject(CONFIG) private readonly config: AppConfig,
  ) {}

  /** Creates a notification for the family that owns `deviceId`. */
  async notifyForDevice(deviceId: string, type: NotificationType, payload: Record<string, unknown> = {}, q: Queryable = this.db) {
    await q.query(
      `INSERT INTO notifications (family_id, child_id, device_id, type, payload)
       SELECT c.family_id, c.id, d.id, $2, $3 FROM devices d JOIN children c ON c.id = d.child_id WHERE d.id = $1`,
      [deviceId, type, payload],
    );
  }

  onModuleInit() {
    if (this.config.DISABLE_JOBS) return;
    this.timer = setInterval(() => this.detectOfflineDevices().catch((e) => this.logger.error(e.message)), 60_000);
  }

  onModuleDestroy() {
    if (this.timer) clearInterval(this.timer);
  }

  /**
   * Two-step alert for silent phones:
   *  1. after the child's threshold (default 30 min) → "device_offline" with a best-guess reason
   *  2. after DEVICE_LONG_OFFLINE_HOURS (default 24 h) → "device_offline_long" (app may have been removed)
   * Each alert is sent once per silence; contact from the phone resets both.
   */
  async detectOfflineDevices(): Promise<number> {
    const first = await this.db.query(
      `UPDATE devices d SET offline_notified = true
         FROM children c
        WHERE c.id = d.child_id AND c.deleted_at IS NULL AND d.status = 'active' AND d.offline_notified = false
          AND d.last_seen_at IS NOT NULL AND d.last_seen_at < now() - make_interval(mins => c.offline_alert_minutes)
        RETURNING d.id, d.last_seen_at, d.last_shutdown_at, d.battery_level, d.charging`,
    );
    for (const r of first.rows) {
      await this.notifyForDevice(r.id, 'device_offline', {
        lastSeenAt: new Date(r.last_seen_at).toISOString(),
        reason: guessOfflineReason(r),
        batteryLevel: r.battery_level,
      });
    }
    const long = await this.db.query(
      `UPDATE devices d SET offline_long_notified = true
         FROM children c
        WHERE c.id = d.child_id AND c.deleted_at IS NULL AND d.status = 'active' AND d.offline_long_notified = false
          AND d.last_seen_at IS NOT NULL AND d.last_seen_at < now() - make_interval(hours => $1)
        RETURNING d.id, d.last_seen_at, d.last_shutdown_at, d.battery_level, d.charging`,
      [this.config.DEVICE_LONG_OFFLINE_HOURS],
    );
    for (const r of long.rows) {
      await this.notifyForDevice(r.id, 'device_offline_long', {
        lastSeenAt: new Date(r.last_seen_at).toISOString(),
        hours: this.config.DEVICE_LONG_OFFLINE_HOURS,
        reason: guessOfflineReason(r),
      });
    }
    return first.rows.length + long.rows.length;
  }
}

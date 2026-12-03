import { Controller, Delete, Get, HttpCode, Param, ParseUUIDPipe, Post, UseGuards } from '@nestjs/common';
import { AccessService } from '../access/access.service';
import { ParentAuthGuard } from '../auth/parent-auth.guard';
import { AuditService } from '../common/audit.service';
import { pairingCode, sha256 } from '../common/crypto';
import { RateLimit } from '../common/rate-limit';
import { AuthUser, CurrentUser } from '../common/request';
import { DatabaseService } from '../database/database.service';
import { guessOfflineReason } from '../notifications/notifications.service';

/**
 * A device counts as "online" if it contacted us within this window. Every authenticated device call
 * refreshes last_seen_at, and the phone polls its policy every 20 s, so 50 s = two missed polls plus
 * slack: the dashboard shows "offline" within about a minute after the child turns the internet off.
 */
export const ONLINE_WINDOW_SECONDS = 50;
export const PAIRING_CODE_TTL_MINUTES = 15;

@Controller('v1')
@UseGuards(ParentAuthGuard)
export class DevicesController {
  constructor(
    private readonly db: DatabaseService,
    private readonly access: AccessService,
    private readonly audit: AuditService,
  ) {}

  /** Creates a one-time code that the child's phone types in to link itself to this child. */
  @Post('children/:childId/pairing-codes')
  @RateLimit(20, 60)
  async createPairingCode(@CurrentUser() user: AuthUser, @Param('childId', ParseUUIDPipe) childId: string) {
    const child = await this.access.assertChildAccess(user.id, childId);
    const code = pairingCode();
    const { rows } = await this.db.query(
      `INSERT INTO pairing_codes (child_id, code_hash, expires_at, created_by)
       VALUES ($1,$2, now() + make_interval(mins => $3), $4) RETURNING expires_at`,
      [childId, sha256(code), PAIRING_CODE_TTL_MINUTES, user.id],
    );
    await this.audit.log({ familyId: child.family_id, actorType: 'user', actorId: user.id, action: 'pairing_code.create', targetType: 'child', targetId: childId });
    return { code, expiresAt: rows[0].expires_at.toISOString() };
  }

  @Get('children/:childId/devices')
  async list(@CurrentUser() user: AuthUser, @Param('childId', ParseUUIDPipe) childId: string) {
    const child = await this.access.assertChildAccess(user.id, childId);
    const { rows } = await this.db.query(
      `SELECT * FROM devices WHERE child_id = $1 AND status = 'active' ORDER BY enrolled_at`,
      [childId],
    );
    return rows.map((d) => toDeviceDto(d, child.policy_version));
  }

  /**
   * "Uninstall from the phone": unlinks the device and tells the app (on its next contact) to switch its
   * protection off and show Android's uninstall dialog. Android requires one tap on the phone to confirm.
   */
  @Post('devices/:deviceId/uninstall')
  @HttpCode(202)
  async requestUninstall(@CurrentUser() user: AuthUser, @Param('deviceId', ParseUUIDPipe) deviceId: string) {
    const device = await this.access.assertDeviceAccess(user.id, deviceId);
    await this.db.query("UPDATE devices SET status = 'retired', retired_at = now(), uninstall_requested = true WHERE id = $1", [deviceId]);
    await this.audit.log({ familyId: device.family_id, actorType: 'user', actorId: user.id, action: 'device.uninstall', targetType: 'device', targetId: deviceId });
    return { requested: true };
  }

  @Delete('devices/:deviceId')
  @HttpCode(204)
  async retire(@CurrentUser() user: AuthUser, @Param('deviceId', ParseUUIDPipe) deviceId: string) {
    const device = await this.access.assertDeviceAccess(user.id, deviceId);
    await this.db.query("UPDATE devices SET status = 'retired', retired_at = now() WHERE id = $1", [deviceId]);
    await this.audit.log({ familyId: device.family_id, actorType: 'user', actorId: user.id, action: 'device.retire', targetType: 'device', targetId: deviceId });
  }
}

export function toDeviceDto(d: any, currentPolicyVersion: number) {
  const lastSeen = d.last_seen_at ? new Date(d.last_seen_at) : null;
  const online = !!lastSeen && Date.now() - lastSeen.getTime() < ONLINE_WINDOW_SECONDS * 1000;
  return {
    id: d.id,
    platform: d.platform,
    model: d.model,
    manufacturer: d.manufacturer,
    osVersion: d.os_version,
    appVersion: d.app_version,
    mode: d.mode,
    online,
    /** Best guess while silent: 'shutdown' (phone said it was turning off), 'battery' (was nearly empty) or 'unknown'. */
    offlineReason: online ? null : guessOfflineReason(d),
    battery: d.battery_level === null || d.battery_level === undefined ? null : { level: d.battery_level, charging: !!d.charging },
    uninstallProtection: d.uninstall_protection ?? null,
    lastBootAt: d.last_boot_at ? new Date(d.last_boot_at).toISOString() : null,
    lastSeenAt: lastSeen?.toISOString() ?? null,
    permissions: d.permission_state ?? {},
    vpnActive: d.vpn_active,
    capabilities: d.capabilities ?? [],
    policyVersionApplied: d.last_policy_version_applied,
    policyUpToDate: d.last_policy_version_applied === currentPolicyVersion,
    enrolledAt: new Date(d.enrolled_at).toISOString(),
  };
}

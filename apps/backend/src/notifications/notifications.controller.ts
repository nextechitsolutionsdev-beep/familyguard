import { Controller, Get, HttpCode, Param, ParseUUIDPipe, Post, Query, UseGuards } from '@nestjs/common';
import { ParentAuthGuard } from '../auth/parent-auth.guard';
import { AuthUser, CurrentUser } from '../common/request';
import { DatabaseService } from '../database/database.service';

@Controller('v1/notifications')
@UseGuards(ParentAuthGuard)
export class NotificationsController {
  constructor(private readonly db: DatabaseService) {}

  @Get()
  async list(@CurrentUser() u: AuthUser, @Query('limit') limitRaw?: string) {
    const limit = Math.min(Math.max(Number(limitRaw) || 50, 1), 200);
    const { rows } = await this.db.query(
      `SELECT n.id, n.type, n.payload, n.read_at, n.created_at, n.child_id, c.name AS child_name, n.device_id, d.model AS device_model
         FROM notifications n
         JOIN family_members m ON m.family_id = n.family_id AND m.user_id = $1
         LEFT JOIN children c ON c.id = n.child_id
         LEFT JOIN devices d ON d.id = n.device_id
        ORDER BY n.created_at DESC LIMIT $2`,
      [u.id, limit],
    );
    const unread = await this.db.query(
      `SELECT count(*)::int AS n FROM notifications n JOIN family_members m ON m.family_id = n.family_id AND m.user_id = $1
        WHERE n.read_at IS NULL`,
      [u.id],
    );
    return {
      unreadCount: unread.rows[0].n,
      items: rows.map((r) => ({
        id: r.id,
        type: r.type,
        payload: r.payload,
        read: !!r.read_at,
        createdAt: new Date(r.created_at).toISOString(),
        childId: r.child_id,
        childName: r.child_name,
        deviceId: r.device_id,
        deviceModel: r.device_model,
      })),
    };
  }

  @Post(':id/read')
  @HttpCode(204)
  async markRead(@CurrentUser() u: AuthUser, @Param('id', ParseUUIDPipe) id: string) {
    await this.db.query(
      `UPDATE notifications n SET read_at = now() FROM family_members m
        WHERE n.id = $2 AND m.family_id = n.family_id AND m.user_id = $1 AND n.read_at IS NULL`,
      [u.id, id],
    );
  }

  @Post('read-all')
  @HttpCode(204)
  async markAllRead(@CurrentUser() u: AuthUser) {
    await this.db.query(
      `UPDATE notifications n SET read_at = now() FROM family_members m
        WHERE m.family_id = n.family_id AND m.user_id = $1 AND n.read_at IS NULL`,
      [u.id],
    );
  }
}

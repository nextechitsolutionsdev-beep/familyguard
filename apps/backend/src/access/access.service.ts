import { Injectable } from '@nestjs/common';
import { notFound } from '../common/errors';
import { DatabaseService, Queryable } from '../database/database.service';

export interface ChildRow {
  id: string;
  family_id: string;
  name: string;
  birth_year: number | null;
  timezone: string;
  avatar_color: string;
  policy_version: number;
  created_at: Date;
}

/**
 * Tenant isolation: every parent request touching a family resource goes through here.
 * Resources of other families return 404 (not 403) so their existence is not revealed.
 */
@Injectable()
export class AccessService {
  constructor(private readonly db: DatabaseService) {}

  async assertFamilyMember(userId: string, familyId: string, q: Queryable = this.db): Promise<'owner' | 'guardian'> {
    const { rows } = await q.query('SELECT role FROM family_members WHERE user_id = $1 AND family_id = $2', [userId, familyId]);
    if (!rows.length) throw notFound('family');
    return rows[0].role;
  }

  async assertChildAccess(userId: string, childId: string, q: Queryable = this.db): Promise<ChildRow> {
    const { rows } = await q.query<ChildRow>(
      `SELECT c.* FROM children c
         JOIN family_members m ON m.family_id = c.family_id AND m.user_id = $1
        WHERE c.id = $2 AND c.deleted_at IS NULL`,
      [userId, childId],
    );
    if (!rows.length) throw notFound('child');
    return rows[0];
  }

  async assertDeviceAccess(userId: string, deviceId: string): Promise<{ id: string; child_id: string; family_id: string }> {
    const { rows } = await this.db.query(
      `SELECT d.id, d.child_id, c.family_id FROM devices d
         JOIN children c ON c.id = d.child_id AND c.deleted_at IS NULL
         JOIN family_members m ON m.family_id = c.family_id AND m.user_id = $1
        WHERE d.id = $2`,
      [userId, deviceId],
    );
    if (!rows.length) throw notFound('device');
    return rows[0];
  }
}

import { Injectable, Logger } from '@nestjs/common';
import { DatabaseService, Queryable } from '../database/database.service';

export interface AuditEntry {
  familyId: string | null;
  actorType: 'user' | 'device' | 'system';
  actorId: string | null;
  action: string;
  targetType?: string;
  targetId?: string;
  metadata?: Record<string, unknown>;
}

/** Append-only record of who changed what (parent actions, device enrollment, ...). */
@Injectable()
export class AuditService {
  private readonly logger = new Logger('Audit');

  constructor(private readonly db: DatabaseService) {}

  async log(entry: AuditEntry, q: Queryable = this.db) {
    try {
      await q.query(
        `INSERT INTO audit_log (family_id, actor_type, actor_id, action, target_type, target_id, metadata)
         VALUES ($1,$2,$3,$4,$5,$6,$7)`,
        [entry.familyId, entry.actorType, entry.actorId, entry.action, entry.targetType ?? null, entry.targetId ?? null, entry.metadata ?? {}],
      );
    } catch (err) {
      // Auditing must never break the user's action when outside a transaction; log loudly instead.
      if (q !== this.db) throw err;
      this.logger.error(`Failed to write audit entry ${entry.action}: ${(err as Error).message}`);
    }
  }
}

import { Inject, Injectable } from '@nestjs/common';
import { jwtVerify, SignJWT } from 'jose';
import { AuditService } from '../common/audit.service';
import { DUMMY_PASSWORD_HASH, hashPassword, randomToken, sha256, verifyPassword } from '../common/crypto';
import { AppError } from '../common/errors';
import { AppConfig, CONFIG } from '../config/config';
import { DatabaseService, Queryable } from '../database/database.service';

export interface TokenPair {
  accessToken: string;
  refreshToken: string;
  expiresIn: number;
}

@Injectable()
export class AuthService {
  private readonly key: Uint8Array;

  constructor(
    private readonly db: DatabaseService,
    private readonly audit: AuditService,
    @Inject(CONFIG) private readonly config: AppConfig,
  ) {
    this.key = new TextEncoder().encode(config.JWT_SECRET);
  }

  /** Creates the parent account and their family (they become its owner). */
  async register(input: { email: string; password: string; displayName: string; locale: 'ar' | 'en' }) {
    const passwordHash = await hashPassword(input.password);
    const result = await this.db.tx(async (q) => {
      const existing = await q.query('SELECT 1 FROM users WHERE lower(email) = lower($1) AND deleted_at IS NULL', [input.email]);
      if (existing.rows.length) throw new AppError(409, 'EMAIL_TAKEN', 'An account with this email already exists');
      const { rows } = await q.query(
        'INSERT INTO users (email, password_hash, display_name, locale) VALUES ($1,$2,$3,$4) RETURNING id',
        [input.email.trim(), passwordHash, input.displayName.trim(), input.locale],
      );
      const userId: string = rows[0].id;
      const fam = await q.query('INSERT INTO families (name, created_by) VALUES ($1,$2) RETURNING id', [input.displayName.trim(), userId]);
      await q.query("INSERT INTO family_members (family_id, user_id, role) VALUES ($1,$2,'owner')", [fam.rows[0].id, userId]);
      await this.audit.log({ familyId: fam.rows[0].id, actorType: 'user', actorId: userId, action: 'user.register' }, q);
      return { userId, tokens: await this.issueTokens(userId, q) };
    });
    return result;
  }

  async login(email: string, password: string) {
    const { rows } = await this.db.query(
      'SELECT id, password_hash FROM users WHERE lower(email) = lower($1) AND deleted_at IS NULL',
      [email],
    );
    // Always run the hash check so response time doesn't reveal whether the email exists.
    const ok = await verifyPassword(password, rows[0]?.password_hash ?? DUMMY_PASSWORD_HASH);
    if (!rows.length || !ok) throw new AppError(401, 'INVALID_CREDENTIALS', 'Wrong email or password');
    return { userId: rows[0].id as string, tokens: await this.issueTokens(rows[0].id) };
  }

  /**
   * Rotates a refresh token. If an already-used token is presented again (possible theft),
   * every session of that user is revoked.
   */
  async refresh(refreshToken: string): Promise<TokenPair> {
    const hash = sha256(refreshToken);
    // Reuse check runs outside the rotation transaction: revoking inside it and then throwing
    // would roll the revocation back.
    const reused = await this.db.query('SELECT user_id FROM refresh_tokens WHERE token_hash = $1 AND revoked_at IS NOT NULL', [hash]);
    if (reused.rows.length) {
      await this.db.query('UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = $1 AND revoked_at IS NULL', [reused.rows[0].user_id]);
      throw new AppError(401, 'INVALID_REFRESH_TOKEN');
    }
    return this.db.tx(async (q) => {
      const { rows } = await q.query(
        'SELECT id, user_id, expires_at, revoked_at FROM refresh_tokens WHERE token_hash = $1 FOR UPDATE',
        [hash],
      );
      const row = rows[0];
      if (!row || row.revoked_at) throw new AppError(401, 'INVALID_REFRESH_TOKEN');
      if (new Date(row.expires_at) < new Date()) throw new AppError(401, 'INVALID_REFRESH_TOKEN');
      await q.query('UPDATE refresh_tokens SET revoked_at = now() WHERE id = $1', [row.id]);
      return this.issueTokens(row.user_id, q);
    });
  }

  async logout(refreshToken: string) {
    await this.db.query('UPDATE refresh_tokens SET revoked_at = now() WHERE token_hash = $1 AND revoked_at IS NULL', [
      sha256(refreshToken),
    ]);
  }

  async verifyAccessToken(token: string): Promise<string> {
    try {
      const { payload } = await jwtVerify(token, this.key, { algorithms: ['HS256'], issuer: 'familyguard' });
      if (payload.typ !== 'access' || typeof payload.sub !== 'string') throw new Error('bad token type');
      return payload.sub;
    } catch {
      throw new AppError(401, 'UNAUTHORIZED', 'Please sign in again');
    }
  }

  private async issueTokens(userId: string, q: Queryable = this.db): Promise<TokenPair> {
    const ttl = this.config.ACCESS_TOKEN_TTL_SECONDS;
    const accessToken = await new SignJWT({ typ: 'access' })
      .setProtectedHeader({ alg: 'HS256' })
      .setSubject(userId)
      .setIssuer('familyguard')
      .setIssuedAt()
      .setExpirationTime(`${ttl}s`)
      .sign(this.key);
    const refreshToken = randomToken();
    await q.query(
      `INSERT INTO refresh_tokens (user_id, token_hash, expires_at) VALUES ($1, $2, now() + make_interval(days => $3))`,
      [userId, sha256(refreshToken), this.config.REFRESH_TOKEN_TTL_DAYS],
    );
    return { accessToken, refreshToken, expiresIn: ttl };
  }
}

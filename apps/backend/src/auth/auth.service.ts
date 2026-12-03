import { Inject, Injectable } from '@nestjs/common';
import { jwtVerify, SignJWT } from 'jose';
import { AuditService } from '../common/audit.service';
import { DUMMY_PASSWORD_HASH, hashPassword, randomToken, sha256, verifyPassword } from '../common/crypto';
import { AppError } from '../common/errors';
import { AppConfig, CONFIG } from '../config/config';
import { DatabaseService, Queryable } from '../database/database.service';
import { GoogleIdentity } from './google.service';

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
    return this.db.tx(async (q) => {
      const existing = await q.query('SELECT 1 FROM users WHERE lower(email) = lower($1) AND deleted_at IS NULL', [input.email]);
      if (existing.rows.length) throw new AppError(409, 'EMAIL_TAKEN', 'An account with this email already exists');
      const userId = await this.createParent(q, { email: input.email, passwordHash, googleSub: null, displayName: input.displayName, locale: input.locale });
      return { userId, tokens: await this.issueTokens(userId, q) };
    });
  }

  /**
   * Signs a parent in with a verified Google identity, creating the account on first use.
   * If a password account already uses the same email, it is linked to Google and its password is
   * removed and its sessions revoked: email addresses are not verified at registration, so whoever
   * typed that password may not own the mailbox (account pre-hijacking).
   */
  async signInWithGoogle(google: GoogleIdentity, locale: 'ar' | 'en') {
    return this.db.tx(async (q) => {
      const bySub = await q.query('SELECT id FROM users WHERE google_sub = $1 AND deleted_at IS NULL', [google.sub]);
      if (bySub.rows.length) {
        const userId: string = bySub.rows[0].id;
        return { userId, created: false, tokens: await this.issueTokens(userId, q) };
      }
      const byEmail = await q.query(
        'SELECT id, google_sub FROM users WHERE lower(email) = lower($1) AND deleted_at IS NULL FOR UPDATE',
        [google.email],
      );
      if (byEmail.rows.length) {
        if (byEmail.rows[0].google_sub) throw new AppError(409, 'EMAIL_TAKEN', 'This email belongs to another Google account');
        const userId: string = byEmail.rows[0].id;
        await q.query('UPDATE users SET google_sub = $2, password_hash = NULL WHERE id = $1', [userId, google.sub]);
        await q.query('UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = $1 AND revoked_at IS NULL', [userId]);
        await this.audit.log({ actorType: 'user', actorId: userId, action: 'user.google_linked', familyId: null }, q);
        return { userId, created: false, tokens: await this.issueTokens(userId, q) };
      }
      const userId = await this.createParent(q, { email: google.email, passwordHash: null, googleSub: google.sub, displayName: google.name, locale });
      return { userId, created: true, tokens: await this.issueTokens(userId, q) };
    });
  }

  /** Creates the user and their family (they become its owner). */
  private async createParent(
    q: Queryable,
    u: { email: string; passwordHash: string | null; googleSub: string | null; displayName: string; locale: 'ar' | 'en' },
  ): Promise<string> {
    const { rows } = await q.query(
      'INSERT INTO users (email, password_hash, google_sub, display_name, locale) VALUES ($1,$2,$3,$4,$5) RETURNING id',
      [u.email.trim(), u.passwordHash, u.googleSub, u.displayName.trim(), u.locale],
    );
    const userId: string = rows[0].id;
    const fam = await q.query('INSERT INTO families (name, created_by) VALUES ($1,$2) RETURNING id', [u.displayName.trim(), userId]);
    await q.query("INSERT INTO family_members (family_id, user_id, role) VALUES ($1,$2,'owner')", [fam.rows[0].id, userId]);
    await this.audit.log({ familyId: fam.rows[0].id, actorType: 'user', actorId: userId, action: 'user.register' }, q);
    return userId;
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

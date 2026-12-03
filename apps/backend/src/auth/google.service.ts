import { Inject, Injectable } from '@nestjs/common';
import { createRemoteJWKSet, jwtVerify } from 'jose';
import { AppError } from '../common/errors';
import { AppConfig, CONFIG } from '../config/config';

export interface GoogleIdentity {
  sub: string;
  email: string;
  name: string;
}

/** Verifies Google ID tokens (from the web button or the Android Credential Manager). */
@Injectable()
export class GoogleService {
  private jwks?: ReturnType<typeof createRemoteJWKSet>;

  constructor(@Inject(CONFIG) private readonly config: AppConfig) {}

  get clientId(): string | undefined {
    return this.config.GOOGLE_CLIENT_ID || undefined;
  }

  async verify(idToken: string): Promise<GoogleIdentity> {
    const clientId = this.clientId;
    if (!clientId) throw new AppError(404, 'GOOGLE_NOT_CONFIGURED', 'Google sign-in is not set up on this server');
    this.jwks ??= createRemoteJWKSet(new URL(this.config.GOOGLE_JWKS_URL));
    let payload: Record<string, unknown>;
    try {
      ({ payload } = await jwtVerify(idToken, this.jwks, {
        audience: clientId,
        issuer: ['https://accounts.google.com', 'accounts.google.com'],
        algorithms: ['RS256'],
      }));
    } catch {
      throw new AppError(401, 'GOOGLE_TOKEN_INVALID', 'Google sign-in failed, please try again');
    }
    const email = typeof payload.email === 'string' ? payload.email : '';
    if (typeof payload.sub !== 'string' || !email || payload.email_verified !== true) {
      throw new AppError(401, 'GOOGLE_EMAIL_UNVERIFIED', 'This Google account has no verified email');
    }
    const name = typeof payload.name === 'string' && payload.name.trim() ? payload.name.trim().slice(0, 80) : email.split('@')[0];
    return { sub: payload.sub, email, name };
  }
}

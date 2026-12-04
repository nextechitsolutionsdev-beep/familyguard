import { Body, Controller, Get, HttpCode, Patch, Post, UseGuards } from '@nestjs/common';
import { z } from 'zod';
import { AppError, parse } from '../common/errors';
import { RateLimit } from '../common/rate-limit';
import { AuthUser, CurrentUser } from '../common/request';
import { DatabaseService } from '../database/database.service';
import { AuthService } from './auth.service';
import { GoogleService } from './google.service';
import { Inject } from '@nestjs/common';
import { adminEmails } from '../admin/admin.guard';
import { AppConfig, CONFIG } from '../config/config';
import { ParentAuthGuard } from './parent-auth.guard';

const registerSchema = z.object({
  email: z.string().trim().email().max(254),
  password: z.string().min(8).max(200),
  displayName: z.string().trim().min(1).max(80),
  locale: z.enum(['ar', 'en']).default('ar'),
});
const loginSchema = z.object({ email: z.string().trim().max(254), password: z.string().max(200) });
const googleSchema = z.object({ credential: z.string().min(20).max(4096), locale: z.enum(['ar', 'en']).default('ar') });
const refreshSchema = z.object({ refreshToken: z.string().min(10).max(200) });
const updateMeSchema = z.object({
  displayName: z.string().trim().min(1).max(80).optional(),
  locale: z.enum(['ar', 'en']).optional(),
});

@Controller('v1')
export class AuthController {
  constructor(
    private readonly auth: AuthService,
    private readonly db: DatabaseService,
    private readonly google: GoogleService,
    @Inject(CONFIG) private readonly config: AppConfig,
  ) {}

  /** Public: which sign-in methods this server offers (the Google client ID is not a secret). */
  @Get('auth/options')
  options() {
    const clientId = this.google.clientId;
    return { google: clientId ? { clientId } : null };
  }

  @Post('auth/google')
  @HttpCode(200)
  @RateLimit(20, 60)
  async googleSignIn(@Body() body: unknown) {
    const { credential, locale } = parse(googleSchema, body);
    const identity = await this.google.verify(credential);
    const { tokens, created } = await this.auth.signInWithGoogle(identity, locale);
    return { ...tokens, created };
  }

  @Post('auth/register')
  @RateLimit(10, 60)
  async register(@Body() body: unknown) {
    const input = parse(registerSchema, body);
    const { tokens } = await this.auth.register(input);
    return tokens;
  }

  @Post('auth/login')
  @HttpCode(200)
  @RateLimit(10, 60)
  async login(@Body() body: unknown) {
    const { email, password } = parse(loginSchema, body);
    const { tokens } = await this.auth.login(email, password);
    return tokens;
  }

  @Post('auth/refresh')
  @HttpCode(200)
  @RateLimit(30, 60)
  refresh(@Body() body: unknown) {
    return this.auth.refresh(parse(refreshSchema, body).refreshToken);
  }

  @Post('auth/logout')
  @HttpCode(204)
  async logout(@Body() body: unknown) {
    await this.auth.logout(parse(refreshSchema, body).refreshToken);
  }

  @Get('me')
  @UseGuards(ParentAuthGuard)
  async me(@CurrentUser() user: AuthUser) {
    const { rows } = await this.db.query(
      'SELECT id, email, display_name, locale, created_at FROM users WHERE id = $1 AND deleted_at IS NULL',
      [user.id],
    );
    if (!rows.length) throw new AppError(401, 'UNAUTHORIZED', 'Account no longer exists');
    const families = await this.db.query(
      `SELECT f.id, f.name, m.role FROM families f JOIN family_members m ON m.family_id = f.id
        WHERE m.user_id = $1 ORDER BY f.created_at`,
      [user.id],
    );
    const u = rows[0];
    return {
      id: u.id,
      email: u.email,
      displayName: u.display_name,
      locale: u.locale,
      isAdmin: adminEmails(this.config).has(String(u.email).toLowerCase()),
      families: families.rows.map((f) => ({ id: f.id, name: f.name, role: f.role })),
    };
  }

  @Patch('me')
  @UseGuards(ParentAuthGuard)
  async updateMe(@CurrentUser() user: AuthUser, @Body() body: unknown) {
    const input = parse(updateMeSchema, body);
    await this.db.query(
      'UPDATE users SET display_name = COALESCE($2, display_name), locale = COALESCE($3, locale) WHERE id = $1',
      [user.id, input.displayName ?? null, input.locale ?? null],
    );
    return this.me(user);
  }
}

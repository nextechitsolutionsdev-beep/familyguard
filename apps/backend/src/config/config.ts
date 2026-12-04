import { existsSync } from 'node:fs';
import { resolve } from 'node:path';
import { z } from 'zod';

/** Injection token for the validated configuration object. */
export const CONFIG = Symbol('CONFIG');

const bool = z
  .string()
  .optional()
  .transform((v) => v === 'true' || v === '1');

const schema = z.object({
  NODE_ENV: z.enum(['development', 'production', 'test']).default('development'),
  HOST: z.string().default('0.0.0.0'),
  PORT: z.coerce.number().int().min(1).max(65535).default(8080),
  DATABASE_URL: z.string().min(1, 'DATABASE_URL is required'),
  /** Secret used to sign parent access tokens. Must be long and random in production. */
  JWT_SECRET: z.string().min(32, 'JWT_SECRET must be at least 32 characters'),
  ACCESS_TOKEN_TTL_SECONDS: z.coerce.number().int().min(60).default(900),
  REFRESH_TOKEN_TTL_DAYS: z.coerce.number().int().min(1).default(30),
  /** Folder that contains the built parent dashboard (index.html). Optional. */
  DASHBOARD_DIR: z.string().optional(),
  /** Folder whose files are downloadable at /download/<name> (the child APK). Optional. */
  DOWNLOADS_DIR: z.string().optional(),
  /** Minutes without contact before a device is reported offline. */
  DEVICE_OFFLINE_MINUTES: z.coerce.number().int().min(1).default(30),
  /** Hours of silence before the second, stronger "may have been removed" alert. */
  DEVICE_LONG_OFFLINE_HOURS: z.coerce.number().int().min(1).default(24),
  /** Public address of this server in production (e.g. https://app.example.com). Put into pairing QR codes. */
  PUBLIC_URL: z.string().url().optional(),
  /** Disable background jobs (used in tests). */
  DISABLE_JOBS: bool,
  /** Comma-separated list of extra origins allowed to call the API (CORS). */
  CORS_ORIGINS: z.string().default(''),
  /** Platform owners (comma-separated emails): see the admin dashboard. Empty = no admin area. */
  ADMIN_EMAILS: z.string().default(''),
  /** Google OAuth "Web application" client ID. When set, parents can sign in with Google. */
  GOOGLE_CLIENT_ID: z.string().trim().optional(),
  /** Where Google's signing keys are published (overridden only in tests). */
  GOOGLE_JWKS_URL: z.string().url().default('https://www.googleapis.com/oauth2/v3/certs'),
  /** Set to true when running behind a reverse proxy (nginx/caddy) in production. */
  TRUST_PROXY: bool,
});

export type AppConfig = z.infer<typeof schema>;

/**
 * Loads environment variables (optionally from a .env file) and validates them.
 * Fails fast with a readable message when something is missing.
 */
export function loadConfig(env: NodeJS.ProcessEnv = process.env, envFile?: string): AppConfig {
  const file = envFile ?? resolve(process.cwd(), '.env');
  if (existsSync(file) && typeof process.loadEnvFile === 'function') {
    process.loadEnvFile(file);
  }
  const parsed = schema.safeParse(env);
  if (!parsed.success) {
    const issues = parsed.error.issues.map((i) => `  - ${i.path.join('.')}: ${i.message}`).join('\n');
    throw new Error(`Invalid configuration:\n${issues}`);
  }
  if (parsed.data.NODE_ENV === 'production' && parsed.data.JWT_SECRET.includes('change-me')) {
    throw new Error('JWT_SECRET still has the example value. Generate a real secret for production.');
  }
  return parsed.data;
}

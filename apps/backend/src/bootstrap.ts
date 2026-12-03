import { Logger } from '@nestjs/common';
import { NestFactory } from '@nestjs/core';
import { NestExpressApplication } from '@nestjs/platform-express';
import { existsSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { NextFunction, Request, Response } from 'express';
import { AppModule } from './app.module';
import { AppConfig } from './config/config';
import { DatabaseService } from './database/database.service';
import { runMigrations } from './database/migrator';

/** Builds the HTTP application (used by main.ts and by the end-to-end tests). */
export async function createApp(config: AppConfig, opts: { logger?: boolean } = {}) {
  const app = await NestFactory.create<NestExpressApplication>(AppModule.forRoot(config), {
    logger: opts.logger === false ? false : ['error', 'warn', 'log'],
    bodyParser: false,
  });
  if (config.TRUST_PROXY) app.set('trust proxy', 1);
  app.disable('x-powered-by');
  app.useBodyParser('json', { limit: '2mb' });

  const origins = config.CORS_ORIGINS.split(',').map((o) => o.trim()).filter(Boolean);
  if (origins.length) app.enableCors({ origin: origins, credentials: false });

  // Basic security headers (a full CSP is planned for Phase 5).
  app.use((_req: Request, res: Response, next: NextFunction) => {
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader('X-Frame-Options', 'DENY');
    // Google's sign-in button checks the page origin, so send the origin (never the full URL) to other sites.
    res.setHeader('Referrer-Policy', 'strict-origin-when-cross-origin');
    next();
  });

  // Ready-to-install files (child APK) at /download/... so the phone can download them directly.
  const downloadsDir = config.DOWNLOADS_DIR ? resolve(config.DOWNLOADS_DIR) : undefined;
  if (downloadsDir && existsSync(downloadsDir)) {
    // Never cache the APK (browsers or Cloudflare): after an update, phones must get the new version at once.
    app.useStaticAssets(downloadsDir, {
      prefix: '/download/',
      index: false,
      etag: false,
      lastModified: false,
      setHeaders: (res: Response) => res.setHeader('Cache-Control', 'private, no-cache, no-store, must-revalidate'),
    });
  }

  // Serve the parent dashboard (single-page app) from the same server, if it has been built.
  const dashboardDir = config.DASHBOARD_DIR ? resolve(config.DASHBOARD_DIR) : undefined;
  if (dashboardDir && existsSync(join(dashboardDir, 'index.html'))) {
    app.useStaticAssets(dashboardDir, { index: false, maxAge: '1h' });
    app.use((req: Request, res: Response, next: NextFunction) => {
      const isApi = req.path.startsWith('/v1') || req.path.startsWith('/device/') || req.path.startsWith('/health') || req.path.startsWith('/download/');
      if (req.method !== 'GET' || isApi) return next();
      res.setHeader('Cache-Control', 'no-cache');
      res.sendFile(join(dashboardDir, 'index.html'));
    });
  }

  await runMigrations(app.get(DatabaseService).pool, undefined, (m) => Logger.log(m, 'Migrations'));
  return app;
}

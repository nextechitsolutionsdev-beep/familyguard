import { Controller, Get, Param, Res } from '@nestjs/common';
import { Response } from 'express';
import { notFound } from '../common/errors';
import { DatabaseService } from '../database/database.service';

/**
 * App icons for the dashboard's <img> tags. Content-addressed by SHA-256 (the hash is the name),
 * so responses never change and can be cached forever. App icons are public artwork; no login needed.
 */
@Controller('v1/icons')
export class IconsController {
  constructor(private readonly db: DatabaseService) {}

  @Get(':hash')
  async get(@Param('hash') hash: string, @Res() res: Response) {
    if (!/^[0-9a-f]{64}$/.test(hash)) throw notFound('icon');
    const { rows } = await this.db.query('SELECT png FROM app_icons WHERE hash = $1', [hash]);
    if (!rows.length) throw notFound('icon');
    res.setHeader('Content-Type', 'image/png');
    res.setHeader('Cache-Control', 'public, max-age=31536000, immutable');
    res.send(rows[0].png);
  }
}

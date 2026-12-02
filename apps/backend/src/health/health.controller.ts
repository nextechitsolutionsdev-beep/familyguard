import { Controller, Get, Inject } from '@nestjs/common';
import { networkInterfaces } from 'node:os';
import { AppConfig, CONFIG } from '../config/config';
import { DatabaseService } from '../database/database.service';

@Controller()
export class HealthController {
  constructor(
    private readonly db: DatabaseService,
    @Inject(CONFIG) private readonly config: AppConfig,
  ) {}

  /** Used by the start script, monitoring and load balancers. */
  @Get('health')
  async health() {
    const started = Date.now();
    await this.db.query('SELECT 1');
    return { status: 'ok', database: 'ok', dbLatencyMs: Date.now() - started, time: new Date().toISOString() };
  }

  /**
   * Addresses a phone on the same network can use to reach this server.
   * Shown in the "link a phone" screen. In production PUBLIC_URL would be used instead (Phase 5).
   */
  @Get('v1/server-info')
  serverInfo() {
    // Skip virtual adapters (WSL, Hyper-V, VirtualBox, VMware): phones can't reach those.
    const lan = Object.entries(networkInterfaces())
      .filter(([name]) => !/vEthernet|VirtualBox|VMware|Loopback|WSL|Hyper-V/i.test(name))
      .map(([, list]) => list)
      .flat()
      .filter((i) => i && i.family === 'IPv4' && !i.internal && !i.address.startsWith('169.254.'))
      // Home routers almost always use 192.168.x.x, so list those first.
      .sort((a, b) => Number(b!.address.startsWith('192.168.')) - Number(a!.address.startsWith('192.168.')))
      .map((i) => `http://${i!.address}:${this.config.PORT}`);
    return { publicUrl: this.config.PUBLIC_URL ?? null, lanUrls: lan, port: this.config.PORT };
  }
}

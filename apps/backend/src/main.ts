import 'reflect-metadata';
import { Logger } from '@nestjs/common';
import { networkInterfaces } from 'node:os';
import { createApp } from './bootstrap';
import { loadConfig } from './config/config';

/** Local network addresses, printed so the owner knows what to type on the phone. */
function lanAddresses(): string[] {
  return Object.values(networkInterfaces())
    .flat()
    .filter((i) => i && i.family === 'IPv4' && !i.internal)
    .map((i) => i!.address);
}

async function main() {
  const config = loadConfig();
  const app = await createApp(config);
  app.enableShutdownHooks();
  await app.listen(config.PORT, config.HOST);
  const log = new Logger('FamilyGuard');
  log.log(`Server ready on port ${config.PORT}`);
  log.log(`Dashboard on this PC:   http://localhost:${config.PORT}`);
  for (const ip of lanAddresses()) log.log(`Dashboard / phone (same Wi-Fi): http://${ip}:${config.PORT}`);
}

main().catch((err) => {
  console.error(`\nFamilyGuard server failed to start:\n${err?.message ?? err}\n`);
  process.exit(1);
});

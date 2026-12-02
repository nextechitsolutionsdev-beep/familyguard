/* Command-line entry: `npm run migrate` applies pending database migrations and exits. */
import { Pool } from 'pg';
import { loadConfig } from '../config/config';
import { runMigrations } from './migrator';

async function main() {
  const config = loadConfig();
  const pool = new Pool({ connectionString: config.DATABASE_URL });
  try {
    const applied = await runMigrations(pool, undefined, (m) => console.log(m));
    console.log(applied.length ? `Done: ${applied.length} migration(s) applied.` : 'Database is up to date.');
  } finally {
    await pool.end();
  }
}

main().catch((err) => {
  console.error(err.message);
  process.exit(1);
});

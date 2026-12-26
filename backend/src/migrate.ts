import { readFile, readdir } from 'node:fs/promises';
import { join } from 'node:path';
import { createHash } from 'node:crypto';
import { Client } from 'pg';

export async function migrate(connectionString: string): Promise<void> {
  if (!connectionString) throw new Error('DATABASE_URL required');
  const db = new Client({ connectionString });
  await db.connect();
  try {
    await db.query('BEGIN');
    await db.query('SELECT pg_advisory_xact_lock(7142026)');
    await db.query('CREATE TABLE IF NOT EXISTS schema_migrations (name text PRIMARY KEY, checksum text NOT NULL, applied_at timestamptz NOT NULL DEFAULT now())');
    const dir = join(__dirname, '../migrations');
    for (const name of (await readdir(dir)).filter(name => /^\d+_.*\.sql$/.test(name)).sort()) {
      const sql = await readFile(join(dir, name), 'utf8');
      const hash = createHash('sha256').update(sql.replace(/\r\n/g, '\n')).digest('hex');
      const row = (await db.query('SELECT checksum FROM schema_migrations WHERE name=$1', [name])).rows[0];
      if (row && row.checksum !== hash) throw new Error('Migration checksum mismatch');
      if (row) continue;
      await db.query(sql);
      await db.query('INSERT INTO schema_migrations (name,checksum) VALUES ($1,$2)', [name,hash]);
    }
    await db.query('COMMIT');
  } catch (error) {
    await db.query('ROLLBACK');
    throw error;
  } finally { await db.end(); }
}

if (require.main === module) migrate(process.env.DATABASE_URL ?? '').then(
  () => console.info('PostgreSQL migrations applied.'),
  () => { console.error('Cannot apply migrations. Check DATABASE_URL, database privileges and migration checksums.'); process.exitCode = 1; }
);

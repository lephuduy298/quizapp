import { readFile } from 'node:fs/promises';
import type { Pool, PoolConnection, RowDataPacket } from 'mysql2/promise';

export async function transaction<T>(pool: Pool, work: (client: PoolConnection) => Promise<T>): Promise<T> {
  const client = await pool.getConnection();
  try {
    // Refresh lookup must not pin an old snapshot while waiting for the session lock.
    await client.query('SET TRANSACTION ISOLATION LEVEL READ COMMITTED');
    await client.beginTransaction();
    const result = await work(client);
    await client.commit();
    return result;
  } catch (error) {
    await client.rollback();
    throw error;
  } finally {
    client.release();
  }
}

export async function migrate(pool: Pool): Promise<void> {
  const sql = await readFile(new URL('../migrations/001_auth.sql', import.meta.url), 'utf8');
  const client = await pool.getConnection();
  let locked = false;
  try {
    const [locks] = await client.query<RowDataPacket[]>(
      "SELECT GET_LOCK(SHA2(CONCAT('quizai:migrate:', DATABASE()), 256), 30) AS acquired");
    if (locks[0]?.acquired !== 1) throw new Error('Could not acquire migration lock.');
    locked = true;
    await client.query(`CREATE TABLE IF NOT EXISTS schema_migrations
      (version INTEGER PRIMARY KEY, applied_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)) ENGINE=InnoDB`);
    const [applied] = await client.query<RowDataPacket[]>('SELECT version FROM schema_migrations WHERE version = 1');
    if (applied.length === 0) {
      // MySQL DDL implicitly commits; each statement is restartable and uses IF NOT EXISTS.
      for (const statement of sql.split(';').map(part => part.trim()).filter(Boolean)) await client.query(statement);
      await client.query('INSERT INTO schema_migrations(version) VALUES (1)');
    }
  } finally {
    try {
      if (locked) await client.query("SELECT RELEASE_LOCK(SHA2(CONCAT('quizai:migrate:', DATABASE()), 256))");
    } finally { client.release(); }
  }
}

import { createPool, readConfig } from './config.js';
import { migrate } from './db.js';

const pool = createPool(readConfig());
try {
  await migrate(pool);
  console.log('Database migration complete.');
} catch {
  console.error('Migration failed. Check database access and migration state.');
  process.exitCode = 1;
} finally {
  await pool.end();
}

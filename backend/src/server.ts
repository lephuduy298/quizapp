import { buildApp } from './app.js';
import { createPool, readConfig } from './config.js';

const config = readConfig();
const pool = createPool(config);
pool.on('error', () => console.error('Database connection error.'));
const app = await buildApp({ pool, trustedProxy: config.trustedProxy, requireHttps: config.production });
app.addHook('onClose', async () => { await pool.end(); });
for (const signal of ['SIGTERM', 'SIGINT'] as const) process.once(signal, () => { void app.close(); });
try {
  await app.listen({ host: config.host, port: config.port });
} catch {
  console.error('Backend failed to start. Check configuration, port and database migration.');
  await app.close();
  process.exitCode = 1;
}

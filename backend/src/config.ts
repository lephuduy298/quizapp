import { Pool } from 'pg';

export function readConfig(env: NodeJS.ProcessEnv = process.env) {
  const production = env.NODE_ENV === 'production';
  if (!env.DATABASE_URL) throw new Error('DATABASE_URL is required.');
  const port = Number(env.PORT ?? 3000);
  if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error('PORT must be 1–65535.');
  const trustedProxy = env.TRUSTED_PROXY?.split(',').map(value => value.trim()).filter(Boolean);
  if (production && !trustedProxy?.length) throw new Error('Production requires explicit TRUSTED_PROXY addresses behind TLS.');
  if (production && env.DATABASE_SSL !== 'true') throw new Error('Production requires DATABASE_SSL=true.');
  let databaseUrl: URL;
  try { databaseUrl = new URL(env.DATABASE_URL); }
  catch { throw new Error('Invalid DATABASE_URL.'); }
  if (!['postgres:', 'postgresql:'].includes(databaseUrl.protocol)) throw new Error('Invalid DATABASE_URL protocol.');
  // URL SSL flags can override pg.ssl and accidentally disable certificate verification.
  if ([...databaseUrl.searchParams.keys()].some(key => /^ssl/i.test(key))) throw new Error('Configure SSL using DATABASE_SSL, not URL parameters.');
  return { port, host: env.HOST ?? '127.0.0.1', production, trustedProxy,
    databaseUrl: env.DATABASE_URL, databaseSsl: env.DATABASE_SSL === 'true' };
}

export function createPool(config: ReturnType<typeof readConfig>): Pool {
  return new Pool({ connectionString: config.databaseUrl, max: 10, connectionTimeoutMillis: 5_000,
    ssl: config.databaseSsl ? { rejectUnauthorized: true } : false,
    options: '-c statement_timeout=10000 -c idle_in_transaction_session_timeout=15000' });
}

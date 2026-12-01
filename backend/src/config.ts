import { createPool as mysqlPool, type Pool } from 'mysql2/promise';
import { isIP } from 'node:net';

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
  if (databaseUrl.protocol !== 'mysql:') throw new Error('Invalid DATABASE_URL protocol; use mysql://.');
  if ([...databaseUrl.searchParams.keys()].some(key => /^ssl/i.test(key))) throw new Error('Configure SSL using DATABASE_SSL, not URL parameters.');
  if (databaseUrl.search) throw new Error('DATABASE_URL query parameters are not supported.');
  if (databaseUrl.pathname.length <= 1) throw new Error('DATABASE_URL must include a database name.');
  const hostname = databaseUrl.hostname.replace(/^\[|\]$/g, '');
  // mysql2/Node may fall back to checking localhost instead of the target IP during TLS.
  if (env.DATABASE_SSL === 'true' && isIP(hostname)) throw new Error('MySQL TLS requires a DNS hostname, not an IP address.');
  return { port, host: env.HOST ?? '127.0.0.1', production, trustedProxy,
    databaseUrl: env.DATABASE_URL, databaseSsl: env.DATABASE_SSL === 'true' };
}

export function createPool(config: ReturnType<typeof readConfig>): Pool {
  const url = new URL(config.databaseUrl);
  const hostname = url.hostname.replace(/^\[|\]$/g, '');
  return mysqlPool({ host: hostname, port: Number(url.port || 3306),
    user: decodeURIComponent(url.username), password: decodeURIComponent(url.password),
    database: decodeURIComponent(url.pathname.slice(1)),
    connectionLimit: 10, connectTimeout: 5_000, timezone: 'Z', charset: 'utf8mb4',
    multipleStatements: false,
    // Only localhost development may retrieve the SHA-2 authentication key without TLS.
    allowPublicKeyRetrieval: !config.databaseSsl && ['localhost', '127.0.0.1', '::1'].includes(hostname),
    ssl: config.databaseSsl ? { rejectUnauthorized: true, verifyIdentity: true } : undefined });
}

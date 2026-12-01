import { randomUUID } from 'node:crypto';
import { Writable } from 'node:stream';
import type { RowDataPacket } from 'mysql2/promise';
import { createPool, readConfig } from '../src/config.js';
import { verify } from 'argon2';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { migrate } from '../src/db.js';

const testUrl = process.env.TEST_DATABASE_URL ??
  'mysql://quizai_test:local_test_only@127.0.0.1:53306/quizai_auth_test';
const parsedUrl = new URL(testUrl);
if (!parsedUrl.pathname.endsWith('_test') || !['localhost', '127.0.0.1'].includes(parsedUrl.hostname)) {
  throw new Error('Tests require a dedicated localhost database whose name ends with _test.');
}
const schema = `quizai_auth_test_${randomUUID().replaceAll('-', '')}_test`;
const admin = createPool(readConfig({ DATABASE_URL: testUrl }));
const suiteUrl = new URL(testUrl);
suiteUrl.pathname = `/${schema}`;
const pool = createPool(readConfig({ DATABASE_URL: suiteUrl.toString() }));
async function rows(sql: string): Promise<RowDataPacket[]> {
  return (await pool.query<RowDataPacket[]>(sql))[0];
}
const password = 'Mật khẩu an toàn 🔒 123';
let now: number;
let logLines: string[];
const stream = new Writable({ write(chunk, _encoding, callback) { logLines.push(String(chunk)); callback(); } });
const makeApp = () => buildApp({ pool, clock: () => now, logger: { stream, level: 'info' } });
let app: Awaited<ReturnType<typeof buildApp>>;
type Tokens = {
  user: { id: string; username: string };
  accessToken: string; refreshToken: string; accessExpiresAt: string; refreshExpiresAt: string;
};
const post = (url: string, payload: unknown, ip = '127.0.0.1') =>
  app.inject({ method: 'POST', url, payload: payload as object, remoteAddress: ip });
async function register(username = 'alice', value = password) {
  return post('/auth/register', { username, password: value });
}
async function login(username = 'alice', value = password, ip = '127.0.0.1') {
  return post('/auth/login', { username, password: value }, ip);
}
async function signedIn(username = 'alice'): Promise<Tokens> {
  expect((await register(username)).statusCode).toBe(201);
  const response = await login(username);
  expect(response.statusCode).toBe(200);
  return response.json();
}
const me = (token: string) => app.inject({ url: '/auth/me', headers: { authorization: `Bearer ${token}` } });

beforeAll(async () => {
  await admin.query(`CREATE DATABASE ${schema} CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin`);
  await migrate(pool);
});
beforeEach(async () => {
  for (const table of ['refresh_tokens', 'sessions', 'users', 'auth_limits']) await pool.query(`DELETE FROM ${table}`);
  now = Date.UTC(2026, 10, 30, 2);
  logLines = [];
  app = await makeApp();
});
// Close each server without closing the pool injected by the caller.
afterEach(async () => { await app?.close(); });
afterAll(async () => {
  await pool.end();
  await admin.query(`DROP DATABASE IF EXISTS ${schema}`);
  await admin.end();
});

describe('registration and password storage', () => {
  it('stores separate Argon2id salted hashes, never the original password', async () => {
    expect((await register()).statusCode).toBe(201);
    expect((await register('bob')).statusCode).toBe(201);
    const users = await rows('SELECT * FROM users ORDER BY username');
    expect(users).toHaveLength(2);
    expect(users[0]!.password_hash).toMatch(/^\$argon2id\$v=19\$m=19456,t=2,p=1\$/);
    expect(users[0]!.password_hash).not.toBe(users[1]!.password_hash);
    expect(await verify(users[0]!.password_hash, password)).toBe(true);
    expect(await verify(users[0]!.password_hash, 'wrong')).toBe(false);
    expect(JSON.stringify(users)).not.toContain(password);
  });

  it('normalizes username and returns an immutable ID rather than accepting ownerId', async () => {
    const response = await register('  ALICE  ');
    expect(response.statusCode).toBe(201);
    expect(response.json().user).toEqual({ id: expect.any(String), username: 'alice' });
    expect((await login(' Alice ')).statusCode).toBe(200);
    expect((await register('alice')).statusCode).toBe(409);
    expect((await post('/auth/register', { username: 'bob', password, ownerId: 'forged' })).statusCode).toBe(400);
  });

  it('makes concurrent duplicate registration safe', async () => {
    const responses = await Promise.all([register(), register(' ALICE ')]);
    expect(responses.map(r => r.statusCode).sort()).toEqual([201, 409]);
    expect((await rows('SELECT count(*) AS n FROM users'))[0]!.n).toBe(1);
  });

  it('accepts 15–128 Unicode code points and preserves whitespace in passwords', async () => {
    const value = ' '.repeat(2) + '🔒'.repeat(15) + ' '.repeat(2);
    expect((await register('unicode', value)).statusCode).toBe(201);
    expect((await login('unicode', value.trim())).statusCode).toBe(401);
    expect((await login('unicode', value)).statusCode).toBe(200);
    expect((await register('maximum', '🔒'.repeat(128))).statusCode).toBe(201);
    expect((await register('minimum', 'a'.repeat(15))).statusCode).toBe(201);
    expect((await register('short', 'a'.repeat(14))).statusCode).toBe(400);
    expect((await register('long', '🔒'.repeat(129))).statusCode).toBe(400);
  });

  it('rejects invalid input and oversized bodies without leaking values', async () => {
    for (const payload of [{}, { username: '', password }, { username: 'a'.repeat(65), password },
      { username: 'alice', password: 123 }, { username: 'a\nlice', password },
      { username: "alice' OR 1=1--", password }]) {
      const response = await post('/auth/register', payload);
      expect(response.statusCode).toBe(400);
      expect(response.json().code).toBe('INVALID_INPUT');
    }
    expect((await register('large', 'x'.repeat(20_000))).statusCode).toBe(413);
    expect(logLines.join('')).not.toContain(password);
  });
});

describe('login throttling persisted in MySQL', () => {
  it('returns the same failure for unknown accounts and wrong passwords', async () => {
    await register();
    const known = await login('alice', 'wrong');
    const unknown = await login('unknown', 'wrong');
    expect(known.statusCode).toBe(401);
    expect(unknown.statusCode).toBe(401);
    expect(known.json().code).toBe('INVALID_CREDENTIALS');
    expect(unknown.json().message).toBe(known.json().message);
  });

  it('blocks on failure 5, survives restart, and permits login after 15 minutes', async () => {
    await register();
    for (let i = 0; i < 4; i++) expect((await login('alice', 'wrong')).statusCode).toBe(401);
    const locked = await login(' ALICE ', 'wrong');
    expect(locked.statusCode).toBe(429);
    expect(locked.headers['retry-after']).toBe('900');
    await app.close(); app = await makeApp();
    expect((await login()).statusCode).toBe(429);
    now += 15 * 60_000;
    expect((await login()).statusCode).toBe(200);
  });

  it('resets failure count on success and after the observation window', async () => {
    await register();
    for (let i = 0; i < 4; i++) await login('alice', 'wrong');
    expect((await login()).statusCode).toBe(200);
    for (let i = 0; i < 4; i++) expect((await login('alice', 'wrong')).statusCode).toBe(401);
    now += 15 * 60_000;
    expect((await login('alice', 'wrong')).statusCode).toBe(401);
    expect((await login()).statusCode).toBe(200);
  });

  it('serializes concurrent failures and does not revoke existing sessions', async () => {
    const tokens = await signedIn();
    const responses = await Promise.all(Array.from({ length: 8 }, () => login('alice', 'wrong')));
    expect(responses.filter(r => r.statusCode === 401)).toHaveLength(4);
    expect(responses.filter(r => r.statusCode === 429)).toHaveLength(4);
    expect((await me(tokens.accessToken)).statusCode).toBe(200);
  });

  it('limits login IP across usernames and restart; ignores forged forwarding headers', async () => {
    for (let i = 0; i < 30; i++) expect((await login(`unknown${i}`, 'wrong', '192.0.2.10')).statusCode).toBe(401);
    await app.close(); app = await makeApp();
    const blocked = await app.inject({ method: 'POST', url: '/auth/login',
      payload: { username: 'other', password: 'wrong' }, remoteAddress: '192.0.2.10',
      headers: { 'x-forwarded-for': '198.51.100.20' } });
    expect(blocked.statusCode).toBe(429);
    expect((await login('different', 'wrong', '192.0.2.11')).statusCode).toBe(401);
    now += 15 * 60_000;
    expect((await login('other', 'wrong', '192.0.2.10')).statusCode).toBe(401);
  });

  it('limits registration before hashing and survives application restart', async () => {
    for (let i = 0; i < 10; i++) expect((await register(`new${i}`)).statusCode).toBe(201);
    await app.close(); app = await makeApp();
    expect((await register('blocked')).statusCode).toBe(429);
  });
});

describe('sessions, refresh rotation and revocation', () => {
  it('uses 256-bit tokens and only stores hashes; responses cannot be cached', async () => {
    const tokens = await signedIn();
    expect(Buffer.from(tokens.accessToken, 'base64url')).toHaveLength(32);
    expect(Buffer.from(tokens.refreshToken, 'base64url')).toHaveLength(32);
    expect(tokens.accessToken).not.toBe(tokens.refreshToken);
    expect(Date.parse(tokens.accessExpiresAt) - now).toBe(15 * 60_000);
    expect(Date.parse(tokens.refreshExpiresAt) - now).toBe(7 * 24 * 60 * 60_000);
    const stored = JSON.stringify([
      ...await rows('SELECT * FROM sessions'),
      ...await rows('SELECT * FROM refresh_tokens'),
    ]);
    expect(stored).not.toContain(tokens.accessToken);
    expect(stored).not.toContain(tokens.refreshToken);
    expect((await me(tokens.accessToken)).json().user.id).toBe(tokens.user.id);
    const response = await login();
    expect(response.headers['cache-control']).toBe('no-store');
    for (const secret of [password, tokens.accessToken, tokens.refreshToken, response.json().accessToken]) {
      expect(logLines.join('')).not.toContain(secret);
    }
  });

  it('rejects malformed, absent, forged, and expired access tokens', async () => {
    const tokens = await signedIn();
    expect((await app.inject({ url: '/auth/me' })).statusCode).toBe(401);
    expect((await me('bad')).statusCode).toBe(401);
    expect((await me('x'.repeat(43))).statusCode).toBe(401);
    now += 15 * 60_000;
    expect((await me(tokens.accessToken)).statusCode).toBe(401);
    expect((await post('/auth/refresh', { refreshToken: tokens.refreshToken })).statusCode).toBe(200);
  });

  it('rotates refresh and access tokens without extending the absolute expiry', async () => {
    const initial = await signedIn(); now += 60_000;
    const response = await post('/auth/refresh', { refreshToken: initial.refreshToken });
    expect(response.statusCode).toBe(200);
    const next: Tokens = response.json();
    expect(next.refreshToken).not.toBe(initial.refreshToken);
    expect(next.accessToken).not.toBe(initial.accessToken);
    expect(next.refreshExpiresAt).toBe(initial.refreshExpiresAt);
    expect((await me(initial.accessToken)).statusCode).toBe(401);
    expect((await me(next.accessToken)).statusCode).toBe(200);
  });

  it('revokes the entire session on refresh token reuse, including the new token', async () => {
    const initial = await signedIn();
    const next = (await post('/auth/refresh', { refreshToken: initial.refreshToken })).json<Tokens>();
    expect((await post('/auth/refresh', { refreshToken: initial.refreshToken })).statusCode).toBe(401);
    expect((await me(next.accessToken)).statusCode).toBe(401);
    expect((await post('/auth/refresh', { refreshToken: next.refreshToken })).statusCode).toBe(401);
  });

  it('allows only one simultaneous refresh and revokes its session after reuse', async () => {
    const initial = await signedIn();
    const results = await Promise.all([0, 1].map(() => post('/auth/refresh', { refreshToken: initial.refreshToken })));
    expect(results.map(r => r.statusCode).sort()).toEqual([200, 401]);
    const winner = results.find(r => r.statusCode === 200)!.json<Tokens>();
    expect((await me(winner.accessToken)).statusCode).toBe(401);
  });

  it('rejects refresh at absolute expiry and caps refreshed access expiry at that boundary', async () => {
    const initial = await signedIn();
    now = Date.parse(initial.refreshExpiresAt) - 60_000;
    const next = (await post('/auth/refresh', { refreshToken: initial.refreshToken })).json<Tokens>();
    expect(next.accessExpiresAt).toBe(initial.refreshExpiresAt);
    now += 60_000;
    expect((await me(next.accessToken)).statusCode).toBe(401);
    expect((await post('/auth/refresh', { refreshToken: next.refreshToken })).statusCode).toBe(401);
  });

  it('logout with current or consumed refresh token is idempotent and scoped to its session', async () => {
    const alice = await signedIn();
    const bob = await signedIn('bob');
    await post('/auth/refresh', { refreshToken: alice.refreshToken });
    expect((await post('/auth/logout', { refreshToken: alice.refreshToken })).statusCode).toBe(204);
    expect((await post('/auth/logout', { refreshToken: alice.refreshToken })).statusCode).toBe(204);
    expect((await me(alice.accessToken)).statusCode).toBe(401);
    expect((await me(bob.accessToken)).statusCode).toBe(200);
    expect((await post('/auth/logout', { refreshToken: 'z'.repeat(43) })).statusCode).toBe(204);
  });

  it('supports bearer logout and rejects ambiguous or unauthenticated requests', async () => {
    const tokens = await signedIn();
    expect((await post('/auth/logout', {})).statusCode).toBe(401);
    expect((await app.inject({ method: 'POST', url: '/auth/logout', payload: { refreshToken: tokens.refreshToken },
      headers: { authorization: `Bearer ${tokens.accessToken}` } })).statusCode).toBe(400);
    expect((await app.inject({ method: 'POST', url: '/auth/logout', payload: {},
      headers: { authorization: `Bearer ${tokens.accessToken}` } })).statusCode).toBe(204);
    expect((await me(tokens.accessToken)).statusCode).toBe(401);
    expect((await post('/auth/refresh', { refreshToken: tokens.refreshToken })).statusCode).toBe(401);
  });

  it('logout wins against concurrent refresh and survives app restart', async () => {
    const initial = await signedIn();
    await Promise.all([
      post('/auth/refresh', { refreshToken: initial.refreshToken }),
      post('/auth/logout', { refreshToken: initial.refreshToken }),
    ]);
    await app.close(); app = await makeApp();
    expect((await me(initial.accessToken)).statusCode).toBe(401);
    expect((await rows('SELECT revoked_at FROM sessions'))[0]!.revoked_at).not.toBeNull();
  });

  it('returns sanitized errors and never logs payloads, tokens or credentials in URLs', async () => {
    const initial = await signedIn();
    const response = await app.inject({ url: `/not-found?token=${initial.refreshToken}`,
      headers: { authorization: `Bearer ${initial.accessToken}` } });
    expect(response.statusCode).toBe(404);
    expect(response.body).not.toContain(initial.refreshToken);
    const malformed = await app.inject({ url: `/invalid-%ZZ-${initial.refreshToken}` });
    expect(malformed.statusCode).toBe(400);
    expect(malformed.body).not.toContain(initial.refreshToken);
    expect(logLines.join('')).not.toContain(initial.refreshToken);
    expect(logLines.join('')).not.toContain(initial.accessToken);
    expect(logLines.join('')).not.toContain(password);
  });

  it('enforces HTTPS and only trusts forwarding headers from the configured proxy', async () => {
    await app.close();
    app = await buildApp({ pool, clock: () => now, logger: false, requireHttps: true,
      trustedProxy: ['127.0.0.1/32'] });
    expect((await app.inject({ url: '/health', remoteAddress: '192.0.2.1',
      headers: { 'x-forwarded-proto': 'https' } })).statusCode).toBe(400);
    const trusted = await app.inject({ url: '/health', remoteAddress: '127.0.0.1',
      headers: { 'x-forwarded-proto': 'https' } });
    expect(trusted.statusCode).toBe(200);
    expect(trusted.headers['strict-transport-security']).toBe('max-age=31536000');
  });

  it('applies migration idempotently without dropping existing accounts', async () => {
    const initial = await signedIn();
    await Promise.all([migrate(pool), migrate(pool)]);
    expect((await me(initial.accessToken)).statusCode).toBe(200);
    expect((await rows('SELECT count(*) AS n FROM schema_migrations'))[0]!.n).toBe(1);
  });

  it('keeps accented usernames distinct in both account data and lockout counters', async () => {
    expect((await register('tuan', 'First-account-password')).statusCode).toBe(201);
    expect((await register('tuấn', 'Second-account-password')).statusCode).toBe(201);
    for (let i = 0; i < 5; i++) await login('tuan', 'wrong');
    expect((await login('tuấn', 'Second-account-password')).statusCode).toBe(200);
    expect((await login('tuan', 'First-account-password')).statusCode).toBe(429);
  });

  it('stores and compares millisecond UTC expiry regardless of the host timezone', async () => {
    now += 123;
    const initial = await signedIn();
    const stored = (await rows('SELECT access_expires_at FROM sessions'))[0]!.access_expires_at;
    expect(stored).toBeInstanceOf(Date);
    expect(stored.toISOString()).toBe(initial.accessExpiresAt);
    now = Date.parse(initial.accessExpiresAt) - 1;
    expect((await me(initial.accessToken)).statusCode).toBe(200);
    now++;
    expect((await me(initial.accessToken)).statusCode).toBe(401);
  });

  it('resumes an interrupted migration with some tables already created', async () => {
    await pool.query('DELETE FROM schema_migrations');
    await pool.query('DROP TABLE auth_limits');
    await migrate(pool);
    expect((await signedIn()).user.username).toBe('alice');
    expect((await rows('SELECT count(*) AS n FROM schema_migrations'))[0]!.n).toBe(1);
  });
});

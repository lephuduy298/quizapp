import { describe, expect, it } from 'vitest';
import { inspect } from 'node:util';
import { readConfig } from '../src/config.js';

const base = { DATABASE_URL: 'mysql://user:password@localhost:3306/quizai' };
describe('deployment configuration', () => {
  it('defaults to a loopback development server', () => {
    expect(readConfig(base)).toMatchObject({ host: '127.0.0.1', port: 3000, production: false, databaseSsl: false });
  });
  it('requires a database and a valid port', () => {
    expect(() => readConfig({})).toThrow('DATABASE_URL');
    for (const port of ['0', '-1', '65536', '1.5', 'abc']) expect(() => readConfig({ ...base, PORT: port })).toThrow('PORT');
  });
  it('requires explicit TLS proxy and verified database TLS in production', () => {
    const production = { ...base, NODE_ENV: 'production' };
    expect(() => readConfig(production)).toThrow('TRUSTED_PROXY');
    expect(() => readConfig({ ...production, TRUSTED_PROXY: '127.0.0.1/32' })).toThrow('DATABASE_SSL');
    expect(readConfig({ ...production, TRUSTED_PROXY: '127.0.0.1/32', DATABASE_SSL: 'true' })).toMatchObject({
      production: true, databaseSsl: true, trustedProxy: ['127.0.0.1/32'],
    });
  });
  it('rejects database URL flags that could bypass TLS verification', () => {
    expect(() => readConfig({ ...base, DATABASE_URL: base.DATABASE_URL + '?sslmode=no-verify' })).toThrow('SSL');
    expect(() => readConfig({ ...base, DATABASE_URL: 'https://example.com' })).toThrow('protocol');
  });

  it('never exposes database credentials when a malformed URL prevents startup', () => {
    let captured: unknown;
    try {
      readConfig({ DATABASE_URL: 'mysql://user:SECRET_SENTINEL@localhost:invalid/quizai' });
    } catch (error) { captured = error; }
    expect(captured).toBeInstanceOf(Error);
    expect(inspect(captured)).not.toContain('SECRET_SENTINEL');
  });

  it('requires a DNS hostname for MySQL TLS instead of ambiguous IP certificate checks', () => {
    for (const host of ['127.0.0.1', '192.0.2.10', '[::1]']) {
      expect(() => readConfig({ DATABASE_URL: `mysql://user:password@${host}:3306/quizai`, DATABASE_SSL: 'true' })).toThrow('DNS');
    }
    expect(readConfig({ DATABASE_URL: 'mysql://user:password@db.example.com:3306/quizai', DATABASE_SSL: 'true' }).databaseSsl).toBe(true);
    expect(readConfig({ DATABASE_URL: 'mysql://user:password@127.0.0.1:3306/quizai' }).databaseSsl).toBe(false);
  });
});

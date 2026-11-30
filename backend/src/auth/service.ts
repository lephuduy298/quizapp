import { randomUUID } from 'node:crypto';
import { argon2id, hash, verify } from 'argon2';
import type { Pool, PoolClient } from 'pg';
import { transaction } from '../db.js';
import { hashToken, isToken, issueTokens, REFRESH_MS, type Principal, type SessionRow, type TokenResponse, type User } from './session.js';

const WINDOW_MS = 15 * 60_000;
const HASH_OPTIONS = { type: argon2id, memoryCost: 19 * 1024, timeCost: 2, parallelism: 1 } as const;
export class AuthError extends Error {
  constructor(public status: number, public code: string, message: string, public retryAfter?: number) { super(message); }
}
const invalidCredentials = () => new AuthError(401, 'INVALID_CREDENTIALS', 'Tên đăng nhập hoặc mật khẩu không đúng.');
const invalidSession = () => new AuthError(401, 'INVALID_SESSION', 'Phiên không hợp lệ hoặc đã hết hạn.');
const limited = (seconds: number) => new AuthError(429, 'AUTH_RATE_LIMITED', 'Vui lòng thử lại sau.', seconds);
const invalidInput = () => new AuthError(400, 'INVALID_INPUT', 'Dữ liệu không hợp lệ.');
const points = (value: string) => [...value].length;

interface LimitRow { attempts: number; window_started_at: Date; blocked_until: Date | null }
interface UserRow extends User { password_hash: string }

function normalizeUsername(input: string): string {
  const username = input.trim().toLowerCase();
  if (points(username) < 1 || points(username) > 64 || !/^[\p{L}\p{N}_.-]+$/u.test(username)) throw invalidInput();
  return username;
}

async function lockLimit(client: PoolClient, key: string, now: number): Promise<LimitRow> {
  await client.query('INSERT INTO auth_limits(key,window_started_at) VALUES ($1,$2) ON CONFLICT DO NOTHING', [key, new Date(now)]);
  return (await client.query<LimitRow>('SELECT * FROM auth_limits WHERE key=$1 FOR UPDATE', [key])).rows[0]!;
}

export class AuthService {
  private constructor(private pool: Pool, private clock: () => number, private dummyHash: string) {}

  static async create(pool: Pool, clock: () => number): Promise<AuthService> {
    return new AuthService(pool, clock, await hash(randomUUID(), HASH_OPTIONS));
  }

  async limitIp(action: 'login' | 'register' | 'refresh' | 'logout', ip: string): Promise<void> {
    const max = { login: 30, register: 10, refresh: 120, logout: 120 }[action];
    const retryAfter = await transaction(this.pool, async client => {
      const key = `ip:${action}:${ip}`;
      const row = await lockLimit(client, key, this.clock());
      const now = this.clock();
      const fresh = now >= row.window_started_at.getTime() + WINDOW_MS;
      const attempts = fresh ? 0 : row.attempts;
      if (attempts >= max) return Math.ceil((row.window_started_at.getTime() + WINDOW_MS - now) / 1000);
      await client.query('UPDATE auth_limits SET attempts=$2,window_started_at=$3 WHERE key=$1',
        [key, attempts + 1, fresh ? new Date(now) : row.window_started_at]);
      return 0;
    });
    if (retryAfter) throw limited(retryAfter);
  }

  async register(rawUsername: string, password: string): Promise<{ user: User }> {
    const username = normalizeUsername(rawUsername);
    if (points(password) < 15 || points(password) > 128) throw invalidInput();
    const id = randomUUID();
    const passwordHash = await hash(password, HASH_OPTIONS);
    const created = await this.pool.query(`INSERT INTO users(id,username,display_name,password_hash)
      VALUES ($1,$2,$3,$4) ON CONFLICT(username) DO NOTHING RETURNING id,username`,
    [id, username, rawUsername.trim(), passwordHash]);
    if (!created.rowCount) throw new AuthError(409, 'USERNAME_UNAVAILABLE', 'Không thể sử dụng tên đăng nhập này.');
    return { user: created.rows[0] as User };
  }

  async login(rawUsername: string, password: string): Promise<TokenResponse> {
    const username = normalizeUsername(rawUsername);
    const result = await transaction(this.pool, async client => {
      const key = `account:${username}`;
      const row = await lockLimit(client, key, this.clock());
      const now = this.clock();
      if (row.blocked_until && row.blocked_until.getTime() > now) {
        return limited(Math.ceil((row.blocked_until.getTime() - now) / 1000));
      }
      const user = (await client.query<UserRow>('SELECT id,username,password_hash FROM users WHERE username=$1', [username])).rows[0];
      const valid = await verify(user?.password_hash ?? this.dummyHash, password);
      if (!valid || !user) {
        const reset = row.blocked_until !== null || now >= row.window_started_at.getTime() + WINDOW_MS;
        const attempts = (reset ? 0 : row.attempts) + 1;
        const blockedUntil = attempts >= 5 ? new Date(now + WINDOW_MS) : null;
        await client.query('UPDATE auth_limits SET attempts=$2,window_started_at=$3,blocked_until=$4 WHERE key=$1',
          [key, attempts, reset ? new Date(now) : row.window_started_at, blockedUntil]);
        return blockedUntil ? limited(900) : invalidCredentials();
      }
      await client.query('UPDATE auth_limits SET attempts=0,window_started_at=$2,blocked_until=NULL WHERE key=$1', [key, new Date(now)]);
      return issueTokens(client, { id: user.id, username: user.username }, randomUUID(), now, now + REFRESH_MS, true);
    });
    // Throw only after commit so failed attempts and replay revocation remain durable.
    if (result instanceof AuthError) throw result;
    return result;
  }

  async authenticate(authorization: string | undefined): Promise<Principal> {
    const raw = authorization?.match(/^Bearer ([A-Za-z0-9_-]{43})$/)?.[1];
    if (!raw) throw invalidSession();
    const result = await this.pool.query<{ user_id: string; id: string }>(`SELECT id,user_id FROM sessions
      WHERE access_hash=$1 AND revoked_at IS NULL AND access_expires_at>$2 AND refresh_expires_at>$2`,
    [hashToken(raw), new Date(this.clock())]);
    const session = result.rows[0];
    if (!session) throw invalidSession();
    return { userId: session.user_id, sessionId: session.id };
  }

  private async lockRefreshSession(client: PoolClient, raw: string): Promise<SessionRow | undefined> {
    const token = (await client.query<{ session_id: string }>('SELECT session_id FROM refresh_tokens WHERE token_hash=$1', [hashToken(raw)])).rows[0];
    if (!token) return undefined;
    return (await client.query<SessionRow>('SELECT * FROM sessions WHERE id=$1 FOR UPDATE', [token.session_id])).rows[0];
  }

  async refresh(raw: string): Promise<TokenResponse> {
    if (!isToken(raw)) throw invalidSession();
    const result = await transaction(this.pool, async client => {
      const session = await this.lockRefreshSession(client, raw);
      const now = this.clock();
      if (!session || session.revoked_at || session.refresh_expires_at.getTime() <= now) return invalidSession();
      // Re-read after the session lock; a competing refresh may have consumed this token.
      const token = (await client.query<{ consumed_at: Date | null }>('SELECT consumed_at FROM refresh_tokens WHERE token_hash=$1', [hashToken(raw)])).rows[0]!;
      if (token.consumed_at) {
        await client.query('UPDATE sessions SET revoked_at=$2 WHERE id=$1', [session.id, new Date(now)]);
        return invalidSession();
      }
      await client.query('UPDATE refresh_tokens SET consumed_at=$2 WHERE token_hash=$1', [hashToken(raw), new Date(now)]);
      const user = (await client.query<User>('SELECT id,username FROM users WHERE id=$1', [session.user_id])).rows[0]!;
      return issueTokens(client, user, session.id, now, session.refresh_expires_at.getTime(), false);
    });
    if (result instanceof AuthError) throw result;
    return result;
  }

  async logoutRefresh(raw: string): Promise<void> {
    if (!isToken(raw)) throw invalidInput();
    await transaction(this.pool, async client => {
      const session = await this.lockRefreshSession(client, raw);
      if (session && !session.revoked_at) {
        await client.query('UPDATE sessions SET revoked_at=$2 WHERE id=$1', [session.id, new Date(this.clock())]);
      }
    });
  }

  async logoutPrincipal(principal: Principal): Promise<void> {
    await this.pool.query('UPDATE sessions SET revoked_at=COALESCE(revoked_at,$3) WHERE id=$1 AND user_id=$2',
      [principal.sessionId, principal.userId, new Date(this.clock())]);
  }

  async user(principal: Principal): Promise<User> {
    const row = (await this.pool.query<User>('SELECT id,username FROM users WHERE id=$1', [principal.userId])).rows[0];
    if (!row) throw invalidSession();
    return row;
  }
}

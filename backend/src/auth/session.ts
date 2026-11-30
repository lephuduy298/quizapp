import { createHash, randomBytes } from 'node:crypto';
import type { PoolClient } from 'pg';

export const ACCESS_MS = 15 * 60_000;
export const REFRESH_MS = 7 * 24 * 60 * 60_000;
export const hashToken = (raw: string): string => createHash('sha256').update(raw).digest('hex');
export const newToken = (): string => randomBytes(32).toString('base64url');
export const isToken = (raw: unknown): raw is string => typeof raw === 'string' && /^[A-Za-z0-9_-]{43}$/.test(raw);

export interface User { id: string; username: string }
export interface Principal { userId: string; sessionId: string }
export interface SessionRow {
  id: string; user_id: string; access_expires_at: Date; refresh_expires_at: Date; revoked_at: Date | null;
}
export interface TokenResponse {
  user: User; accessToken: string; refreshToken: string; accessExpiresAt: string; refreshExpiresAt: string;
}

export async function issueTokens(
  client: PoolClient, user: User, sessionId: string, now: number, expiresAt: number, isNew: boolean,
): Promise<TokenResponse> {
  const accessToken = newToken();
  const refreshToken = newToken();
  const accessExpiresAt = new Date(Math.min(now + ACCESS_MS, expiresAt));
  const refreshExpiresAt = new Date(expiresAt);
  if (isNew) {
    await client.query(`INSERT INTO sessions
      (id, user_id, access_hash, access_expires_at, refresh_expires_at, created_at)
      VALUES ($1, $2, $3, $4, $5, $6)`,
    [sessionId, user.id, hashToken(accessToken), accessExpiresAt, refreshExpiresAt, new Date(now)]);
  } else {
    await client.query('UPDATE sessions SET access_hash=$2, access_expires_at=$3 WHERE id=$1',
      [sessionId, hashToken(accessToken), accessExpiresAt]);
  }
  await client.query('INSERT INTO refresh_tokens(token_hash, session_id, created_at) VALUES ($1, $2, $3)',
    [hashToken(refreshToken), sessionId, new Date(now)]);
  return { user, accessToken, refreshToken, accessExpiresAt: accessExpiresAt.toISOString(),
    refreshExpiresAt: refreshExpiresAt.toISOString() };
}

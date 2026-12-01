import { createHash, randomBytes } from 'node:crypto';
import type { PoolConnection, RowDataPacket } from 'mysql2/promise';

export const ACCESS_MS = 15 * 60_000;
export const REFRESH_MS = 7 * 24 * 60 * 60_000;
export const hashToken = (raw: string): string => createHash('sha256').update(raw).digest('hex');
export const newToken = (): string => randomBytes(32).toString('base64url');
export const isToken = (raw: unknown): raw is string => typeof raw === 'string' && /^[A-Za-z0-9_-]{43}$/.test(raw);

export interface User { id: string; username: string }
export interface Principal { userId: string; sessionId: string }
export interface SessionRow extends RowDataPacket {
  id: string; user_id: string; access_expires_at: Date; refresh_expires_at: Date; revoked_at: Date | null;
}
export interface TokenResponse {
  user: User; accessToken: string; refreshToken: string; accessExpiresAt: string; refreshExpiresAt: string;
}

export async function issueTokens(
  client: PoolConnection, user: User, sessionId: string, now: number, expiresAt: number, isNew: boolean,
): Promise<TokenResponse> {
  const accessToken = newToken();
  const refreshToken = newToken();
  const accessExpiresAt = new Date(Math.min(now + ACCESS_MS, expiresAt));
  const refreshExpiresAt = new Date(expiresAt);
  if (isNew) {
    await client.execute(`INSERT INTO sessions
      (id, user_id, access_hash, access_expires_at, refresh_expires_at, created_at)
      VALUES (?, ?, ?, ?, ?, ?)`,
    [sessionId, user.id, hashToken(accessToken), accessExpiresAt, refreshExpiresAt, new Date(now)]);
  } else {
    await client.execute('UPDATE sessions SET access_hash=?, access_expires_at=? WHERE id=?',
      [hashToken(accessToken), accessExpiresAt, sessionId]);
  }
  await client.execute('INSERT INTO refresh_tokens(token_hash, session_id, created_at) VALUES (?, ?, ?)',
    [hashToken(refreshToken), sessionId, new Date(now)]);
  return { user, accessToken, refreshToken, accessExpiresAt: accessExpiresAt.toISOString(),
    refreshExpiresAt: refreshExpiresAt.toISOString() };
}

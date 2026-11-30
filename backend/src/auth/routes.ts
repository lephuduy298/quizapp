import type { FastifyInstance, FastifyRequest } from 'fastify';
import { AuthError, AuthService } from './service.js';
import type { Principal } from './session.js';

const credentials = (minLength: number) => ({
  type: 'object', additionalProperties: false, required: ['username', 'password'],
  properties: { username: { type: 'string', minLength: 1, maxLength: 256 },
    password: { type: 'string', minLength, maxLength: 128 } },
});
const tokenProperty = { type: 'string', pattern: '^[A-Za-z0-9_-]{43}$' };
const refreshBody = { type: 'object', additionalProperties: false, required: ['refreshToken'],
  properties: { refreshToken: tokenProperty } };
interface Credentials { username: string; password: string }

export function registerAuthRoutes(app: FastifyInstance, auth: AuthService): void {
  const authenticate = (request: FastifyRequest): Promise<Principal> => auth.authenticate(request.headers.authorization);
  app.decorate('authenticate', authenticate);

  app.post<{ Body: Credentials }>('/auth/register', { schema: { body: credentials(15) } }, async (request, reply) => {
    await auth.limitIp('register', request.ip);
    return reply.code(201).send(await auth.register(request.body.username, request.body.password));
  });
  app.post<{ Body: Credentials }>('/auth/login', { schema: { body: credentials(1) } }, async request => {
    await auth.limitIp('login', request.ip);
    return auth.login(request.body.username, request.body.password);
  });
  app.post<{ Body: { refreshToken: string } }>('/auth/refresh', { schema: { body: refreshBody } }, async request => {
    await auth.limitIp('refresh', request.ip);
    return auth.refresh(request.body.refreshToken);
  });
  app.post<{ Body: { refreshToken?: string } }>('/auth/logout', {
    schema: { body: { ...refreshBody, required: [] } },
  }, async (request, reply) => {
    await auth.limitIp('logout', request.ip);
    if (request.body.refreshToken && request.headers.authorization) {
      throw new AuthError(400, 'INVALID_INPUT', 'Chỉ sử dụng một hình thức xác thực để đăng xuất.');
    }
    if (request.body.refreshToken) await auth.logoutRefresh(request.body.refreshToken);
    else await auth.logoutPrincipal(await authenticate(request));
    return reply.code(204).send();
  });
  app.get('/auth/me', async request => ({ user: await auth.user(await authenticate(request)) }));
}

declare module 'fastify' {
  interface FastifyInstance { authenticate(request: FastifyRequest): Promise<Principal> }
}

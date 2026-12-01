import { randomUUID } from 'node:crypto';
import Fastify, { LogController, type FastifyServerOptions } from 'fastify';
import type { Pool } from 'mysql2/promise';
import { registerAuthRoutes } from './auth/routes.js';
import { AuthError, AuthService } from './auth/service.js';

export interface AppOptions {
  pool: Pool;
  clock?: () => number;
  logger?: FastifyServerOptions['logger'];
  trustedProxy?: string[];
  requireHttps?: boolean;
}

export async function buildApp(options: AppOptions) {
  const app = Fastify({
    bodyLimit: 16 * 1024,
    requestTimeout: 15_000,
    connectionTimeout: 15_000,
    requestIdHeader: false,
    genReqId: () => randomUUID(),
    trustProxy: options.trustedProxy ?? false,
    logger: options.logger ?? true,
    // Default request logs contain URLs; secrets in query parameters must never be logged.
    logController: new LogController({ disableRequestLogging: true }),
    ajv: { customOptions: { coerceTypes: false, removeAdditional: false } },
    // Router-level URL errors bypass the normal error handler and reflect the path by default.
    routerOptions: {
      onBadUrl: (_path, _request, response) => {
        const requestId = randomUUID();
        response.writeHead(400, { 'content-type': 'application/json; charset=utf-8',
          'cache-control': 'no-store', 'x-content-type-options': 'nosniff', 'x-request-id': requestId });
        response.end(JSON.stringify({ code: 'INVALID_INPUT', message: 'Dữ liệu không hợp lệ.', requestId }));
      },
    },
  });
  const auth = await AuthService.create(options.pool, options.clock ?? Date.now);

  app.addHook('onRequest', async (request, reply) => {
    reply.header('cache-control', 'no-store');
    reply.header('pragma', 'no-cache');
    reply.header('x-content-type-options', 'nosniff');
    reply.header('x-request-id', request.id);
    if (options.requireHttps && request.protocol !== 'https') {
      throw new AuthError(400, 'HTTPS_REQUIRED', 'Yêu cầu kết nối HTTPS.');
    }
    if (options.requireHttps) reply.header('strict-transport-security', 'max-age=31536000');
  });
  app.addHook('onResponse', async (request, reply) => {
    request.log.info({ event: 'request_completed', requestId: request.id, status: reply.statusCode });
  });
  app.setErrorHandler((error, request, reply) => {
    if (error instanceof AuthError) {
      if (error.retryAfter) reply.header('retry-after', error.retryAfter);
      return reply.code(error.status).send({ code: error.code, message: error.message, requestId: request.id });
    }
    const inputError = error as { validation?: unknown; statusCode?: number };
    const status = inputError.statusCode === 413 ? 413 : inputError.validation || inputError.statusCode === 400 ? 400 :
      inputError.statusCode === 415 ? 415 : 500;
    if (status === 500) request.log.error({ event: 'internal_error', requestId: request.id });
    return reply.code(status).send({ code: status === 413 ? 'PAYLOAD_TOO_LARGE' : status === 500 ? 'INTERNAL_ERROR' : 'INVALID_INPUT',
      message: status === 500 ? 'Có lỗi xử lý. Vui lòng thử lại sau.' : 'Dữ liệu không hợp lệ.', requestId: request.id });
  });
  app.setNotFoundHandler((request, reply) => reply.code(404).send({ code: 'NOT_FOUND', message: 'Không tìm thấy API.', requestId: request.id }));
  app.get('/health', async () => {
    await options.pool.query('SELECT 1');
    return { status: 'ok' };
  });
  registerAuthRoutes(app, auth);
  await app.ready();
  return app;
}

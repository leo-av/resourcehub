import test from 'node:test';
import assert from 'node:assert/strict';
import {
  DomainHttpClient,
  GatewayHttpException,
  isSafeRequestId,
  resolveOrGenerateRequestId,
} from '../src/index.ts';

test('PRU-04: valida y regenera X-Request-Id inseguro (>128 chars o caracteres prohibidos)', () => {
  assert.equal(isSafeRequestId('req-123_abc.DEF'), true);
  assert.equal(isSafeRequestId('a'.repeat(129)), false);
  assert.equal(isSafeRequestId('bad header with spaces'), false);

  const preserved = resolveOrGenerateRequestId('req-valid-001', () => 'generated-uuid');
  assert.equal(preserved, 'req-valid-001');

  const regenerated = resolveOrGenerateRequestId('bad/char/value', () => 'generated-uuid-2');
  assert.equal(regenerated, 'generated-uuid-2');
});

test('PRU-04: desempaqueta ResponseWrapper OK con datos y propaga X-Request-Id', async () => {
  let capturedRequestId = '';
  const client = new DomainHttpClient({
    baseUrl: 'https://org-alfa.resourcehub.app',
    requestIdFactory: () => 'req-fixed-01',
    fetchFn: async (_url, init) => {
      const headers = new Headers(init?.headers);
      capturedRequestId = headers.get('X-Request-Id') ?? '';
      return new Response(
        JSON.stringify({
          code: 0,
          requestId: capturedRequestId,
          timestamp: '2026-12-01T15:00:00.000Z',
          description: 'OK',
          data: { id: 'res-1', name: 'Sala Azul' },
        }),
        {
          status: 200,
          headers: {
            'Content-Type': 'application/json',
            'X-Request-Id': capturedRequestId,
          },
        }
      );
    },
  });

  const result = await client.get<{ id: string; name: string }>('/api/v1/app/resources/res-1');
  assert.equal(capturedRequestId, 'req-fixed-01');
  assert.equal(result.requestId, 'req-fixed-01');
  assert.deepEqual(result.data, { id: 'res-1', name: 'Sala Azul' });
});

test('PRU-04: rechaza envoltorio inconsistente que mezcla description y errors', async () => {
  const client = new DomainHttpClient({
    baseUrl: 'https://org-alfa.resourcehub.app',
    requestIdFactory: () => 'req-fixed-02',
    fetchFn: async () =>
      new Response(
        JSON.stringify({
          code: 0,
          requestId: 'req-fixed-02',
          timestamp: '2026-12-01T15:00:00.000Z',
          description: 'OK',
          errors: [{ message: 'Contradictorio' }],
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      ),
  });

  await assert.rejects(
    () => client.get('/api/v1/app/auth/me'),
    (err: unknown) => err instanceof GatewayHttpException && err.code === 900001
  );
});

test('PRU-04: traduce ResponseWrapper KO (100001 y 400501) conservando ErrorDetail.field y requestId', async () => {
  const client = new DomainHttpClient({
    baseUrl: 'https://org-alfa.resourcehub.app',
    requestIdFactory: () => 'req-ko-03',
    fetchFn: async () =>
      new Response(
        JSON.stringify({
          code: 100001,
          requestId: 'req-ko-03',
          timestamp: '2026-12-01T15:00:00.000Z',
          errors: [
            { field: 'lines[1].startAt', message: 'La hora de inicio debe ser anterior al fin' },
          ],
        }),
        {
          status: 400,
          headers: { 'Content-Type': 'application/json', 'X-Request-Id': 'req-ko-03' },
        }
      ),
  });

  await assert.rejects(
    () => client.post('/api/v1/app/reservations', { lines: [] }),
    (err: unknown) =>
      err instanceof GatewayHttpException &&
      err.code === 100001 &&
      err.httpStatus === 400 &&
      err.requestId === 'req-ko-03' &&
      err.errors[0]?.field === 'lines[1].startAt'
  );
});

test('PRU-04: respuesta no JSON 503 produce GatewayHttpException seguro sin filtrar HTML ni stacktrace', async () => {
  const client = new DomainHttpClient({
    baseUrl: 'https://org-alfa.resourcehub.app',
    requestIdFactory: () => 'req-503',
    fetchFn: async () =>
      new Response('<html>internal stacktrace Postgres jdbc://secret</html>', {
        status: 503,
        headers: { 'Content-Type': 'text/html' },
      }),
  });

  await assert.rejects(
    () => client.get('/api/v1/app/resources'),
    (err: unknown) =>
      err instanceof GatewayHttpException &&
      err.code === 900002 &&
      err.httpStatus === 503 &&
      !err.errors.some((e) => e.message.includes('jdbc') || e.message.includes('html'))
  );
});

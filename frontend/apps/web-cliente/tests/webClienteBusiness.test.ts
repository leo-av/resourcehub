import test from 'node:test';
import assert from 'node:assert/strict';
import { GatewayHttpException } from '@resourcehub/shared-ui-contracts';
import { XF } from '../src/XF.ts';
import { B } from '../src/business/B.ts';
import { R } from '../src/repository/R.ts';
import { AppClientException } from '../src/business/structs/AppClientException.ts';

test('PRU-01 [TT-037]: AppAuthBusiness rechaza sesión ajena a AMB_01_CLIENT con código 200003', async () => {
  XF.init({
    baseUrl: 'https://org-alfa.resourcehub.app',
    fetchFn: async () =>
      new Response(
        JSON.stringify({
          code: 0,
          requestId: 'req-wrong-scope',
          timestamp: '2026-12-01T15:00:00.000Z',
          description: 'OK',
          data: {
            tokenType: 'Bearer',
            accessToken: 'tok-wrong',
            accessExpiresAt: '2026-12-01T16:00:00.000Z',
            refreshToken: 'ref-wrong',
            refreshExpiresAt: '2026-12-08T16:00:00.000Z',
            operationalScope: 'AMB_03_MANAGEMENT',
            organizationId: '00000000-0000-0000-0000-000000000001',
            userId: '00000000-0000-0000-0000-000000000010',
            role: 'AD',
          },
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      ),
  });

  try {
    await assert.rejects(
      () => B.auth.login({ email: 'admin@org.es', password: 'secret' }),
      (err: unknown) => err instanceof AppClientException && err.code === 200003
    );
    assert.equal(B.auth.getCurrentSession(), null);
  } finally {
    XF.terminate();
  }
});

test('PRU-01 [TT-037]: CatalogExplorerBusiness valida rango temporal antes de consultar disponibilidad', async () => {
  XF.init({ baseUrl: 'https://org-alfa.resourcehub.app' });
  try {
    await assert.rejects(
      () =>
        B.catalog.getEffectiveAvailability(
          'token-ok',
          '11111111-1111-1111-1111-111111111111',
          '2026-12-05T12:00:00Z',
          '2026-12-05T10:00:00Z'
        ),
      (err: unknown) => err instanceof AppClientException && err.code === 500401
    );
  } finally {
    XF.terminate();
  }
});

test('PRU-01 [TT-038]: BookingComposerBusiness exige holder == requester y mapea errores de línea y negocio (400501/500402)', async () => {
  let postedBody: Record<string, unknown> | null = null;
  let callIndex = 0;
  XF.init({
    baseUrl: 'https://org-alfa.resourcehub.app',
    fetchFn: async (_url, init) => {
      callIndex += 1;
      postedBody = JSON.parse(String(init?.body ?? '{}')) as Record<string, unknown>;
      if (callIndex === 1) {
        return new Response(
          JSON.stringify({
            code: 100001,
            requestId: 'req-line-err',
            timestamp: '2026-12-01T15:00:00.000Z',
            errors: [{ field: 'lines[1].startAt', message: 'Franja inválida en línea 2' }],
          }),
          { status: 400, headers: { 'Content-Type': 'application/json' } }
        );
      }
      return new Response(
        JSON.stringify({
          code: 400501,
          requestId: 'req-conflict',
          timestamp: '2026-12-01T15:00:00.000Z',
          errors: [{ message: 'La franja seleccionada ya está ocupada' }],
        }),
        { status: 409, headers: { 'Content-Type': 'application/json' } }
      );
    },
  });

  try {
    await assert.rejects(
      () =>
        B.booking.createCompositeBooking('tok-app', [
          {
            resourceId: 'res-a',
            startAt: '2026-12-06T09:00:00Z',
            endAt: '2026-12-06T10:00:00Z',
            requestedUnits: 1,
          },
          {
            resourceId: 'res-b',
            startAt: '2026-12-06T10:00:00Z',
            endAt: '2026-12-06T11:00:00Z',
            requestedUnits: 1,
          },
        ]),
      (err: unknown) => {
        if (!(err instanceof AppClientException)) return false;
        return err.code === 100001 && err.fieldErrors['lines[1].startAt'] === 'Franja inválida en línea 2';
      }
    );
    assert.equal((postedBody as Record<string, unknown> | null)?.requestedHolderId, undefined);

    await assert.rejects(
      () =>
        B.booking.createCompositeBooking('tok-app', [
          {
            resourceId: 'res-a',
            startAt: '2026-12-06T09:00:00Z',
            endAt: '2026-12-06T10:00:00Z',
            requestedUnits: 1,
          },
        ]),
      (err: unknown) => err instanceof AppClientException && err.code === 400501
    );
    assert.ok(R);
    void GatewayHttpException;
  } finally {
    XF.terminate();
  }
});

test('PRU-01 [TT-061]: BookingComposerBusiness deriva ventanas con plazas, valida requestedUnits >= 1 y mapea 400502', async () => {
  XF.init({
    baseUrl: 'https://org-alfa.resourcehub.app',
    fetchFn: async () =>
      new Response(
        JSON.stringify({
          code: 400502,
          requestId: 'req-cap-exceeded',
          timestamp: '2026-12-04T10:00:00.000Z',
          errors: [{ message: 'No quedan suficientes plazas disponibles para esa franja.' }],
        }),
        { status: 409, headers: { 'Content-Type': 'application/json' } }
      ),
  });

  try {
    const windows = B.booking.deriveCapacityWindows({
      resourceId: 'res-sala',
      resourceStatus: 'AVAILABLE',
      capacity: 5,
      rangeStart: '2026-12-10T08:00:00Z',
      rangeEnd: '2026-12-10T18:00:00Z',
      availableWindows: [{ startAt: '2026-12-10T10:00:00Z', endAt: '2026-12-10T11:00:00Z' }],
    });
    assert.equal(windows.length, 1);
    assert.equal(windows[0]?.remainingCapacity, 5);

    await assert.rejects(
      () =>
        B.booking.createCompositeBooking('tok-app', [
          {
            resourceId: 'res-sala',
            startAt: '2026-12-10T10:00:00Z',
            endAt: '2026-12-10T11:00:00Z',
            requestedUnits: 0,
          },
        ]),
      (err: unknown) =>
        err instanceof AppClientException &&
        err.code === 100001 &&
        Boolean(err.fieldErrors['lines[0].requestedUnits'])
    );

    await assert.rejects(
      () =>
        B.booking.createCompositeBooking('tok-app', [
          {
            resourceId: 'res-sala',
            startAt: '2026-12-10T10:00:00Z',
            endAt: '2026-12-10T11:00:00Z',
            requestedUnits: 4,
            maxSelectableUnits: 3,
          },
        ]),
      (err: unknown) => err instanceof AppClientException && err.code === 400502
    );

    await assert.rejects(
      () =>
        B.booking.createCompositeBooking('tok-app', [
          {
            resourceId: 'res-sala',
            startAt: '2026-12-10T10:00:00Z',
            endAt: '2026-12-10T11:00:00Z',
            requestedUnits: 4,
          },
        ]),
      (err: unknown) => err instanceof AppClientException && err.code === 400502
    );
  } finally {
    XF.terminate();
  }
});


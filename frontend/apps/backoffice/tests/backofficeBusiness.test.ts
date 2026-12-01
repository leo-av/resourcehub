import test from 'node:test';
import assert from 'node:assert/strict';
import { XF } from '../src/XF.ts';
import { B } from '../src/business/B.ts';
import { BackOfficeException } from '../src/business/structs/BackOfficeException.ts';

test('PRU-01 [TT-040]: WorkspaceAgendaBusiness exige AMB_02_PROFESSIONAL y valida intervalo en cancelación de sesión', async () => {
  XF.init({
    baseUrl: 'https://org-alfa.resourcehub.app',
    fetchFn: async () =>
      new Response(
        JSON.stringify({
          code: 0,
          requestId: 'req-bo-1',
          timestamp: '2026-12-01T15:00:00.000Z',
          description: 'OK',
          data: {
            tokenType: 'Bearer',
            accessToken: 'tok-console',
            accessExpiresAt: '2026-12-01T16:00:00.000Z',
            refreshToken: 'ref',
            refreshExpiresAt: '2026-12-08T16:00:00.000Z',
            operationalScope: 'AMB_03_MANAGEMENT',
            organizationId: 'org-1',
            userId: 'user-1',
            role: 'AD',
          },
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      ),
  });

  try {
    await assert.rejects(
      () => B.workspaceAgenda.loginWorkspace({ email: 'pro@org.es', password: 'secret' }),
      (err: unknown) => err instanceof BackOfficeException && err.code === 200003
    );

    await assert.rejects(
      () =>
        B.workspaceAgenda.cancelSession('tok-ws', {
          resourceId: 'res-person-1',
          sessionStartAt: '2026-12-10T12:00:00Z',
          sessionEndAt: '2026-12-10T10:00:00Z',
        }),
      (err: unknown) => err instanceof BackOfficeException && err.code === 500401
    );
  } finally {
    XF.terminate();
  }
});

test('PRU-01 [TT-041]: ConsoleAuthBusiness y RoleGuardUtils bloquean mutación de usuarios a ACT-MG (200004)', async () => {
  XF.init({ baseUrl: 'https://org-alfa.resourcehub.app' });
  try {
    assert.equal(B.consoleAuth.canMutateUsers('AD'), true);
    assert.equal(B.consoleAuth.canMutateUsers('MG'), false);

    await assert.rejects(
      () =>
        B.consoleCatalog.createUser('tok-mg', 'MG', {
          role: 'EM',
          email: 'pro@org.es',
          fullName: 'Dra. García',
          rawPassword: 'Password123!',
        }),
      (err: unknown) => err instanceof BackOfficeException && err.code === 200004
    );
  } finally {
    XF.terminate();
  }
});

test('PRU-01 [TT-042]: ConsoleBookingBusiness exige holderId en reservas asistidas y valida bloques temporales', async () => {
  XF.init({ baseUrl: 'https://org-alfa.resourcehub.app' });
  try {
    await assert.rejects(
      () =>
        B.consoleBooking.createAssistedBooking('tok-console', '', [
          {
            resourceId: 'res-1',
            startAt: '2026-12-10T09:00:00Z',
            endAt: '2026-12-10T10:00:00Z',
            requestedUnits: 1,
          },
        ]),
      (err: unknown) => err instanceof BackOfficeException && err.code === 100001
    );

    await assert.rejects(
      () =>
        B.consoleBooking.createTemporalBlock('tok-console', 'res-1', {
          origin: 'MANUAL',
          startAt: '2026-12-10T12:00:00Z',
          endAt: '2026-12-10T11:00:00Z',
          forcedConfirmation: false,
        }),
      (err: unknown) => err instanceof BackOfficeException && err.code === 500401
    );
  } finally {
    XF.terminate();
  }
});

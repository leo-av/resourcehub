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

test('PRU-01 [TT-061]: ConsoleBookingBusiness deriva ventanas de plazas y rechaza requestedUnits < 1', async () => {
  XF.init({ baseUrl: 'https://org-alfa.resourcehub.app' });
  try {
    const capacityWindows = B.consoleBooking.deriveCapacityWindows({
      resourceId: 'res-cowork',
      resourceStatus: 'AVAILABLE',
      capacity: 6,
      rangeStart: '2026-12-10T08:00:00Z',
      rangeEnd: '2026-12-10T18:00:00Z',
      availableWindows: [{ startAt: '2026-12-10T10:00:00Z', endAt: '2026-12-10T11:00:00Z' }],
      availableCapacityWindows: [
        { startAt: '2026-12-10T10:00:00Z', endAt: '2026-12-10T11:00:00Z', remainingCapacity: 4 },
      ],
    });
    assert.equal(capacityWindows[0]?.remainingCapacity, 4);

    await assert.rejects(
      () =>
        B.consoleBooking.createAssistedBooking('tok-console', 'holder-1', [
          {
            resourceId: 'res-cowork',
            startAt: '2026-12-10T10:00:00Z',
            endAt: '2026-12-10T11:00:00Z',
            requestedUnits: 0,
          },
        ]),
      (err: unknown) => err instanceof BackOfficeException && err.code === 100001
    );
  } finally {
    XF.terminate();
  }
});

test('PRU-01 [TT-062]: ResourceHierarchyBusiness construye árbol ltree y bloquea ciclos (500303) y exceso de profundidad (500302)', async () => {
  XF.init({ baseUrl: 'https://org-alfa.resourcehub.app' });
  const root = {
    id: 'res-root',
    resourceTypeId: 'rt-space',
    code: 'PAB-01',
    name: 'Pabellón Central',
    status: 'AVAILABLE' as const,
    capacity: 1,
    requiresApproval: false,
    allowProfessionalApproval: false,
    rootId: 'res-root',
    hierarchyPath: 'r_root',
    depth: 0,
    createdAt: '2026-12-01T10:00:00Z',
    updatedAt: '2026-12-01T10:00:00Z',
  };
  const child = {
    ...root,
    id: 'res-child',
    code: 'PISTA-A',
    name: 'Pista A',
    parentId: 'res-root',
    hierarchyPath: 'r_root.r_child',
    depth: 1,
  };
  const grandChild = {
    ...root,
    id: 'res-grand',
    code: 'CARRIL-1',
    name: 'Carril 1',
    parentId: 'res-child',
    hierarchyPath: 'r_root.r_child.r_grand',
    depth: 2,
  };

  try {
    const tree = B.resourceHierarchy.buildHierarchyTree([grandChild, child, root]);
    assert.equal(tree.length, 1);
    assert.equal(tree[0]?.resource.code, 'PAB-01');
    assert.equal(tree[0]?.children[0]?.children[0]?.resource.code, 'CARRIL-1');

    await assert.rejects(
      () => B.resourceHierarchy.reassignParent('tok-con', 'res-root', 'res-child', [root, child, grandChild], 3),
      (err: unknown) => err instanceof BackOfficeException && err.code === 500303
    );

    await assert.rejects(
      () => B.resourceHierarchy.reassignParent('tok-con', 'res-child', 'res-grand', [root, child, grandChild], 2),
      (err: unknown) => err instanceof BackOfficeException && err.code === 500303
    );

    const extraParent = { ...root, id: 'res-lvl2', code: 'ALA-2', depth: 2 };
    await assert.rejects(
      () => B.resourceHierarchy.reassignParent('tok-con', 'res-child', 'res-lvl2', [root, child, grandChild, extraParent], 2),
      (err: unknown) => err instanceof BackOfficeException && err.code === 500302
    );
  } finally {
    XF.terminate();
  }
});

test('PRU-01 [TT-063]: ForcedBlockBusiness previsualiza conflictos (D-44) y solo ejecuta forcedConfirmation=true tras confirmación', async () => {
  const calls: Array<{ url: string; body: Record<string, unknown> }> = [];
  XF.init({
    baseUrl: 'https://org-alfa.resourcehub.app',
    fetchFn: async (url, init) => {
      const parsedUrl = String(url);
      const parsedBody = JSON.parse(String(init?.body ?? '{}')) as Record<string, unknown>;
      calls.push({ url: parsedUrl, body: parsedBody });
      if (parsedUrl.endsWith('/blocks/preview')) {
        return new Response(
          JSON.stringify({
            code: 0,
            requestId: 'req-preview',
            timestamp: '2026-12-04T10:00:00.000Z',
            description: 'OK',
            data: {
              resourceId: 'res-pista',
              startAt: '2026-12-12T14:00:00Z',
              endAt: '2026-12-12T15:00:00Z',
              conflictingCount: 1,
              conflictingReservations: [
                {
                  reservationId: 'resv-1',
                  holderId: 'user-1',
                  status: 'CONFIRMED',
                  resourceId: 'res-pista',
                  startAt: '2026-12-12T14:00:00Z',
                  endAt: '2026-12-12T15:00:00Z',
                  requestedUnits: 1,
                },
              ],
              requiresForceConfirmation: true,
            },
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      return new Response(
        JSON.stringify({
          code: 0,
          requestId: 'req-force',
          timestamp: '2026-12-04T10:00:05.000Z',
          description: 'OK',
          data: {
            block: {
              id: 'blk-forced-1',
              resourceId: 'res-pista',
              blockOrigin: 'MANUAL',
              startAt: '2026-12-12T14:00:00Z',
              endAt: '2026-12-12T15:00:00Z',
              forcedConfirmation: true,
              active: true,
              createdByUserId: 'admin-1',
              createdAt: '2026-12-04T10:00:05.000Z',
            },
            cancelledReservationsCount: 1,
            cancelledReservationIds: ['resv-1'],
            notifiedHolderIds: ['user-1'],
            notificationsEmitted: 1,
          },
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );
    },
  });

  try {
    const preview = await B.forcedBlocks.previewConflicts('tok-con', 'res-pista', {
      startAt: '2026-12-12T14:00:00Z',
      endAt: '2026-12-12T15:00:00Z',
    });
    assert.equal(preview.conflictingCount, 1);
    assert.equal(preview.requiresForceConfirmation, true);
    assert.equal(calls.length, 1);

    const forced = await B.forcedBlocks.confirmForcedBlock('tok-con', 'res-pista', {
      origin: 'MANUAL',
      startAt: '2026-12-12T14:00:00Z',
      endAt: '2026-12-12T15:00:00Z',
      forcedConfirmation: true,
      reason: 'Avería eléctrica',
    });
    assert.equal(forced.cancelledReservationsCount, 1);
    assert.equal(forced.block.forcedConfirmation, true);
    assert.equal(calls.length, 2);
    assert.equal(calls[1]?.body.forcedConfirmation, true);
  } finally {
    XF.terminate();
  }
});


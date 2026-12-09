import http from 'node:http';
import fs from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import crypto from 'node:crypto';

const currentDir = path.dirname(fileURLToPath(import.meta.url));
const frontendRoot = path.resolve(currentDir, '../..');
const webClienteDist = path.join(frontendRoot, 'apps/web-cliente/dist');
const backOfficeDist = path.join(frontendRoot, 'apps/backoffice/dist');

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
};

function createTenantStore(slug, orgId, label) {
  const adminId = `${orgId.slice(0, 24)}000000000001`;
  const mgId = `${orgId.slice(0, 24)}000000000002`;
  const proId = `${orgId.slice(0, 24)}000000000003`;
  const userId = `${orgId.slice(0, 24)}000000000004`;

  const spaceTypeId = `${orgId.slice(0, 24)}100000000001`;
  const personTypeId = `${orgId.slice(0, 24)}100000000002`;
  const equipTypeId = `${orgId.slice(0, 24)}100000000003`;

  const resSpaceId = `${orgId.slice(0, 24)}200000000001`;
  const resPersonId = `${orgId.slice(0, 24)}200000000002`;
  const resEquipId = `${orgId.slice(0, 24)}200000000003`;
  const resCoworkId = `${orgId.slice(0, 24)}200000000004`;

  const users = [
    {
      id: adminId,
      role: 'AD',
      status: 'ACTIVE',
      email: `admin@${slug}.es`,
      fullName: `Admin ${label}`,
      password: 'Password123!',
      createdAt: '2026-12-01T10:00:00Z',
      updatedAt: '2026-12-01T10:00:00Z',
    },
    {
      id: mgId,
      role: 'MG',
      status: 'ACTIVE',
      email: `mg@${slug}.es`,
      fullName: `Gestor ${label}`,
      password: 'Password123!',
      createdAt: '2026-12-01T10:00:00Z',
      updatedAt: '2026-12-01T10:00:00Z',
    },
    {
      id: proId,
      role: 'EM',
      status: 'ACTIVE',
      linkedPersonResourceId: resPersonId,
      email: `pro@${slug}.es`,
      fullName: `Profesional ${label}`,
      password: 'Password123!',
      createdAt: '2026-12-01T10:00:00Z',
      updatedAt: '2026-12-01T10:00:00Z',
    },
    {
      id: userId,
      role: 'US',
      status: 'ACTIVE',
      email: `cliente@${slug}.es`,
      fullName: `Cliente ${label}`,
      password: 'Password123!',
      createdAt: '2026-12-01T10:00:00Z',
      updatedAt: '2026-12-01T10:00:00Z',
    },
  ];

  const resourceTypes = [
    {
      id: spaceTypeId,
      code: 'SPACE-MAIN',
      name: `Salas ${label}`,
      nature: 'SPACE',
      active: true,
      createdAt: '2026-12-01T10:00:00Z',
      updatedAt: '2026-12-01T10:00:00Z',
    },
    {
      id: personTypeId,
      code: 'PERSON-PRO',
      name: `Especialistas ${label}`,
      nature: 'PERSON',
      active: true,
      createdAt: '2026-12-01T10:00:00Z',
      updatedAt: '2026-12-01T10:00:00Z',
    },
    {
      id: equipTypeId,
      code: 'EQUIP-KIT',
      name: `Equipos ${label}`,
      nature: 'EQUIPMENT',
      active: true,
      createdAt: '2026-12-01T10:00:00Z',
      updatedAt: '2026-12-01T10:00:00Z',
    },
  ];

  const resources = [
    {
      id: resSpaceId,
      resourceTypeId: spaceTypeId,
      code: `SALA-${slug.toUpperCase()}`,
      name: `Sala Principal ${label}`,
      description: `Sala exclusiva de ${label}`,
      status: 'AVAILABLE',
      capacity: 1,
      requiresApproval: false,
      allowProfessionalApproval: false,
      rootId: resSpaceId,
      hierarchyPath: resSpaceId.replace(/-/g, ''),
      depth: 0,
      createdAt: '2026-12-01T10:00:00Z',
      updatedAt: '2026-12-01T10:00:00Z',
    },
    {
      id: resPersonId,
      resourceTypeId: personTypeId,
      code: `PRO-${slug.toUpperCase()}`,
      name: `Dra. ${label}`,
      description: `Agenda profesional de ${label}`,
      status: 'AVAILABLE',
      capacity: 1,
      requiresApproval: false,
      allowProfessionalApproval: false,
      rootId: resPersonId,
      hierarchyPath: resPersonId.replace(/-/g, ''),
      depth: 0,
      linkedUserId: proId,
      createdAt: '2026-12-01T10:00:00Z',
      updatedAt: '2026-12-01T10:00:00Z',
    },
    {
      id: resEquipId,
      resourceTypeId: equipTypeId,
      code: `KIT-${slug.toUpperCase()}`,
      name: `Proyector 4K ${label}`,
      description: `Equipo auxiliar de ${label}`,
      status: 'AVAILABLE',
      capacity: 1,
      requiresApproval: false,
      allowProfessionalApproval: false,
      rootId: resEquipId,
      hierarchyPath: resEquipId.replace(/-/g, ''),
      depth: 0,
      createdAt: '2026-12-01T10:00:00Z',
      updatedAt: '2026-12-01T10:00:00Z',
    },
    {
      id: resCoworkId,
      resourceTypeId: spaceTypeId,
      code: `COWORK-${slug.toUpperCase()}`,
      name: `Sala Coworking ${label}`,
      description: `Espacio compartido multi-plaza (${label})`,
      status: 'AVAILABLE',
      capacity: 5,
      requiresApproval: false,
      allowProfessionalApproval: false,
      rootId: resCoworkId,
      hierarchyPath: resCoworkId.replace(/-/g, ''),
      depth: 0,
      createdAt: '2026-12-01T10:00:00Z',
      updatedAt: '2026-12-01T10:00:00Z',
    },
  ];

  const seedResId = `${orgId.slice(0, 24)}300000000001`;
  const reservations = [
    {
      id: seedResId,
      requesterId: userId,
      holderId: userId,
      originScope: 'AMB_01_CLIENT',
      status: 'CONFIRMED',
      totalAmountMinor: 0,
      currencyCode: 'EUR',
      paymentStatus: 'NONE',
      attendanceStatus: 'PENDING',
      version: 1,
      createdAt: '2026-12-01T10:30:00Z',
      updatedAt: '2026-12-01T10:30:00Z',
      lines: [
        {
          id: crypto.randomUUID(),
          reservationId: seedResId,
          lineNumber: 1,
          resourceId: resPersonId,
          resourceRootId: resPersonId,
          startAt: '2026-12-10T10:00:00Z',
          endAt: '2026-12-10T11:00:00Z',
          requestedUnits: 1,
          exclusive: true,
          status: 'ACTIVE',
          lineAmountMinor: 0,
          currencyCode: 'EUR',
        },
      ],
    },
  ];

  const reservationHistory = new Map([
    [
      seedResId,
      [
        {
          id: crypto.randomUUID(),
          reservationId: seedResId,
          changeType: 'CREATED',
          newStatus: 'CONFIRMED',
          actorType: 'USER',
          requesterId: userId,
          holderId: userId,
          operationalScope: 'AMB_01_CLIENT',
          snapshotAfterJson: JSON.stringify({ status: 'CONFIRMED' }),
          correlationId: 'seed-req',
          occurredAt: '2026-12-01T10:30:00Z',
        },
      ],
    ],
  ]);

  const blocks = [];
  const auditLogs = [
    {
      id: crypto.randomUUID(),
      correlationId: 'seed-audit-001',
      operationCode: 'RESERVATION_CREATE',
      targetEntityType: 'RESERVATION',
      targetEntityId: seedResId,
      actorType: 'USER',
      requesterId: userId,
      requesterSummary: { userId, displayName: `Cliente ${label}`, anonymized: false },
      holderId: userId,
      holderSummary: { userId, displayName: `Cliente ${label}`, anonymized: false },
      actorRole: 'US',
      operationalScope: 'AMB_01_CLIENT',
      outcome: 'ACCEPTED',
      detailsJson: JSON.stringify({ orgSlug: slug }),
      occurredAt: '2026-12-01T10:30:00Z',
    },
  ];

  const settings = {
    singletonKey: true,
    organizationId: orgId,
    timeZoneId: 'Europe/Madrid',
    defaultCurrencyCode: 'EUR',
    maxResourceDepth: 3,
    seriesMaxHorizonDays: 90,
    seriesMaxOccurrences: 20,
    waitlistMaxEntries: 10,
    waitlistOfferWindowMinutes: 30,
    approvalExpirationWindowHours: 24,
    attendanceAutoCompleteWindowHours: 12,
    allowStandardUserSpaceBooking: true,
    updatedAt: '2026-12-01T10:00:00Z',
  };

  return {
    slug,
    orgId,
    label,
    users,
    resourceTypes,
    resources,
    reservations,
    reservationHistory,
    blocks,
    auditLogs,
    settings,
    tokens: new Map(),
  };
}

const stores = {
  'org-alfa': createTenantStore('org-alfa', '11111111-1111-1111-1111-', 'Organización Alfa'),
  'org-beta': createTenantStore('org-beta', '22222222-2222-2222-2222-', 'Organización Beta'),
};

const STEP_CODES = [
  'CREATE_TENANT_DB',
  'REGISTER_ORGANIZATION_CATALOG',
  'RUN_TENANT_MIGRATIONS',
  'CREATE_INITIAL_ADMIN',
  'SEED_ORG_SETTINGS',
  'FINALIZE_ACTIVE',
];

function buildSteps(orgId, failedStepIndex = -1) {
  return STEP_CODES.map((stepCode, index) => {
    const order = index + 1;
    if (failedStepIndex >= 0 && index === failedStepIndex) {
      return {
        id: crypto.randomUUID(),
        organizationId: orgId,
        stepOrder: order,
        stepCode,
        status: 'FAILED',
        attemptCount: 1,
        lastErrorDetail: 'Timeout transitorio conectando al schema tenant',
        startedAt: '2026-12-02T10:00:00Z',
      };
    }
    if (failedStepIndex >= 0 && index > failedStepIndex) {
      return {
        id: crypto.randomUUID(),
        organizationId: orgId,
        stepOrder: order,
        stepCode,
        status: 'PENDING',
        attemptCount: 0,
      };
    }
    return {
      id: crypto.randomUUID(),
      organizationId: orgId,
      stepOrder: order,
      stepCode,
      status: 'COMPLETED',
      attemptCount: 1,
      startedAt: '2026-12-01T10:00:00Z',
      completedAt: '2026-12-01T10:00:05Z',
    };
  });
}

const platformStore = {
  admin: {
    id: '00000000-0000-0000-0000-000000000099',
    email: 'pa@resourcehub.app',
    password: 'Platform2026!',
  },
  tokens: new Map(),
  organizations: [
    {
      id: stores['org-alfa'].orgId + '000000000001',
      slug: 'org-alfa',
      name: 'Organización Alfa',
      status: 'ACTIVE',
      initialTimeZoneId: 'Europe/Madrid',
      dbHost: 'postgres-tenant',
      dbPort: 5432,
      dbName: 'rh_tenant_alfa',
      currentSchemaVersion: 'V10',
      createdAt: '2026-12-01T10:00:00Z',
      updatedAt: '2026-12-01T10:00:00Z',
    },
    {
      id: stores['org-beta'].orgId + '000000000001',
      slug: 'org-beta',
      name: 'Organización Beta',
      status: 'ACTIVE',
      initialTimeZoneId: 'America/Mexico_City',
      dbHost: 'postgres-tenant',
      dbPort: 5432,
      dbName: 'rh_tenant_beta',
      currentSchemaVersion: 'V10',
      createdAt: '2026-12-01T10:00:00Z',
      updatedAt: '2026-12-01T10:00:00Z',
    },
  ],
  stepsByOrgId: new Map(),
  auditLogs: [
    {
      id: crypto.randomUUID(),
      correlationId: 'seed-plat-001',
      platformAdminId: '00000000-0000-0000-0000-000000000099',
      targetOrganizationId: stores['org-alfa'].orgId + '000000000001',
      operationCode: 'ORGANIZATION_PROVISION',
      outcome: 'ACCEPTED',
      detailsJson: JSON.stringify({ slug: 'org-alfa' }),
      occurredAt: '2026-12-01T10:00:05Z',
    },
  ],
};

for (const org of platformStore.organizations) {
  platformStore.stepsByOrgId.set(org.id, buildSteps(org.id, -1));
}

function isPlatformRequest(req) {
  const hostHeader = String(req.headers['x-resourcehub-tenant-host'] ?? req.headers.host ?? '').toLowerCase();
  return hostHeader.startsWith('platform.');
}

function resolveTenant(req) {
  const hostHeader = String(req.headers['x-resourcehub-tenant-host'] ?? req.headers.host ?? '');
  if (hostHeader.includes('org-beta')) return stores['org-beta'];
  return stores['org-alfa'];
}

function writeJson(res, status, requestId, bodyObj) {
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'X-Request-Id': requestId,
  });
  res.end(JSON.stringify(bodyObj));
}

function ok(res, requestId, data, status = 200) {
  const payload = {
    code: 0,
    requestId,
    timestamp: new Date().toISOString(),
    description: 'OK',
  };
  if (data !== undefined) payload.data = data;
  writeJson(res, status, requestId, payload);
}

function ko(res, status, code, requestId, errors) {
  writeJson(res, status, requestId, {
    code,
    requestId,
    timestamp: new Date().toISOString(),
    errors,
  });
}

async function readBody(req) {
  const chunks = [];
  for await (const chunk of req) chunks.push(chunk);
  if (chunks.length === 0) return {};
  return JSON.parse(Buffer.concat(chunks).toString('utf8'));
}

function getAuthSession(req, store) {
  const auth = String(req.headers.authorization ?? '');
  if (!auth.startsWith('Bearer ')) return null;
  const token = auth.slice('Bearer '.length).trim();
  return store.tokens.get(token) ?? null;
}

async function handleApi(req, res, url) {
  const rawReqId = String(req.headers['x-request-id'] ?? '');
  const requestId = /^[A-Za-z0-9._-]{1,128}$/.test(rawReqId) ? rawReqId : crypto.randomUUID();
  const method = req.method ?? 'GET';
  const pathname = url.pathname;
  if (method === 'GET' && url.searchParams.has('page')) {
    const pageNum = Number(url.searchParams.get('page'));
    if (!Number.isInteger(pageNum) || pageNum < 1) {
      return ko(res, 400, 100001, requestId, [{ field: 'page', message: 'El parámetro page debe ser >= 1' }]);
    }
  }

  const isPlatformHostReq = isPlatformRequest(req);
  const isPlatformPath =
    pathname === '/api/v1/auth/login' ||
    pathname.startsWith('/api/v1/organizations') ||
    pathname === '/api/v1/audit-logs';

  if (isPlatformHostReq && !isPlatformPath) {
    return ko(res, 404, 300001, requestId, [
      { message: 'El dominio de plataforma no expone rutas operacionales de tenant (DTD-001)' },
    ]);
  }
  if (!isPlatformHostReq && isPlatformPath) {
    return ko(res, 404, 300001, requestId, [
      { message: 'Los endpoints de plataforma están aislados en platform.* (DTD-001)' },
    ]);
  }

  if (isPlatformHostReq) {
    if (pathname === '/api/v1/auth/login' && method === 'POST') {
      const body = await readBody(req);
      if (body.email !== platformStore.admin.email || body.password !== platformStore.admin.password) {
        return ko(res, 401, 200002, requestId, [{ message: 'Credenciales de plataforma no válidas' }]);
      }
      const token = `platform-pa-${crypto.randomUUID()}`;
      platformStore.tokens.set(token, {
        token,
        adminId: platformStore.admin.id,
        actorType: 'PLATFORM_ADMIN',
        actorRole: 'PA',
        operationalScope: 'PLATFORM',
      });
      return ok(res, requestId, {
        tokenType: 'Bearer',
        accessToken: token,
        expiresAt: '2026-12-03T00:00:00Z',
        adminId: platformStore.admin.id,
        actorType: 'PLATFORM_ADMIN',
        actorRole: 'PA',
        operationalScope: 'PLATFORM',
      });
    }

    const authHeader = String(req.headers.authorization ?? '');
    const platformToken = authHeader.startsWith('Bearer ') ? authHeader.slice('Bearer '.length).trim() : '';
    const platformSession = platformStore.tokens.get(platformToken);
    if (!platformSession) {
      return ko(res, 401, 200001, requestId, [{ message: 'Autenticación requerida de plataforma' }]);
    }

    if (pathname === '/api/v1/organizations' && method === 'GET') {
      return ok(res, requestId, {
        items: platformStore.organizations,
        page: 1,
        size: 50,
        totalItems: platformStore.organizations.length,
        totalPages: 1,
      });
    }

    if (pathname === '/api/v1/organizations' && method === 'POST') {
      const body = await readBody(req);
      const duplicate = platformStore.organizations.some((o) => o.slug === body.slug);
      if (duplicate) {
        return ko(res, 409, 400101, requestId, [{ field: 'slug', message: 'Slug de organización ya registrado' }]);
      }
      const orgId = crypto.randomUUID();
      const shouldFailStep = String(body.slug ?? '').includes('retry');
      const status = shouldFailStep ? 'PROVISIONING' : 'ACTIVE';
      const now = new Date().toISOString();
      const org = {
        id: orgId,
        slug: body.slug,
        name: body.name,
        status,
        initialTimeZoneId: body.initialTimeZoneId,
        dbHost: 'postgres-tenant',
        dbPort: 5432,
        dbName: `rh_tenant_${String(body.slug).replace(/-/g, '_')}`,
        currentSchemaVersion: shouldFailStep ? 'V7' : 'V10',
        createdAt: now,
        updatedAt: now,
      };
      const steps = buildSteps(orgId, shouldFailStep ? 2 : -1);
      platformStore.organizations.unshift(org);
      platformStore.stepsByOrgId.set(orgId, steps);
      platformStore.auditLogs.unshift({
        id: crypto.randomUUID(),
        correlationId: requestId,
        platformAdminId: platformSession.adminId,
        targetOrganizationId: orgId,
        operationCode: 'ORGANIZATION_PROVISION',
        outcome: shouldFailStep ? 'REJECTED' : 'ACCEPTED',
        detailsJson: JSON.stringify({ slug: org.slug, status }),
        occurredAt: now,
      });
      return ok(res, requestId, { organization: org, steps }, 201);
    }

    const detailMatch = pathname.match(/^\/api\/v1\/organizations\/([^/]+)$/);
    if (detailMatch && method === 'GET') {
      const orgId = decodeURIComponent(detailMatch[1]);
      const org = platformStore.organizations.find((o) => o.id === orgId);
      if (!org) return ko(res, 404, 300001, requestId, [{ message: 'Organización no encontrada' }]);
      return ok(res, requestId, { organization: org, steps: platformStore.stepsByOrgId.get(orgId) ?? [] });
    }

    const resumeMatch = pathname.match(/^\/api\/v1\/organizations\/([^/]+)\/resume-provisioning$/);
    if (resumeMatch && method === 'POST') {
      const orgId = decodeURIComponent(resumeMatch[1]);
      const org = platformStore.organizations.find((o) => o.id === orgId);
      if (!org) return ko(res, 404, 300001, requestId, [{ message: 'Organización no encontrada' }]);
      const now = new Date().toISOString();
      const updatedSteps = (platformStore.stepsByOrgId.get(orgId) ?? []).map((step) => ({
        ...step,
        status: 'COMPLETED',
        attemptCount: step.status === 'COMPLETED' ? step.attemptCount : step.attemptCount + 1,
        lastErrorDetail: undefined,
        startedAt: step.startedAt ?? now,
        completedAt: step.completedAt ?? now,
      }));
      platformStore.stepsByOrgId.set(orgId, updatedSteps);
      org.status = 'ACTIVE';
      org.currentSchemaVersion = 'V10';
      org.updatedAt = now;
      platformStore.auditLogs.unshift({
        id: crypto.randomUUID(),
        correlationId: requestId,
        platformAdminId: platformSession.adminId,
        targetOrganizationId: orgId,
        operationCode: 'ORGANIZATION_PROVISION_RESUME',
        outcome: 'ACCEPTED',
        detailsJson: JSON.stringify({ slug: org.slug }),
        occurredAt: now,
      });
      return ok(res, requestId, { organization: org, steps: updatedSteps });
    }

    const lifecycleMatch = pathname.match(/^\/api\/v1\/organizations\/([^/]+)\/(suspend|reactivate|archive)$/);
    if (lifecycleMatch && method === 'POST') {
      const orgId = decodeURIComponent(lifecycleMatch[1]);
      const action = lifecycleMatch[2];
      const org = platformStore.organizations.find((o) => o.id === orgId);
      if (!org) return ko(res, 404, 300001, requestId, [{ message: 'Organización no encontrada' }]);
      const now = new Date().toISOString();
      if (action === 'suspend') org.status = 'SUSPENDED';
      else if (action === 'reactivate') org.status = 'ACTIVE';
      else {
        org.status = 'ARCHIVED';
        org.archivedAt = now;
      }
      org.updatedAt = now;
      platformStore.auditLogs.unshift({
        id: crypto.randomUUID(),
        correlationId: requestId,
        platformAdminId: platformSession.adminId,
        targetOrganizationId: orgId,
        operationCode: `ORGANIZATION_${action.toUpperCase()}`,
        outcome: 'ACCEPTED',
        detailsJson: JSON.stringify({ slug: org.slug, status: org.status }),
        occurredAt: now,
      });
      return ok(res, requestId, org);
    }

    if (pathname === '/api/v1/audit-logs' && method === 'GET') {
      return ok(res, requestId, {
        items: platformStore.auditLogs,
        page: 1,
        size: 50,
        totalItems: platformStore.auditLogs.length,
        totalPages: 1,
      });
    }

    return ko(res, 404, 300001, requestId, [{ message: 'Endpoint de plataforma no encontrado' }]);
  }

  const store = resolveTenant(req);

  if (pathname === '/api/v1/app/auth/login' && method === 'POST') {
    const body = await readBody(req);
    const user = store.users.find((u) => u.email === body.email && u.password === body.password);
    if (!user) return ko(res, 401, 200002, requestId, [{ message: 'Credenciales no válidas' }]);
    const token = `${store.slug}-app-${crypto.randomUUID()}`;
    const sess = { token, userId: user.id, role: user.role, scope: 'AMB_01_CLIENT', orgId: store.orgId };
    store.tokens.set(token, sess);
    return ok(res, requestId, {
      tokenType: 'Bearer',
      accessToken: token,
      accessExpiresAt: '2026-12-02T00:00:00Z',
      refreshToken: `ref-${token}`,
      refreshExpiresAt: '2026-12-09T00:00:00Z',
      operationalScope: 'AMB_01_CLIENT',
      organizationId: store.orgId,
      userId: user.id,
      role: user.role,
    });
  }

  if (pathname === '/api/v1/workspace/auth/login' && method === 'POST') {
    const body = await readBody(req);
    const user = store.users.find((u) => u.email === body.email && u.password === body.password);
    if (!user) return ko(res, 401, 200002, requestId, [{ message: 'Credenciales no válidas' }]);
    if (!user.linkedPersonResourceId) return ko(res, 403, 200003, requestId, [{ message: 'Requiere vínculo PERSON activo' }]);
    const token = `${store.slug}-ws-${crypto.randomUUID()}`;
    const sess = { token, userId: user.id, role: user.role, scope: 'AMB_02_PROFESSIONAL', orgId: store.orgId, linkedPersonResourceId: user.linkedPersonResourceId };
    store.tokens.set(token, sess);
    return ok(res, requestId, {
      tokenType: 'Bearer',
      accessToken: token,
      accessExpiresAt: '2026-12-02T00:00:00Z',
      refreshToken: `ref-${token}`,
      refreshExpiresAt: '2026-12-09T00:00:00Z',
      operationalScope: 'AMB_02_PROFESSIONAL',
      organizationId: store.orgId,
      userId: user.id,
      role: user.role,
    });
  }

  if (pathname === '/api/v1/console/auth/login' && method === 'POST') {
    const body = await readBody(req);
    const user = store.users.find((u) => u.email === body.email && u.password === body.password);
    if (!user) return ko(res, 401, 200002, requestId, [{ message: 'Credenciales no válidas' }]);
    if (user.role !== 'AD' && user.role !== 'MG') return ko(res, 403, 200003, requestId, [{ message: 'Acceso exclusivo AD/MG' }]);
    const token = `${store.slug}-con-${crypto.randomUUID()}`;
    const sess = { token, userId: user.id, role: user.role, scope: 'AMB_03_MANAGEMENT', orgId: store.orgId };
    store.tokens.set(token, sess);
    return ok(res, requestId, {
      tokenType: 'Bearer',
      accessToken: token,
      accessExpiresAt: '2026-12-02T00:00:00Z',
      refreshToken: `ref-${token}`,
      refreshExpiresAt: '2026-12-09T00:00:00Z',
      operationalScope: 'AMB_03_MANAGEMENT',
      organizationId: store.orgId,
      userId: user.id,
      role: user.role,
    });
  }

  if (pathname.endsWith('/auth/logout') && method === 'POST') {
    return ok(res, requestId, undefined);
  }

  const session = getAuthSession(req, store);
  if (!session) {
    return ko(res, 401, 200001, requestId, [{ message: 'Autenticación requerida o sesión expirada' }]);
  }

  if (pathname.startsWith('/api/v1/app/') && session.scope !== 'AMB_01_CLIENT') {
    return ko(res, 403, 200003, requestId, [{ message: 'El ámbito operacional actual no tiene acceso a este recurso' }]);
  }
  if (pathname.startsWith('/api/v1/workspace/') && session.scope !== 'AMB_02_PROFESSIONAL') {
    return ko(res, 403, 200003, requestId, [{ message: 'El ámbito operacional actual no tiene acceso a este recurso' }]);
  }
  if (pathname.startsWith('/api/v1/console/') && session.scope !== 'AMB_03_MANAGEMENT') {
    return ko(res, 403, 200003, requestId, [{ message: 'El ámbito operacional actual no tiene acceso a este recurso' }]);
  }

  // AMB-01 APP ENDPOINTS
  if (pathname === '/api/v1/app/resource-types' && method === 'GET') {
    const nature = url.searchParams.get('nature');
    const filtered = nature ? store.resourceTypes.filter((t) => t.nature === nature) : store.resourceTypes;
    return ok(res, requestId, filtered);
  }
  if (pathname === '/api/v1/app/resources' && method === 'GET') {
    const available = store.resources.filter((r) => r.status === 'AVAILABLE');
    return ok(res, requestId, { items: available, page: 1, size: 50, totalItems: available.length, totalPages: 1 });
  }
  function computeRemainingCapacity(targetResource, startAt, endAt) {
    let usedUnits = 0;
    for (const r of store.reservations) {
      if (r.status !== 'CONFIRMED' && r.status !== 'PENDING') continue;
      for (const ln of r.lines) {
        if (ln.resourceId === targetResource.id && ln.startAt < endAt && ln.endAt > startAt) {
          usedUnits += ln.requestedUnits ?? 1;
        }
      }
    }
    return Math.max(0, targetResource.capacity - usedUnits);
  }

  function buildAvailabilityPayload(resource) {
    const baseWindows = [
      { startAt: '2026-12-10T11:00:00Z', endAt: '2026-12-10T12:00:00Z' },
      { startAt: '2026-12-10T15:00:00Z', endAt: '2026-12-10T16:00:00Z' },
    ];
    return {
      resourceId: resource.id,
      resourceStatus: resource.status,
      capacity: resource.capacity,
      rangeStart: url.searchParams.get('startAt'),
      rangeEnd: url.searchParams.get('endAt'),
      availableWindows: baseWindows,
      availableCapacityWindows: baseWindows.map((w) => ({
        startAt: w.startAt,
        endAt: w.endAt,
        remainingCapacity: computeRemainingCapacity(resource, w.startAt, w.endAt),
      })),
    };
  }

  if (/^\/api\/v1\/app\/resources\/[^/]+\/availability$/.test(pathname) && method === 'GET') {
    const resourceId = pathname.split('/')[5];
    const resource = store.resources.find((r) => r.id === resourceId);
    if (!resource) return ko(res, 404, 300001, requestId, [{ message: 'Recurso no encontrado' }]);
    return ok(res, requestId, buildAvailabilityPayload(resource));
  }
  if (pathname === '/api/v1/app/reservations' && method === 'GET') {
    const own = store.reservations.filter((r) => r.holderId === session.userId);
    return ok(res, requestId, { items: own, page: 1, size: 20, totalItems: own.length, totalPages: 1 });
  }
  if (pathname === '/api/v1/app/reservations' && method === 'POST') {
    const body = await readBody(req);
    const lines = body.lines ?? [];
    for (let i = 0; i < lines.length; i++) {
      const ln = lines[i];
      if (ln.startAt && ln.startAt.includes('23:00:00')) {
        return ko(res, 400, 100001, requestId, [{ field: `lines[${i}].startAt`, message: 'Horario fuera de apertura configurado' }]);
      }
      const reqUnits = ln.requestedUnits ?? 1;
      if (!Number.isInteger(reqUnits) || reqUnits < 1) {
        return ko(res, 400, 100001, requestId, [{ field: `lines[${i}].requestedUnits`, message: 'Plazas solicitadas inválidas' }]);
      }
    }
    for (let i = 0; i < lines.length; i++) {
      const ln = lines[i];
      const resource = store.resources.find((r) => r.id === ln.resourceId);
      const reqUnits = ln.requestedUnits ?? 1;
      if (resource) {
        const remaining = computeRemainingCapacity(resource, ln.startAt, ln.endAt);
        if (reqUnits > remaining) {
          if (resource.capacity > 1) {
            return ko(res, 409, 400502, requestId, [{ field: `lines[${i}].requestedUnits`, message: 'No quedan suficientes plazas disponibles para esa franja' }]);
          }
          return ko(res, 409, 400501, requestId, [{ message: 'La franja seleccionada ya está ocupada' }]);
        }
      }
    }
    const id = crypto.randomUUID();
    const created = {
      id,
      requesterId: session.userId,
      holderId: session.userId,
      originScope: 'AMB_01_CLIENT',
      status: 'CONFIRMED',
      totalAmountMinor: 0,
      currencyCode: 'EUR',
      paymentStatus: 'NONE',
      attendanceStatus: 'PENDING',
      version: 1,
      createdAt: new Date().toISOString(),
      updatedAt: new Date().toISOString(),
      lines: lines.map((ln, idx) => ({
        id: crypto.randomUUID(),
        reservationId: id,
        lineNumber: idx + 1,
        resourceId: ln.resourceId,
        resourceRootId: ln.resourceId,
        startAt: ln.startAt,
        endAt: ln.endAt,
        requestedUnits: ln.requestedUnits ?? 1,
        exclusive: true,
        status: 'ACTIVE',
        lineAmountMinor: 0,
        currencyCode: 'EUR',
      })),
    };
    store.reservations.unshift(created);
    store.reservationHistory.set(id, [
      {
        id: crypto.randomUUID(),
        reservationId: id,
        changeType: 'CREATED',
        newStatus: 'CONFIRMED',
        actorType: 'USER',
        requesterId: session.userId,
        holderId: session.userId,
        operationalScope: 'AMB_01_CLIENT',
        snapshotAfterJson: JSON.stringify(created),
        correlationId: requestId,
        occurredAt: new Date().toISOString(),
      },
    ]);
    return ok(res, requestId, created);
  }
  if (/^\/api\/v1\/app\/reservations\/[^/]+$/.test(pathname) && method === 'PUT') {
    const id = pathname.split('/')[5];
    const body = await readBody(req);
    const existing = store.reservations.find((r) => r.id === id && r.holderId === session.userId);
    if (!existing) return ko(res, 404, 300001, requestId, [{ message: 'Recurso no encontrado' }]);
    const nextLines = (body.lines ?? []).map((ln, idx) => ({
      id: crypto.randomUUID(),
      reservationId: id,
      lineNumber: idx + 1,
      resourceId: ln.resourceId,
      resourceRootId: ln.resourceId,
      startAt: ln.startAt,
      endAt: ln.endAt,
      requestedUnits: ln.requestedUnits ?? 1,
      exclusive: true,
      status: 'ACTIVE',
      lineAmountMinor: 0,
      currencyCode: 'EUR',
    }));
    existing.lines = nextLines;
    existing.version += 1;
    existing.updatedAt = new Date().toISOString();
    store.reservationHistory.get(id)?.push({
      id: crypto.randomUUID(),
      reservationId: id,
      changeType: 'MODIFIED',
      previousStatus: 'CONFIRMED',
      newStatus: 'CONFIRMED',
      actorType: 'USER',
      requesterId: session.userId,
      holderId: session.userId,
      operationalScope: 'AMB_01_CLIENT',
      snapshotAfterJson: JSON.stringify(existing),
      correlationId: requestId,
      occurredAt: new Date().toISOString(),
    });
    return ok(res, requestId, existing);
  }
  if (/^\/api\/v1\/app\/reservations\/[^/]+\/cancel$/.test(pathname) && method === 'POST') {
    const id = pathname.split('/')[5];
    const existing = store.reservations.find((r) => r.id === id && r.holderId === session.userId);
    if (!existing) return ko(res, 404, 300001, requestId, [{ message: 'Recurso no encontrado' }]);
    existing.status = 'CANCELLED';
    existing.lines = existing.lines.map((l) => ({ ...l, status: 'RELEASED' }));
    store.reservationHistory.get(id)?.push({
      id: crypto.randomUUID(),
      reservationId: id,
      changeType: 'CANCELLED',
      previousStatus: 'CONFIRMED',
      newStatus: 'CANCELLED',
      actorType: 'USER',
      requesterId: session.userId,
      holderId: session.userId,
      operationalScope: 'AMB_01_CLIENT',
      snapshotAfterJson: JSON.stringify(existing),
      correlationId: requestId,
      occurredAt: new Date().toISOString(),
    });
    return ok(res, requestId, existing);
  }
  if (/^\/api\/v1\/app\/reservations\/[^/]+\/history$/.test(pathname) && method === 'GET') {
    const id = pathname.split('/')[5];
    const existing = store.reservations.find((r) => r.id === id && r.holderId === session.userId);
    if (!existing) return ko(res, 404, 300001, requestId, [{ message: 'Recurso no encontrado' }]);
    return ok(res, requestId, store.reservationHistory.get(id) ?? []);
  }

  // AMB-02 WORKSPACE ENDPOINTS
  if (pathname === '/api/v1/workspace/agenda' && method === 'GET') {
    const person = store.resources.find((r) => r.id === session.linkedPersonResourceId);
    const items = [];
    for (const r of store.reservations) {
      if (r.status !== 'CONFIRMED' && r.status !== 'PENDING') continue;
      for (const ln of r.lines) {
        if (ln.resourceId === session.linkedPersonResourceId && ln.status === 'ACTIVE') {
          items.push({
            reservationId: r.id,
            lineId: ln.id,
            lineNumber: ln.lineNumber,
            reservationStatus: r.status,
            attendanceStatus: r.attendanceStatus,
            holderId: r.holderId,
            requesterId: r.requesterId,
            startAt: ln.startAt,
            endAt: ln.endAt,
            requestedUnits: ln.requestedUnits,
          });
        }
      }
    }
    return ok(res, requestId, {
      personResourceId: person.id,
      resourceCode: person.code,
      resourceName: person.name,
      items,
    });
  }
  if (pathname === '/api/v1/workspace/sessions/cancel' && method === 'POST') {
    const body = await readBody(req);
    const affected = [];
    const holders = new Set();
    for (const r of store.reservations) {
      if (r.status !== 'CONFIRMED' && r.status !== 'PENDING') continue;
      const overlaps = r.lines.some(
        (ln) =>
          ln.resourceId === body.resourceId &&
          ln.startAt < body.sessionEndAt &&
          ln.endAt > body.sessionStartAt
      );
      if (overlaps) {
        r.status = 'CANCELLED';
        r.lines = r.lines.map((l) => ({ ...l, status: 'RELEASED' }));
        affected.push(r.id);
        holders.add(r.holderId);
      }
    }
    return ok(res, requestId, {
      sessionResourceId: body.resourceId,
      sessionStartAt: body.sessionStartAt,
      sessionEndAt: body.sessionEndAt,
      cancelledReservationsCount: affected.length,
      cancelledReservationIds: affected,
      affectedHolderUserIds: [...holders],
      notificationsEmitted: affected.length,
    });
  }

  // AMB-03 CONSOLE ENDPOINTS
  if (pathname === '/api/v1/console/organization/settings' && method === 'GET') {
    return ok(res, requestId, store.settings);
  }
  if (pathname === '/api/v1/console/organization/settings' && method === 'PUT') {
    if (session.role !== 'AD') {
      return ko(res, 403, 200004, requestId, [
        { message: 'Solo las personas administradoras (AD) pueden modificar parámetros globales.' },
      ]);
    }
    const body = await readBody(req);
    store.settings = {
      ...store.settings,
      timeZoneId: body.timeZoneId ?? store.settings.timeZoneId,
      defaultCurrencyCode: body.defaultCurrencyCode ?? store.settings.defaultCurrencyCode,
      maxResourceDepth: body.maxResourceDepth ?? store.settings.maxResourceDepth,
      seriesMaxHorizonDays: body.seriesMaxHorizonDays ?? store.settings.seriesMaxHorizonDays,
      seriesMaxOccurrences: body.seriesMaxOccurrences ?? store.settings.seriesMaxOccurrences,
      waitlistMaxEntries: body.waitlistMaxEntries ?? store.settings.waitlistMaxEntries,
      waitlistOfferWindowMinutes: body.waitlistOfferWindowMinutes ?? store.settings.waitlistOfferWindowMinutes,
      approvalExpirationWindowHours:
        body.approvalExpirationWindowHours ?? store.settings.approvalExpirationWindowHours,
      attendanceAutoCompleteWindowHours:
        body.attendanceAutoCompleteWindowHours ?? store.settings.attendanceAutoCompleteWindowHours,
      allowStandardUserSpaceBooking:
        typeof body.allowStandardUserSpaceBooking === 'boolean'
          ? body.allowStandardUserSpaceBooking
          : store.settings.allowStandardUserSpaceBooking,
      updatedAt: new Date().toISOString(),
    };
    store.auditLogs.unshift({
      id: crypto.randomUUID(),
      correlationId: requestId,
      operationCode: 'ORG_SETTINGS_UPDATE',
      targetEntityType: 'ORGANIZATION_SETTINGS',
      targetEntityId: store.orgId,
      actorType: 'USER',
      requesterId: session.userId,
      requesterSummary: { userId: session.userId, displayName: 'Admin', anonymized: false },
      holderId: session.userId,
      holderSummary: { userId: session.userId, displayName: 'Admin', anonymized: false },
      actorRole: session.role,
      operationalScope: 'AMB_03_MANAGEMENT',
      outcome: 'ACCEPTED',
      detailsJson: JSON.stringify({ timeZoneId: store.settings.timeZoneId }),
      occurredAt: store.settings.updatedAt,
    });
    return ok(res, requestId, store.settings);
  }
  if (pathname === '/api/v1/console/users' && method === 'GET') {
    return ok(res, requestId, { items: store.users, page: 1, size: 50, totalItems: store.users.length, totalPages: 1 });
  }
  if (pathname === '/api/v1/console/users' && method === 'POST') {
    if (session.role !== 'AD') return ko(res, 403, 200004, requestId, [{ message: 'Solo AD' }]);
    const body = await readBody(req);
    const created = {
      id: crypto.randomUUID(),
      role: body.role,
      status: 'ACTIVE',
      linkedPersonResourceId: body.linkedPersonResourceId,
      email: body.email,
      fullName: body.fullName,
      password: body.rawPassword,
      createdAt: new Date().toISOString(),
      updatedAt: new Date().toISOString(),
    };
    store.users.push(created);
    return ok(res, requestId, created);
  }
  if (/^\/api\/v1\/console\/users\/[^/]+$/.test(pathname) && method === 'PATCH') {
    if (session.role !== 'AD') return ko(res, 403, 200004, requestId, [{ message: 'Solo AD' }]);
    const userId = pathname.split('/')[5];
    const user = store.users.find((u) => u.id === userId);
    if (!user) return ko(res, 404, 300001, requestId, [{ message: 'No encontrado' }]);
    const body = await readBody(req);
    if (body.clearPersonLink) delete user.linkedPersonResourceId;
    else if (body.linkedPersonResourceId) user.linkedPersonResourceId = body.linkedPersonResourceId;
    return ok(res, requestId, user);
  }
  if (pathname === '/api/v1/console/resource-types' && method === 'GET') {
    return ok(res, requestId, store.resourceTypes);
  }
  if (pathname === '/api/v1/console/resource-types' && method === 'POST') {
    const body = await readBody(req);
    const created = {
      id: crypto.randomUUID(),
      code: body.code,
      name: body.name,
      nature: body.nature,
      active: true,
      createdAt: new Date().toISOString(),
      updatedAt: new Date().toISOString(),
    };
    store.resourceTypes.push(created);
    return ok(res, requestId, created);
  }
  if (pathname === '/api/v1/console/resources' && method === 'GET') {
    return ok(res, requestId, { items: store.resources, page: 1, size: 50, totalItems: store.resources.length, totalPages: 1 });
  }
  if (pathname === '/api/v1/console/resources' && method === 'POST') {
    const body = await readBody(req);
    const id = crypto.randomUUID();
    const label = id.replace(/-/g, '');
    let parentId;
    let rootId = id;
    let depth = 0;
    let hierarchyPath = label;
    if (body.parentId) {
      const parent = store.resources.find((r) => r.id === body.parentId);
      if (!parent) return ko(res, 404, 300001, requestId, [{ message: 'Recurso padre no encontrado' }]);
      if (parent.depth + 1 > store.settings.maxResourceDepth) {
        return ko(res, 422, 500302, requestId, [{ field: 'parentId', message: 'Supera la profundidad máxima configurada' }]);
      }
      parentId = parent.id;
      rootId = parent.rootId;
      depth = parent.depth + 1;
      hierarchyPath = `${parent.hierarchyPath}.${label}`;
    }
    const created = {
      id,
      resourceTypeId: body.resourceTypeId,
      code: body.code,
      name: body.name,
      status: 'AVAILABLE',
      capacity: body.capacity ?? 1,
      requiresApproval: false,
      allowProfessionalApproval: false,
      ...(parentId ? { parentId } : {}),
      rootId,
      hierarchyPath,
      depth,
      createdAt: new Date().toISOString(),
      updatedAt: new Date().toISOString(),
    };
    store.resources.push(created);
    return ok(res, requestId, created);
  }
  if (/^\/api\/v1\/console\/resources\/[^/]+\/status$/.test(pathname) && method === 'PATCH') {
    const resourceId = pathname.split('/')[5];
    const body = await readBody(req);
    const r = store.resources.find((it) => it.id === resourceId);
    if (!r) return ko(res, 404, 300001, requestId, [{ message: 'No encontrado' }]);
    r.status = body.status;
    return ok(res, requestId, r);
  }
  if (/^\/api\/v1\/console\/resources\/[^/]+\/hierarchy$/.test(pathname) && method === 'GET') {
    const resourceId = pathname.split('/')[5];
    const target = store.resources.find((it) => it.id === resourceId);
    if (!target) return ko(res, 404, 300001, requestId, [{ message: 'Recurso no encontrado' }]);
    const prefix = `${target.hierarchyPath}.`;
    const ancestors = store.resources
      .filter((it) => it.id !== target.id && target.hierarchyPath.startsWith(`${it.hierarchyPath}.`))
      .sort((a, b) => a.depth - b.depth);
    const descendants = store.resources
      .filter((it) => it.id !== target.id && it.hierarchyPath.startsWith(prefix))
      .sort((a, b) => a.depth - b.depth);
    return ok(res, requestId, { target, ancestors, descendants });
  }
  if (/^\/api\/v1\/console\/resources\/[^/]+$/.test(pathname) && method === 'PATCH') {
    const resourceId = pathname.split('/')[5];
    const body = await readBody(req);
    const target = store.resources.find((it) => it.id === resourceId);
    if (!target) return ko(res, 404, 300001, requestId, [{ message: 'Recurso no encontrado' }]);

    if (body.clearParent || body.parentId) {
      const descendants = store.resources.filter(
        (it) => it.id !== target.id && it.hierarchyPath.startsWith(`${target.hierarchyPath}.`)
      );
      let newRootId = target.id;
      let newDepth = 0;
      let newPath = target.id.replace(/-/g, '');
      let nextParentId;

      if (!body.clearParent && body.parentId) {
        if (body.parentId === target.id || descendants.some((d) => d.id === body.parentId)) {
          return ko(res, 422, 500303, requestId, [
            { field: 'parentId', message: 'La relación jerárquica solicitada genera un ciclo inválido.' },
          ]);
        }
        const parent = store.resources.find((it) => it.id === body.parentId);
        if (!parent) return ko(res, 404, 300001, requestId, [{ message: 'Recurso padre no encontrado' }]);
        const maxDescDepth = descendants.reduce((mx, d) => Math.max(mx, d.depth), target.depth);
        const subtreeHeight = maxDescDepth - target.depth + 1;
        if (parent.depth + subtreeHeight > store.settings.maxResourceDepth) {
          return ko(res, 422, 500302, requestId, [
            { field: 'parentId', message: 'Se ha superado la profundidad máxima de jerarquía de recursos.' },
          ]);
        }
        nextParentId = parent.id;
        newRootId = parent.rootId;
        newDepth = parent.depth + 1;
        newPath = `${parent.hierarchyPath}.${target.id.replace(/-/g, '')}`;
      }

      const oldPath = target.hierarchyPath;
      const oldDepth = target.depth;
      target.parentId = nextParentId;
      if (!nextParentId) delete target.parentId;
      target.rootId = newRootId;
      target.depth = newDepth;
      target.hierarchyPath = newPath;
      target.updatedAt = new Date().toISOString();

      for (const desc of descendants) {
        const suffix = desc.hierarchyPath.slice(oldPath.length);
        desc.rootId = newRootId;
        desc.depth = newDepth + (desc.depth - oldDepth);
        desc.hierarchyPath = `${newPath}${suffix}`;
        desc.updatedAt = new Date().toISOString();
      }
    }
    if (typeof body.capacity === 'number') target.capacity = body.capacity;
    if (body.status) target.status = body.status;
    return ok(res, requestId, target);
  }
  if (/^\/api\/v1\/console\/resources\/[^/]+\/availability$/.test(pathname) && method === 'GET') {
    const resourceId = pathname.split('/')[5];
    const resource = store.resources.find((it) => it.id === resourceId);
    if (!resource) return ko(res, 404, 300001, requestId, [{ message: 'Recurso no encontrado' }]);
    return ok(res, requestId, buildAvailabilityPayload(resource));
  }
  if (/^\/api\/v1\/console\/resources\/[^/]+\/schedules$/.test(pathname) && method === 'PUT') {
    const resourceId = pathname.split('/')[5];
    const body = await readBody(req);
    return ok(res, requestId, (body ?? []).map((entry) => ({
      id: crypto.randomUUID(),
      resourceId,
      ...entry,
      createdAt: new Date().toISOString(),
    })));
  }
  if (/^\/api\/v1\/console\/resources\/[^/]+\/exceptions$/.test(pathname) && method === 'POST') {
    const resourceId = pathname.split('/')[5];
    const body = await readBody(req);
    return ok(res, requestId, {
      id: crypto.randomUUID(),
      resourceId,
      ...body,
      createdByUserId: session.userId,
      createdAt: new Date().toISOString(),
    });
  }
  function findConflictingReservationsForBlock(resourceId, startAt, endAt) {
    const target = store.resources.find((it) => it.id === resourceId);
    const familyIds = new Set([resourceId]);
    if (target) {
      for (const candidate of store.resources) {
        if (
          candidate.hierarchyPath.startsWith(`${target.hierarchyPath}.`) ||
          target.hierarchyPath.startsWith(`${candidate.hierarchyPath}.`)
        ) {
          familyIds.add(candidate.id);
        }
      }
    }
    const items = [];
    const matchingReservations = [];
    for (const r of store.reservations) {
      if (r.status !== 'CONFIRMED' && r.status !== 'PENDING') continue;
      for (const ln of r.lines) {
        if (ln.status === 'ACTIVE' && familyIds.has(ln.resourceId) && ln.startAt < endAt && ln.endAt > startAt) {
          items.push({
            reservationId: r.id,
            holderId: r.holderId,
            status: r.status,
            resourceId: ln.resourceId,
            startAt: ln.startAt,
            endAt: ln.endAt,
            requestedUnits: ln.requestedUnits ?? 1,
          });
          if (!matchingReservations.includes(r)) {
            matchingReservations.push(r);
          }
        }
      }
    }
    return { items, matchingReservations };
  }
  if (/^\/api\/v1\/console\/resources\/[^/]+\/blocks\/preview$/.test(pathname) && method === 'POST') {
    const resourceId = pathname.split('/')[5];
    const body = await readBody(req);
    const { items } = findConflictingReservationsForBlock(resourceId, body.startAt, body.endAt);
    return ok(res, requestId, {
      resourceId,
      startAt: body.startAt,
      endAt: body.endAt,
      conflictingCount: items.length,
      conflictingReservations: items,
      requiresForceConfirmation: items.length > 0,
    });
  }
  if (/^\/api\/v1\/console\/resources\/[^/]+\/blocks$/.test(pathname) && method === 'POST') {
    const resourceId = pathname.split('/')[5];
    const body = await readBody(req);
    const { matchingReservations } = findConflictingReservationsForBlock(resourceId, body.startAt, body.endAt);
    if (matchingReservations.length > 0 && !body.forcedConfirmation) {
      return ko(res, 409, 400401, requestId, [
        { message: 'El bloqueo manual colisiona con reservas activas existentes.' },
      ]);
    }
    const cancelledIds = [];
    const holderIds = new Set();
    if (body.forcedConfirmation) {
      for (const r of matchingReservations) {
        r.status = 'CANCELLED';
        r.lines = r.lines.map((l) => ({ ...l, status: 'RELEASED' }));
        cancelledIds.push(r.id);
        holderIds.add(r.holderId);
      }
    }
    const blk = {
      id: crypto.randomUUID(),
      resourceId,
      blockOrigin: body.origin,
      startAt: body.startAt,
      endAt: body.endAt,
      forcedConfirmation: Boolean(body.forcedConfirmation),
      reason: body.reason,
      active: true,
      createdByUserId: session.userId,
      createdAt: new Date().toISOString(),
    };
    store.blocks.push(blk);
    return ok(res, requestId, {
      block: blk,
      cancelledReservationsCount: cancelledIds.length,
      cancelledReservationIds: cancelledIds,
      notifiedHolderIds: [...holderIds],
      notificationsEmitted: cancelledIds.length,
    });
  }
  if (/^\/api\/v1\/console\/blocks\/[^/]+\/release$/.test(pathname) && method === 'POST') {
    const blockId = pathname.split('/')[5];
    const blk = store.blocks.find((b) => b.id === blockId);
    if (!blk) return ko(res, 404, 300001, requestId, [{ message: 'Bloqueo no encontrado' }]);
    blk.active = false;
    blk.releasedAt = new Date().toISOString();
    return ok(res, requestId, blk);
  }
  if (pathname === '/api/v1/console/reservations' && method === 'GET') {
    const hydrated = store.reservations.map((r) => {
      const reqUser = store.users.find((u) => u.id === r.requesterId);
      const holdUser = store.users.find((u) => u.id === r.holderId);
      return {
        reservation: r,
        requesterSummary: { userId: r.requesterId, displayName: reqUser?.fullName ?? 'Operador', anonymized: false },
        holderSummary: { userId: r.holderId, displayName: holdUser?.fullName ?? 'Titular', anonymized: false },
      };
    });
    return ok(res, requestId, { items: hydrated, page: 1, size: 50, totalItems: hydrated.length, totalPages: 1 });
  }
  if (pathname === '/api/v1/console/reservations' && method === 'POST') {
    const body = await readBody(req);
    const lines = body.lines ?? [];
    for (let i = 0; i < lines.length; i++) {
      const ln = lines[i];
      const reqUnits = ln.requestedUnits ?? 1;
      if (!Number.isInteger(reqUnits) || reqUnits < 1) {
        return ko(res, 400, 100001, requestId, [{ field: `lines[${i}].requestedUnits`, message: 'Plazas inválidas' }]);
      }
      const resource = store.resources.find((r) => r.id === ln.resourceId);
      if (resource) {
        const remaining = computeRemainingCapacity(resource, ln.startAt, ln.endAt);
        if (reqUnits > remaining) {
          return ko(res, 409, resource.capacity > 1 ? 400502 : 400501, requestId, [
            { field: `lines[${i}].requestedUnits`, message: 'No quedan suficientes plazas disponibles para esa franja.' },
          ]);
        }
      }
    }
    const id = crypto.randomUUID();
    const created = {
      id,
      requesterId: session.userId,
      holderId: body.requestedHolderId ?? session.userId,
      originScope: 'AMB_03_MANAGEMENT',
      status: 'CONFIRMED',
      totalAmountMinor: 0,
      currencyCode: 'EUR',
      paymentStatus: 'NONE',
      attendanceStatus: 'PENDING',
      version: 1,
      createdAt: new Date().toISOString(),
      updatedAt: new Date().toISOString(),
      lines: lines.map((ln, idx) => ({
        id: crypto.randomUUID(),
        reservationId: id,
        lineNumber: idx + 1,
        resourceId: ln.resourceId,
        resourceRootId: ln.resourceId,
        startAt: ln.startAt,
        endAt: ln.endAt,
        requestedUnits: ln.requestedUnits ?? 1,
        exclusive: true,
        status: 'ACTIVE',
        lineAmountMinor: 0,
        currencyCode: 'EUR',
      })),
    };
    store.reservations.unshift(created);
    const reqUser = store.users.find((u) => u.id === session.userId);
    const holdUser = store.users.find((u) => u.id === created.holderId);
    store.auditLogs.unshift({
      id: crypto.randomUUID(),
      correlationId: requestId,
      operationCode: 'ASSISTED_RESERVATION_CREATE',
      targetEntityType: 'RESERVATION',
      targetEntityId: id,
      actorType: 'USER',
      requesterId: session.userId,
      requesterSummary: { userId: session.userId, displayName: reqUser?.fullName ?? 'Operador', anonymized: false },
      holderId: created.holderId,
      holderSummary: { userId: created.holderId, displayName: holdUser?.fullName ?? 'Titular', anonymized: false },
      actorRole: session.role,
      operationalScope: 'AMB_03_MANAGEMENT',
      outcome: 'ACCEPTED',
      detailsJson: JSON.stringify({ orgSlug: store.slug }),
      occurredAt: new Date().toISOString(),
    });
    return ok(res, requestId, created);
  }
  if (/^\/api\/v1\/console\/reservations\/[^/]+\/cancel$/.test(pathname) && method === 'POST') {
    const id = pathname.split('/')[5];
    const r = store.reservations.find((it) => it.id === id);
    if (!r) return ko(res, 404, 300001, requestId, [{ message: 'No encontrada' }]);
    r.status = 'CANCELLED';
    return ok(res, requestId, r);
  }
  if (pathname === '/api/v1/console/audit-logs' && method === 'GET') {
    const opFilter = url.searchParams.get('operationCode');
    const filtered = opFilter
      ? store.auditLogs.filter((a) => a.operationCode.includes(opFilter))
      : store.auditLogs;
    return ok(res, requestId, { items: filtered, page: 1, size: 50, totalItems: filtered.length, totalPages: 1 });
  }

  return ko(res, 404, 300001, requestId, [{ message: 'Recurso no encontrado' }]);
}

async function serveStatic(distDir, reqPath, res) {
  const cleanPath = reqPath === '/' ? 'index.html' : reqPath.replace(/^\/+/, '');
  let target = path.join(distDir, cleanPath);
  try {
    const stat = await fs.stat(target);
    if (stat.isDirectory()) target = path.join(distDir, 'index.html');
  } catch {
    target = path.join(distDir, 'index.html');
  }
  const ext = path.extname(target);
  const content = await fs.readFile(target);
  res.writeHead(200, { 'Content-Type': MIME_TYPES[ext] ?? 'application/octet-stream' });
  res.end(content);
}

function createSpaServer(distDir) {
  return http.createServer(async (req, res) => {
    const url = new URL(req.url ?? '/', 'http://localhost');
    if (url.pathname === '/healthz') {
      res.writeHead(200, { 'Content-Type': 'text/plain' });
      res.end('ok');
      return;
    }
    if (url.pathname.startsWith('/api/v1/')) {
      await handleApi(req, res, url);
      return;
    }
    await serveStatic(distDir, url.pathname, res);
  });
}

const appServer = createSpaServer(webClienteDist);
const backofficeServer = createSpaServer(backOfficeDist);

backofficeServer.listen(4174, () => {
  console.log('[E2E] BackOffice (EXP-02) escuchando en http://localhost:4174');
  appServer.listen(4173, () => {
    console.log('[E2E] WebCliente (EXP-01) escuchando en http://localhost:4173');
  });
});

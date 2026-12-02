import assert from 'node:assert/strict';
import { afterEach, describe, it } from 'node:test';
import type {
  CreatePlatformOrganizationCommand,
  PlatformOrganizationDetail,
  UpdateOrganizationSettingsCommand,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../src/business/B.ts';
import { BackOfficeException } from '../src/business/structs/BackOfficeException.ts';
import { R } from '../src/repository/R.ts';
import { RemoteErrorException } from '../src/repository/structs/RemoteErrorException.ts';
import { assertPlatformEndpoint } from '../src/repository/utils/ScopeEndpointUtils.ts';

function buildValidSettingsCommand(): UpdateOrganizationSettingsCommand {
  return {
    timeZoneId: 'America/Mexico_City',
    defaultCurrencyCode: 'MXN',
    maxResourceDepth: 4,
    seriesMaxHorizonDays: 90,
    seriesMaxOccurrences: 25,
    waitlistMaxEntries: 15,
    waitlistOfferWindowMinutes: 30,
    approvalExpirationWindowHours: 24,
    attendanceAutoCompleteWindowHours: 12,
    allowStandardUserSpaceBooking: true,
  };
}

function buildValidOrgCommand(): CreatePlatformOrganizationCommand {
  return {
    slug: 'org-gamma',
    name: 'Organización Gamma',
    initialTimeZoneId: 'America/Bogota',
    initialAdminAddress: 'admin@gamma.test',
    initialAdminDisplayName: 'Admin Gamma',
    initialAdminSecret: 'GammaPass!2026',
  };
}

describe('TT-050 & TT-051: Platform Web Console & AMB-03 Organization Settings', () => {
  afterEach(() => {
    B.terminate();
    R.terminate();
  });

  it('assertPlatformEndpoint blocks tenant/workspace/console/app endpoints and allows platform paths', () => {
    assert.doesNotThrow(() => assertPlatformEndpoint('/api/v1/auth/login'));
    assert.doesNotThrow(() => assertPlatformEndpoint('/api/v1/organizations?page=1&size=20'));
    assert.doesNotThrow(() => assertPlatformEndpoint('/api/v1/audit-logs?page=1&size=30'));

    for (const forbidden of [
      '/api/v1/workspace/agenda',
      '/api/v1/console/organization/settings',
      '/api/v1/app/catalog',
    ]) {
      assert.throws(
        () => assertPlatformEndpoint(forbidden),
        (err: unknown) => err instanceof RemoteErrorException && err.code === 200003
      );
    }
  });

  it('PlatformAdminBusiness detects exclusively platform.* hosts', () => {
    assert.equal(B.platformAdmin.isPlatformHost('platform.localhost'), true);
    assert.equal(B.platformAdmin.isPlatformHost('platform.resourcehub.app'), true);
    assert.equal(B.platformAdmin.isPlatformHost('org-alfa.localhost'), false);
    assert.equal(B.platformAdmin.isPlatformHost('org-alfa.resourcehub.app'), false);
    assert.equal(B.platformAdmin.isPlatformHost('localhost'), false);
  });

  it('PlatformAdminBusiness blocks login on non-platform hosts and enforces PA + PLATFORM scope', async () => {
    await assert.rejects(
      () => B.platformAdmin.login('pa@resourcehub.app', 'Secret123!', 'org-alfa.localhost'),
      (err: unknown) => err instanceof BackOfficeException && err.code === 200003
    );

    R.init({
      baseUrl: 'http://platform.localhost:8080',
      fetchFn: async () =>
        new Response(
          JSON.stringify({
            code: 0,
            requestId: 'req-non-pa',
            timestamp: '2026-12-02T10:00:00Z',
            description: 'OK',
            data: {
              tokenType: 'Bearer',
              accessToken: 'tok-tenant',
              expiresAt: '2026-12-02T12:00:00Z',
              adminId: 'usr-1',
              actorType: 'USER',
              actorRole: 'AD',
              operationalScope: 'ORGANIZATION_ADMIN',
            },
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        ),
    });

    await assert.rejects(
      () => B.platformAdmin.login('pa@resourcehub.app', 'Secret123!', 'platform.localhost'),
      (err: unknown) => err instanceof BackOfficeException && err.code === 200003
    );
    assert.equal(B.platformAdmin.getSession(), null);

    R.init({
      baseUrl: 'http://platform.localhost:8080',
      fetchFn: async (input) => {
        assert.match(String(input), /\/api\/v1\/auth\/login$/);
        return new Response(
          JSON.stringify({
            code: 0,
            requestId: 'req-pa-ok',
            timestamp: '2026-12-02T10:00:00Z',
            description: 'OK',
            data: {
              tokenType: 'Bearer',
              accessToken: 'tok-pa-1',
              expiresAt: '2026-12-02T12:00:00Z',
              adminId: 'pa-1',
              actorType: 'PLATFORM_ADMIN',
              actorRole: 'PA',
              operationalScope: 'PLATFORM',
            },
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      },
    });

    const session = await B.platformAdmin.login('pa@resourcehub.app', 'Secret123!', 'platform.localhost');
    assert.equal(session.actorRole, 'PA');
    assert.equal(session.operationalScope, 'PLATFORM');
    assert.equal(B.platformAdmin.getSession()?.accessToken, 'tok-pa-1');
  });

  it('PlatformAdminBusiness validates slug on createOrganization and calls resume-provisioning', async () => {
    await assert.rejects(
      () =>
        B.platformAdmin.createOrganization('tok-pa-1', {
          ...buildValidOrgCommand(),
          slug: 'Invalid Slug!',
        }),
      (err: unknown) => err instanceof BackOfficeException && err.code === 100001
    );

    const calls: string[] = [];
    const expectedDetail: PlatformOrganizationDetail = {
      organization: {
        id: 'org-gamma-id',
        slug: 'org-gamma',
        name: 'Organización Gamma',
        status: 'ACTIVE',
        initialTimeZoneId: 'America/Bogota',
        dbHost: 'postgres-tenant',
        dbPort: 5432,
        dbName: 'rh_tenant_gamma',
        currentSchemaVersion: 'V10',
        createdAt: '2026-12-02T10:00:00Z',
        updatedAt: '2026-12-02T10:01:00Z',
      },
      steps: [],
    };

    R.init({
      baseUrl: 'http://platform.localhost:8080',
      fetchFn: async (input, init) => {
        calls.push(`${init?.method ?? 'GET'} ${String(input)}`);
        return new Response(
          JSON.stringify({
            code: 0,
            requestId: 'req-resume',
            timestamp: '2026-12-02T10:01:00Z',
            description: 'OK',
            data: expectedDetail,
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      },
    });

    const resumed = await B.platformAdmin.resumeProvisioning('tok-pa-1', 'org-gamma-id');
    assert.equal(resumed.organization.status, 'ACTIVE');
    assert.equal(calls.length, 1);
    assert.match(calls[0]!, /^POST .*\/api\/v1\/organizations\/org-gamma-id\/resume-provisioning$/);
  });

  it('OrganizationSettingsBusiness enforces ACT-AD only write (ACT-MG -> 200004) and validates bounds', async () => {
    let remoteCalled = false;
    R.init({
      baseUrl: 'http://org-alfa.localhost:8080',
      fetchFn: async (input, init) => {
        remoteCalled = true;
        return new Response(
          JSON.stringify({
            code: 0,
            requestId: 'req-settings',
            timestamp: '2026-12-02T10:00:00Z',
            description: 'OK',
            data: {
              singletonKey: true,
              organizationId: 'org-alfa-id',
              ...JSON.parse(String(init?.body ?? '{}')),
              updatedAt: '2026-12-02T10:02:00Z',
            },
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      },
    });

    await assert.rejects(
      () => B.organizationSettings.saveSettings('tok-mg', 'MG', buildValidSettingsCommand()),
      (err: unknown) => err instanceof BackOfficeException && err.code === 200004
    );
    assert.equal(remoteCalled, false);

    await assert.rejects(
      () =>
        B.organizationSettings.saveSettings('tok-ad', 'AD', {
          ...buildValidSettingsCommand(),
          maxResourceDepth: 0,
        }),
      (err: unknown) => err instanceof BackOfficeException && err.code === 100001
    );
    assert.equal(remoteCalled, false);

    const updated = await B.organizationSettings.saveSettings(
      'tok-ad',
      'AD',
      buildValidSettingsCommand()
    );
    assert.equal(remoteCalled, true);
    assert.equal(updated.timeZoneId, 'America/Mexico_City');
    assert.equal(updated.allowStandardUserSpaceBooking, true);
  });
});

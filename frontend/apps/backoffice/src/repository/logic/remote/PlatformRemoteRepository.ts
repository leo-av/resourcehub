import type {
  CreatePlatformOrganizationCommand,
  PageResponse,
  PlatformAuditEntry,
  PlatformAuthTokenBundle,
  PlatformLoginCommand,
  PlatformOrganization,
  PlatformOrganizationDetail,
} from '@resourcehub/shared-ui-contracts';
import { RestRemoteRepository } from '../../base/RestRemoteRepository.ts';
import type { BackOfficeRemoteConfig } from '../../structs/BackOfficeRemoteConfig.ts';
import { assertPlatformEndpoint } from '../../utils/ScopeEndpointUtils.ts';

export class PlatformRemoteRepository extends RestRemoteRepository {
  constructor(config: BackOfficeRemoteConfig = {}) {
    super(config);
  }

  private async runPlatform<T>(
    method: 'GET' | 'POST' | 'PUT' | 'PATCH',
    path: string,
    body?: unknown,
    token?: string
  ): Promise<T> {
    assertPlatformEndpoint(path);
    const res = await this.execute<T>(method, path, body, token ? { token } : undefined);
    return res.data;
  }

  login(command: PlatformLoginCommand): Promise<PlatformAuthTokenBundle> {
    return this.runPlatform<PlatformAuthTokenBundle>('POST', '/api/v1/auth/login', command);
  }

  listOrganizations(token: string, page = 1, size = 20): Promise<PageResponse<PlatformOrganization>> {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    return this.runPlatform<PageResponse<PlatformOrganization>>(
      'GET',
      `/api/v1/organizations?${params.toString()}`,
      undefined,
      token
    );
  }

  getOrganization(token: string, orgId: string): Promise<PlatformOrganizationDetail> {
    return this.runPlatform<PlatformOrganizationDetail>(
      'GET',
      `/api/v1/organizations/${encodeURIComponent(orgId)}`,
      undefined,
      token
    );
  }

  createOrganization(
    token: string,
    command: CreatePlatformOrganizationCommand
  ): Promise<PlatformOrganizationDetail> {
    return this.runPlatform<PlatformOrganizationDetail>('POST', '/api/v1/organizations', command, token);
  }

  resumeProvisioning(token: string, orgId: string): Promise<PlatformOrganizationDetail> {
    return this.runPlatform<PlatformOrganizationDetail>(
      'POST',
      `/api/v1/organizations/${encodeURIComponent(orgId)}/resume-provisioning`,
      undefined,
      token
    );
  }

  suspendOrganization(token: string, orgId: string): Promise<PlatformOrganization> {
    return this.runPlatform<PlatformOrganization>(
      'POST',
      `/api/v1/organizations/${encodeURIComponent(orgId)}/suspend`,
      undefined,
      token
    );
  }

  reactivateOrganization(token: string, orgId: string): Promise<PlatformOrganization> {
    return this.runPlatform<PlatformOrganization>(
      'POST',
      `/api/v1/organizations/${encodeURIComponent(orgId)}/reactivate`,
      undefined,
      token
    );
  }

  archiveOrganization(token: string, orgId: string): Promise<PlatformOrganization> {
    return this.runPlatform<PlatformOrganization>(
      'POST',
      `/api/v1/organizations/${encodeURIComponent(orgId)}/archive`,
      undefined,
      token
    );
  }

  listAuditLogs(token: string, page = 1, size = 30): Promise<PageResponse<PlatformAuditEntry>> {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    return this.runPlatform<PageResponse<PlatformAuditEntry>>(
      'GET',
      `/api/v1/audit-logs?${params.toString()}`,
      undefined,
      token
    );
  }
}

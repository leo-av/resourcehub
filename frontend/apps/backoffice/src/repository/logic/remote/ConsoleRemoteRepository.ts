import type {
  AuditLogEntry,
  AuthTokenBundle,
  BackOfficeReservation,
  BlockConflictPreview,
  CalendarException,
  CatalogResource,
  CreateCalendarExceptionCommand,
  CreateConsoleUserCommand,
  CreateReservationCommand,
  CreateResourceCommand,
  CreateResourceTypeCommand,
  CreateTemporalBlockCommand,
  EffectiveAvailability,
  ForcedManualBlockResult,
  LocalAuthCommand,
  LogoutCommand,
  ModifyReservationCommand,
  OrganizationSettings,
  PageResponse,
  PatchConsoleUserCommand,
  PatchResourceCommand,
  PatchResourceStatusCommand,
  PreviewTemporalBlockCommand,
  RecurringScheduleSlot,
  RefreshTokenCommand,
  Reservation,
  ResourceHierarchyFamily,
  ResourceNature,
  ResourceType,
  TemporalBlock,
  UpdateOrganizationSettingsCommand,
  UserManagement,
  UserProfile,
  WeeklyScheduleEntry,
} from '@resourcehub/shared-ui-contracts';
import { RestRemoteRepository } from '../../base/RestRemoteRepository.ts';
import type { BackOfficeRemoteConfig } from '../../structs/BackOfficeRemoteConfig.ts';
import { assertScopePrefix } from '../../utils/ScopeEndpointUtils.ts';

export class ConsoleRemoteRepository extends RestRemoteRepository {
  constructor(config: BackOfficeRemoteConfig = {}) {
    super(config);
  }

  private async runConsole<T>(
    method: 'GET' | 'POST' | 'PUT' | 'PATCH',
    path: string,
    body?: unknown,
    token?: string
  ): Promise<T> {
    assertScopePrefix(path, '/api/v1/console/');
    const res = await this.execute<T>(method, path, body, token ? { token } : undefined);
    return res.data;
  }

  login(command: LocalAuthCommand): Promise<AuthTokenBundle> {
    return this.runConsole<AuthTokenBundle>('POST', '/api/v1/console/auth/login', command);
  }

  refresh(command: RefreshTokenCommand): Promise<AuthTokenBundle> {
    return this.runConsole<AuthTokenBundle>('POST', '/api/v1/console/auth/refresh', command);
  }

  logout(token: string, command: LogoutCommand): Promise<void> {
    return this.runConsole<void>('POST', '/api/v1/console/auth/logout', command, token);
  }

  getMe(token: string): Promise<UserProfile> {
    return this.runConsole<UserProfile>('GET', '/api/v1/console/auth/me', undefined, token);
  }

  listUsers(token: string, page = 1, size = 30): Promise<PageResponse<UserManagement>> {
    return this.runConsole<PageResponse<UserManagement>>(
      'GET',
      `/api/v1/console/users?page=${page}&size=${size}`,
      undefined,
      token
    );
  }

  createUser(token: string, command: CreateConsoleUserCommand): Promise<UserManagement> {
    return this.runConsole<UserManagement>('POST', '/api/v1/console/users', command, token);
  }

  patchUser(
    token: string,
    userId: string,
    command: PatchConsoleUserCommand
  ): Promise<UserManagement> {
    return this.runConsole<UserManagement>(
      'PATCH',
      `/api/v1/console/users/${encodeURIComponent(userId)}`,
      command,
      token
    );
  }

  listResourceTypes(token: string, nature?: ResourceNature): Promise<ResourceType[]> {
    const query = nature ? `?nature=${encodeURIComponent(nature)}` : '';
    return this.runConsole<ResourceType[]>(
      'GET',
      `/api/v1/console/resource-types${query}`,
      undefined,
      token
    );
  }

  createResourceType(token: string, command: CreateResourceTypeCommand): Promise<ResourceType> {
    return this.runConsole<ResourceType>(
      'POST',
      '/api/v1/console/resource-types',
      command,
      token
    );
  }

  listResources(token: string, page = 1, size = 50): Promise<PageResponse<CatalogResource>> {
    return this.runConsole<PageResponse<CatalogResource>>(
      'GET',
      `/api/v1/console/resources?page=${page}&size=${size}`,
      undefined,
      token
    );
  }

  createResource(token: string, command: CreateResourceCommand): Promise<CatalogResource> {
    return this.runConsole<CatalogResource>('POST', '/api/v1/console/resources', command, token);
  }

  patchResourceStatus(
    token: string,
    resourceId: string,
    command: PatchResourceStatusCommand
  ): Promise<CatalogResource> {
    return this.runConsole<CatalogResource>(
      'PATCH',
      `/api/v1/console/resources/${encodeURIComponent(resourceId)}/status`,
      command,
      token
    );
  }

  patchResource(
    token: string,
    resourceId: string,
    command: PatchResourceCommand
  ): Promise<CatalogResource> {
    return this.runConsole<CatalogResource>(
      'PATCH',
      `/api/v1/console/resources/${encodeURIComponent(resourceId)}`,
      command,
      token
    );
  }

  getHierarchyFamily(token: string, resourceId: string): Promise<ResourceHierarchyFamily> {
    return this.runConsole<ResourceHierarchyFamily>(
      'GET',
      `/api/v1/console/resources/${encodeURIComponent(resourceId)}/hierarchy`,
      undefined,
      token
    );
  }

  getAvailability(
    token: string,
    resourceId: string,
    startAt: string,
    endAt: string
  ): Promise<EffectiveAvailability> {
    const params = new URLSearchParams({ startAt, endAt });
    return this.runConsole<EffectiveAvailability>(
      'GET',
      `/api/v1/console/resources/${encodeURIComponent(resourceId)}/availability?${params.toString()}`,
      undefined,
      token
    );
  }

  listWeeklySchedules(token: string, resourceId: string): Promise<RecurringScheduleSlot[]> {
    return this.runConsole<RecurringScheduleSlot[]>(
      'GET',
      `/api/v1/console/resources/${encodeURIComponent(resourceId)}/schedules`,
      undefined,
      token
    );
  }

  replaceWeeklySchedules(
    token: string,
    resourceId: string,
    entries: WeeklyScheduleEntry[]
  ): Promise<RecurringScheduleSlot[]> {
    return this.runConsole<RecurringScheduleSlot[]>(
      'PUT',
      `/api/v1/console/resources/${encodeURIComponent(resourceId)}/schedules`,
      entries,
      token
    );
  }

  listExceptions(token: string, resourceId: string): Promise<CalendarException[]> {
    return this.runConsole<CalendarException[]>(
      'GET',
      `/api/v1/console/resources/${encodeURIComponent(resourceId)}/exceptions`,
      undefined,
      token
    );
  }

  createException(
    token: string,
    resourceId: string,
    command: CreateCalendarExceptionCommand
  ): Promise<CalendarException> {
    return this.runSafeCreateException(token, resourceId, command);
  }

  private runSafeCreateException(
    token: string,
    resourceId: string,
    command: CreateCalendarExceptionCommand
  ): Promise<CalendarException> {
    return this.runConsole<CalendarException>(
      'POST',
      `/api/v1/console/resources/${encodeURIComponent(resourceId)}/exceptions`,
      command,
      token
    );
  }

  previewBlockConflicts(
    token: string,
    resourceId: string,
    command: PreviewTemporalBlockCommand
  ): Promise<BlockConflictPreview> {
    return this.runConsole<BlockConflictPreview>(
      'POST',
      `/api/v1/console/resources/${encodeURIComponent(resourceId)}/blocks/preview`,
      command,
      token
    );
  }

  async createForcedBlock(
    token: string,
    resourceId: string,
    command: CreateTemporalBlockCommand
  ): Promise<ForcedManualBlockResult> {
    const payload = await this.runConsole<ForcedManualBlockResult | TemporalBlock>(
      'POST',
      `/api/v1/console/resources/${encodeURIComponent(resourceId)}/blocks`,
      command,
      token
    );
    if ('block' in payload && payload.block) {
      return payload;
    }
    return {
      block: payload as TemporalBlock,
      cancelledReservationsCount: 0,
      cancelledReservationIds: [],
      notifiedHolderIds: [],
      notificationsEmitted: 0,
    };
  }

  async createBlock(
    token: string,
    resourceId: string,
    command: CreateTemporalBlockCommand
  ): Promise<TemporalBlock> {
    const result = await this.createForcedBlock(token, resourceId, command);
    return result.block;
  }

  releaseBlock(token: string, blockId: string): Promise<TemporalBlock> {
    return this.runConsole<TemporalBlock>(
      'POST',
      `/api/v1/console/blocks/${encodeURIComponent(blockId)}/release`,
      undefined,
      token
    );
  }

  listReservations(
    token: string,
    holderUserId?: string,
    page = 1,
    size = 30
  ): Promise<PageResponse<BackOfficeReservation>> {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    if (holderUserId) params.set('holderUserId', holderUserId);
    return this.runConsole<PageResponse<BackOfficeReservation>>(
      'GET',
      `/api/v1/console/reservations?${params.toString()}`,
      undefined,
      token
    );
  }

  createAssistedReservation(
    token: string,
    command: CreateReservationCommand
  ): Promise<Reservation> {
    return this.runConsole<Reservation>('POST', '/api/v1/console/reservations', command, token);
  }

  modifyReservation(
    token: string,
    reservationId: string,
    command: ModifyReservationCommand
  ): Promise<Reservation> {
    return this.runConsole<Reservation>(
      'PUT',
      `/api/v1/console/reservations/${encodeURIComponent(reservationId)}`,
      command,
      token
    );
  }

  cancelReservation(token: string, reservationId: string): Promise<Reservation> {
    return this.runConsole<Reservation>(
      'POST',
      `/api/v1/console/reservations/${encodeURIComponent(reservationId)}/cancel`,
      undefined,
      token
    );
  }

  listAuditLogs(
    token: string,
    operationCode?: string,
    page = 1,
    size = 30
  ): Promise<PageResponse<AuditLogEntry>> {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    if (operationCode) params.set('operationCode', operationCode);
    return this.runConsole<PageResponse<AuditLogEntry>>(
      'GET',
      `/api/v1/console/audit-logs?${params.toString()}`,
      undefined,
      token
    );
  }

  getOrganizationSettings(token: string): Promise<OrganizationSettings> {
    return this.runConsole<OrganizationSettings>(
      'GET',
      '/api/v1/console/organization/settings',
      undefined,
      token
    );
  }

  updateOrganizationSettings(
    token: string,
    command: UpdateOrganizationSettingsCommand
  ): Promise<OrganizationSettings> {
    return this.runConsole<OrganizationSettings>(
      'PUT',
      '/api/v1/console/organization/settings',
      command,
      token
    );
  }
}

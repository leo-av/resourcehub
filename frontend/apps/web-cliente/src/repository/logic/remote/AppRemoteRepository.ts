import type {
  AuthTokenBundle,
  CatalogResource,
  CreateReservationCommand,
  EffectiveAvailability,
  LocalAuthCommand,
  LogoutCommand,
  ModifyReservationCommand,
  PageResponse,
  RefreshTokenCommand,
  Reservation,
  ReservationHistoryEntry,
  ResourceNature,
  ResourceType,
  UserProfile,
} from '@resourcehub/shared-ui-contracts';
import { RestRemoteRepository } from '../../base/RestRemoteRepository.ts';
import type { AppRemoteConfig } from '../../structs/AppRemoteConfig.ts';

export class AppRemoteRepository extends RestRemoteRepository {
  constructor(config: AppRemoteConfig = {}) {
    super(config);
  }

  async login(command: LocalAuthCommand): Promise<AuthTokenBundle> {
    const res = await this.execute<AuthTokenBundle>('POST', '/api/v1/app/auth/login', command);
    return res.data;
  }

  async refresh(command: RefreshTokenCommand): Promise<AuthTokenBundle> {
    const res = await this.execute<AuthTokenBundle>('POST', '/api/v1/app/auth/refresh', command);
    return res.data;
  }

  async logout(token: string, command: LogoutCommand): Promise<void> {
    await this.execute<void>('POST', '/api/v1/app/auth/logout', command, { token });
  }

  async getMe(token: string): Promise<UserProfile> {
    const res = await this.execute<UserProfile>('GET', '/api/v1/app/auth/me', undefined, { token });
    return res.data;
  }

  async listResourceTypes(token: string, nature?: ResourceNature): Promise<ResourceType[]> {
    const query = nature ? `?nature=${encodeURIComponent(nature)}` : '';
    const res = await this.execute<ResourceType[]>(
      'GET',
      `/api/v1/app/resource-types${query}`,
      undefined,
      { token }
    );
    return res.data;
  }

  async listResources(token: string, page = 1, size = 20): Promise<PageResponse<CatalogResource>> {
    const res = await this.execute<PageResponse<CatalogResource>>(
      'GET',
      `/api/v1/app/resources?page=${page}&size=${size}`,
      undefined,
      { token }
    );
    return res.data;
  }

  async getAvailability(
    token: string,
    resourceId: string,
    startAt: string,
    endAt: string
  ): Promise<EffectiveAvailability> {
    const params = new URLSearchParams({ startAt, endAt });
    const res = await this.execute<EffectiveAvailability>(
      'GET',
      `/api/v1/app/resources/${encodeURIComponent(resourceId)}/availability?${params.toString()}`,
      undefined,
      { token }
    );
    return res.data;
  }

  async createReservation(token: string, command: CreateReservationCommand): Promise<Reservation> {
    const res = await this.execute<Reservation>('POST', '/api/v1/app/reservations', command, {
      token,
    });
    return res.data;
  }

  async listOwnReservations(
    token: string,
    page = 1,
    size = 20
  ): Promise<PageResponse<Reservation>> {
    const res = await this.execute<PageResponse<Reservation>>(
      'GET',
      `/api/v1/app/reservations?page=${page}&size=${size}`,
      undefined,
      { token }
    );
    return res.data;
  }

  async modifyReservation(
    token: string,
    reservationId: string,
    command: ModifyReservationCommand
  ): Promise<Reservation> {
    const res = await this.execute<Reservation>(
      'PUT',
      `/api/v1/app/reservations/${encodeURIComponent(reservationId)}`,
      command,
      { token }
    );
    return res.data;
  }

  async cancelReservation(token: string, reservationId: string): Promise<Reservation> {
    const res = await this.execute<Reservation>(
      'POST',
      `/api/v1/app/reservations/${encodeURIComponent(reservationId)}/cancel`,
      undefined,
      { token }
    );
    return res.data;
  }

  async getReservationHistory(
    token: string,
    reservationId: string
  ): Promise<ReservationHistoryEntry[]> {
    const res = await this.execute<ReservationHistoryEntry[]>(
      'GET',
      `/api/v1/app/reservations/${encodeURIComponent(reservationId)}/history`,
      undefined,
      { token }
    );
    return res.data;
  }
}

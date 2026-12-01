import type {
  AuthTokenBundle,
  CancelProfessionalSessionCommand,
  CreateTemporalBlockCommand,
  LocalAuthCommand,
  LogoutCommand,
  ProfessionalAgenda,
  ProfessionalSessionCancelResult,
  RefreshTokenCommand,
  TemporalBlock,
  UserProfile,
} from '@resourcehub/shared-ui-contracts';
import { RestRemoteRepository } from '../../base/RestRemoteRepository.ts';
import type { BackOfficeRemoteConfig } from '../../structs/BackOfficeRemoteConfig.ts';
import { assertScopePrefix } from '../../utils/ScopeEndpointUtils.ts';

export class WorkspaceRemoteRepository extends RestRemoteRepository {
  constructor(config: BackOfficeRemoteConfig = {}) {
    super(config);
  }

  private async runWorkspace<T>(
    method: 'GET' | 'POST' | 'PUT' | 'PATCH',
    path: string,
    body?: unknown,
    token?: string
  ): Promise<T> {
    assertScopePrefix(path, '/api/v1/workspace/');
    const res = await this.execute<T>(method, path, body, token ? { token } : undefined);
    return res.data;
  }

  login(command: LocalAuthCommand): Promise<AuthTokenBundle> {
    return this.runWorkspace<AuthTokenBundle>('POST', '/api/v1/workspace/auth/login', command);
  }

  refresh(command: RefreshTokenCommand): Promise<AuthTokenBundle> {
    return this.runWorkspace<AuthTokenBundle>('POST', '/api/v1/workspace/auth/refresh', command);
  }

  logout(token: string, command: LogoutCommand): Promise<void> {
    return this.runWorkspace<void>('POST', '/api/v1/workspace/auth/logout', command, token);
  }

  getMe(token: string): Promise<UserProfile> {
    return this.runWorkspace<UserProfile>('GET', '/api/v1/workspace/auth/me', undefined, token);
  }

  getAgenda(token: string, from?: string, to?: string): Promise<ProfessionalAgenda> {
    const params = new URLSearchParams();
    if (from) params.set('from', from);
    if (to) params.set('to', to);
    const qs = params.toString();
    return this.runWorkspace<ProfessionalAgenda>(
      'GET',
      `/api/v1/workspace/agenda${qs ? `?${qs}` : ''}`,
      undefined,
      token
    );
  }

  cancelSession(
    token: string,
    command: CancelProfessionalSessionCommand
  ): Promise<ProfessionalSessionCancelResult> {
    return this.runWorkspace<ProfessionalSessionCancelResult>(
      'POST',
      '/api/v1/workspace/sessions/cancel',
      command,
      token
    );
  }

  createSelfBlock(
    token: string,
    resourceId: string,
    command: CreateTemporalBlockCommand
  ): Promise<TemporalBlock> {
    return this.runWorkspace<TemporalBlock>(
      'POST',
      `/api/v1/workspace/resources/${encodeURIComponent(resourceId)}/blocks`,
      command,
      token
    );
  }
}

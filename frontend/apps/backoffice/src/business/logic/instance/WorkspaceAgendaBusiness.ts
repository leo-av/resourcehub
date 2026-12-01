import type {
  CancelProfessionalSessionCommand,
  LocalAuthCommand,
  ProfessionalAgenda,
  ProfessionalSessionCancelResult,
  UserProfile,
} from '@resourcehub/shared-ui-contracts';
import { R } from '../../../repository/R.ts';
import { ScopeBusinessBase } from '../../base/ScopeBusinessBase.ts';
import { BackOfficeException } from '../../structs/BackOfficeException.ts';
import type { BackOfficeSession } from '../../structs/BackOfficeSession.ts';
import { isValidIsoInterval } from '../../utils/RoleGuardUtils.ts';
import { SessionStorageBusiness } from '../device/SessionStorageBusiness.ts';

export class WorkspaceAgendaBusiness extends ScopeBusinessBase {
  private readonly storage: SessionStorageBusiness;

  constructor(storage: SessionStorageBusiness) {
    super();
    this.storage = storage;
  }

  async loginWorkspace(command: LocalAuthCommand): Promise<BackOfficeSession> {
    if (!command.email.trim() || !command.password.trim()) {
      throw new BackOfficeException(100001, 'local-ws-auth', [
        { field: 'email', message: 'Introduce correo y contraseña válidos.' },
      ]);
    }
    return this.runSafe(async () => {
      const bundle = await R.workspace().login(command);
      if (bundle.operationalScope !== 'AMB_02_PROFESSIONAL') {
        this.storage.clearWorkspace();
        throw new BackOfficeException(200003, 'scope-guard-ws', [
          { message: 'La sesión no corresponde al ámbito profesional (AMB-02).' },
        ]);
      }
      const session: BackOfficeSession = {
        accessToken: bundle.accessToken,
        refreshToken: bundle.refreshToken,
        organizationId: bundle.organizationId,
        userId: bundle.userId,
        role: bundle.role,
        operationalScope: bundle.operationalScope,
      };
      this.storage.saveWorkspace(session);
      return session;
    });
  }

  async getMe(token: string): Promise<UserProfile> {
    return this.runSafe(() => R.workspace().getMe(token));
  }

  async getAgenda(token: string, from?: string, to?: string): Promise<ProfessionalAgenda> {
    return this.runSafe(() => R.workspace().getAgenda(token, from, to));
  }

  async cancelSession(
    token: string,
    command: CancelProfessionalSessionCommand
  ): Promise<ProfessionalSessionCancelResult> {
    if (!command.resourceId.trim()) {
      throw new BackOfficeException(100001, 'local-ws-cancel', [
        { field: 'resourceId', message: 'El recurso de la sesión es obligatorio.' },
      ]);
    }
    if (!isValidIsoInterval(command.sessionStartAt, command.sessionEndAt)) {
      throw new BackOfficeException(500401, 'local-ws-cancel', [
        { field: 'sessionStartAt', message: 'El intervalo temporal no es válido.' },
      ]);
    }
    return this.runSafe(() => R.workspace().cancelSession(token, command));
  }

  async logout(): Promise<void> {
    const current = this.storage.readWorkspace();
    this.storage.clearWorkspace();
    if (!current) return;
    await this.runSafe(() =>
      R.workspace().logout(current.accessToken, {
        accessToken: current.accessToken,
        refreshToken: current.refreshToken,
      })
    );
  }

  getCurrentSession(): BackOfficeSession | null {
    return this.storage.readWorkspace();
  }
}

import type { LocalAuthCommand, UserProfile, UserRole } from '@resourcehub/shared-ui-contracts';
import { R } from '../../../repository/R.ts';
import { ScopeBusinessBase } from '../../base/ScopeBusinessBase.ts';
import { BackOfficeException } from '../../structs/BackOfficeException.ts';
import type { BackOfficeSession } from '../../structs/BackOfficeSession.ts';
import { canMutateUsers } from '../../utils/RoleGuardUtils.ts';
import { SessionStorageBusiness } from '../device/SessionStorageBusiness.ts';

export class ConsoleAuthBusiness extends ScopeBusinessBase {
  private readonly storage: SessionStorageBusiness;

  constructor(storage: SessionStorageBusiness) {
    super();
    this.storage = storage;
  }

  async loginConsole(command: LocalAuthCommand): Promise<BackOfficeSession> {
    if (!command.email.trim() || !command.password.trim()) {
      throw new BackOfficeException(100001, 'local-console-auth', [
        { field: 'email', message: 'Introduce correo y contraseña válidos.' },
      ]);
    }
    return this.runSafe(async () => {
      const bundle = await R.console().login(command);
      if (bundle.operationalScope !== 'AMB_03_MANAGEMENT') {
        this.storage.clearConsole();
        throw new BackOfficeException(200003, 'scope-guard-console', [
          { message: 'La sesión no corresponde a la Consola de Gestión (AMB-03).' },
        ]);
      }
      if (bundle.role !== 'AD' && bundle.role !== 'MG') {
        this.storage.clearConsole();
        throw new BackOfficeException(200004, 'role-guard-console', [
          { message: 'No tienes permisos para acceder a la Consola de Gestión.' },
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
      this.storage.saveConsole(session);
      return session;
    });
  }

  async getMe(token: string): Promise<UserProfile> {
    return this.runSafe(() => R.console().getMe(token));
  }

  canMutateUsers(role: UserRole): boolean {
    return canMutateUsers(role);
  }

  async logout(): Promise<void> {
    const current = this.storage.readConsole();
    this.storage.clearConsole();
    if (!current) return;
    await this.runSafe(() =>
      R.console().logout(current.accessToken, {
        accessToken: current.accessToken,
        refreshToken: current.refreshToken,
      })
    );
  }

  getCurrentSession(): BackOfficeSession | null {
    return this.storage.readConsole();
  }
}

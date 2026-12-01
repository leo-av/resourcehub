import { resolveMessage, type LocalAuthCommand, type UserProfile } from '@resourcehub/shared-ui-contracts';
import { R } from '../../../repository/R.ts';
import { StateBusiness } from '../../base/StateBusiness.ts';
import { AppClientException } from '../../structs/AppClientException.ts';
import type { AppSession } from '../../structs/AppSession.ts';
import { SessionStorageBusiness } from '../device/SessionStorageBusiness.ts';

export class AppAuthBusiness extends StateBusiness {
  private readonly storage: SessionStorageBusiness;

  constructor(storage: SessionStorageBusiness) {
    super();
    this.storage = storage;
  }

  async login(command: LocalAuthCommand): Promise<AppSession> {
    if (!command.email.trim() || !command.password.trim()) {
      throw new AppClientException(100001, 'local-validation', [
        { field: 'email', message: 'Introduce correo y contraseña válidos.' },
      ]);
    }

    return this.runSafe(async () => {
      const bundle = await R.app().login(command);
      if (bundle.operationalScope !== 'AMB_01_CLIENT') {
        this.storage.clear();
        throw new AppClientException(200003, 'scope-guard', [
          { message: resolveMessage('app.auth.scopeMismatch') },
        ]);
      }
      const session: AppSession = {
        accessToken: bundle.accessToken,
        refreshToken: bundle.refreshToken,
        organizationId: bundle.organizationId,
        userId: bundle.userId,
        role: bundle.role,
        operationalScope: bundle.operationalScope,
      };
      this.storage.save(session);
      return session;
    });
  }

  async refreshSession(): Promise<AppSession> {
    const current = this.storage.read();
    if (!current) {
      throw new AppClientException(200001, 'no-session', [
        { message: 'Autenticación requerida o sesión expirada.' },
      ]);
    }
    return this.runSafe(async () => {
      const bundle = await R.app().refresh({
        organizationId: current.organizationId,
        refreshToken: current.refreshToken,
      });
      if (bundle.operationalScope !== 'AMB_01_CLIENT') {
        this.storage.clear();
        throw new AppClientException(200003, 'scope-guard', [
          { message: resolveMessage('app.auth.scopeMismatch') },
        ]);
      }
      const next: AppSession = {
        accessToken: bundle.accessToken,
        refreshToken: bundle.refreshToken,
        organizationId: bundle.organizationId,
        userId: bundle.userId,
        role: bundle.role,
        operationalScope: bundle.operationalScope,
      };
      this.storage.save(next);
      return next;
    });
  }

  async getMe(): Promise<UserProfile> {
    const current = this.storage.read();
    if (!current) {
      throw new AppClientException(200001, 'no-session', [
        { message: 'Autenticación requerida o sesión expirada.' },
      ]);
    }
    return this.runSafe(async () => {
      const profile = await R.app().getMe(current.accessToken);
      if (profile.operationalScope !== 'AMB_01_CLIENT') {
        this.storage.clear();
        throw new AppClientException(200003, 'scope-guard', [
          { message: resolveMessage('app.auth.scopeMismatch') },
        ]);
      }
      return profile;
    });
  }

  async logout(): Promise<void> {
    const current = this.storage.read();
    this.storage.clear();
    if (!current) {
      return;
    }
    await this.runSafe(async () => {
      await R.app().logout(current.accessToken, {
        accessToken: current.accessToken,
        refreshToken: current.refreshToken,
      });
    });
  }

  getCurrentSession(): AppSession | null {
    return this.storage.read();
  }
}

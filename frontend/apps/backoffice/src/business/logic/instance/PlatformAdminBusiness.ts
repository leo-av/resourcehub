import type {
  CreatePlatformOrganizationCommand,
  ErrorDetail,
  PageResponse,
  PlatformAuditEntry,
  PlatformOrganization,
  PlatformOrganizationDetail,
} from '@resourcehub/shared-ui-contracts';
import { R } from '../../../repository/R.ts';
import { ScopeBusinessBase } from '../../base/ScopeBusinessBase.ts';
import { BackOfficeException } from '../../structs/BackOfficeException.ts';
import type { PlatformSession } from '../../structs/PlatformSession.ts';
import type { SessionStorageBusiness } from '../device/SessionStorageBusiness.ts';

const SLUG_REGEX = /^[a-z0-9-]+$/;

export class PlatformAdminBusiness extends ScopeBusinessBase {
  private readonly storage: SessionStorageBusiness;

  constructor(storage: SessionStorageBusiness) {
    super();
    this.storage = storage;
  }

  isPlatformHost(hostname: string): boolean {
    const normalized = hostname.trim().split(':')[0]?.toLowerCase() ?? '';
    return (
      normalized === 'platform.localhost' ||
      normalized === 'platform.resourcehub.app' ||
      normalized.startsWith('platform.')
    );
  }

  getSession(): PlatformSession | null {
    return this.storage.readPlatform();
  }

  async login(email: string, password: string, hostname: string): Promise<PlatformSession> {
    if (!this.isPlatformHost(hostname)) {
      throw new BackOfficeException(200003, 'platform-host-guard', [
        {
          message:
            'El plano de plataforma solo es accesible desde el dominio exclusivo de plataforma (DTD-001).',
        },
      ]);
    }
    const cleanEmail = email.trim();
    if (!cleanEmail || !password) {
      throw new BackOfficeException(100001, 'validation', [
        { field: 'email', message: 'Debes indicar correo y contraseña de plataforma.' },
      ]);
    }

    const bundle = await this.runSafe(() => R.platform().login({ email: cleanEmail, password }));
    if (
      bundle.actorType !== 'PLATFORM_ADMIN' ||
      bundle.operationalScope !== 'PLATFORM' ||
      bundle.actorRole !== 'PA'
    ) {
      throw new BackOfficeException(200003, 'platform-scope-guard', [
        {
          message:
            'La sesión autenticada no corresponde al ámbito PLATFORM (ACT-PA).',
        },
      ]);
    }

    const session: PlatformSession = {
      accessToken: bundle.accessToken,
      expiresAt: bundle.expiresAt,
      adminId: bundle.adminId,
      actorRole: 'PA',
      operationalScope: 'PLATFORM',
    };
    this.storage.savePlatform(session);
    return session;
  }

  logout(): void {
    this.storage.clearPlatform();
  }

  async listOrganizations(
    token: string,
    page = 1,
    size = 20
  ): Promise<PageResponse<PlatformOrganization>> {
    return this.runSafe(() => R.platform().listOrganizations(token, page, size));
  }

  async getOrganization(token: string, orgId: string): Promise<PlatformOrganizationDetail> {
    return this.runSafe(() => R.platform().getOrganization(token, orgId));
  }

  async createOrganization(
    token: string,
    command: CreatePlatformOrganizationCommand
  ): Promise<PlatformOrganizationDetail> {
    const cleanSlug = command.slug.trim().toLowerCase();
    const cleanName = command.name.trim();
    const cleanTz = command.initialTimeZoneId.trim();
    const cleanAddr = command.initialAdminAddress.trim();
    const cleanDisplay = command.initialAdminDisplayName.trim();
    const errors: ErrorDetail[] = [];

    if (!cleanSlug || cleanSlug.length < 2 || cleanSlug.length > 63 || !SLUG_REGEX.test(cleanSlug)) {
      errors.push({
        field: 'slug',
        message: 'El slug debe contener solo minúsculas, números y guiones (2-63 caracteres).',
      });
    }
    if (!cleanName) {
      errors.push({ field: 'name', message: 'El nombre de la organización es obligatorio.' });
    }
    if (!cleanTz) {
      errors.push({
        field: 'initialTimeZoneId',
        message: 'La zona horaria inicial es obligatoria.',
      });
    }
    if (!cleanAddr) {
      errors.push({
        field: 'initialAdminAddress',
        message: 'El identificador/correo de la persona administradora inicial es obligatorio.',
      });
    }
    if (!cleanDisplay) {
      errors.push({
        field: 'initialAdminDisplayName',
        message: 'El nombre visible de la persona administradora inicial es obligatorio.',
      });
    }
    if (!command.initialAdminSecret || command.initialAdminSecret.length < 8) {
      errors.push({
        field: 'initialAdminSecret',
        message: 'La contraseña inicial debe tener al menos 8 caracteres.',
      });
    }

    if (errors.length > 0) {
      throw new BackOfficeException(100001, 'validation', errors);
    }

    return this.runSafe(() =>
      R.platform().createOrganization(token, {
        slug: cleanSlug,
        name: cleanName,
        initialTimeZoneId: cleanTz,
        initialAdminAddress: cleanAddr,
        initialAdminDisplayName: cleanDisplay,
        initialAdminSecret: command.initialAdminSecret,
      })
    );
  }

  async resumeProvisioning(token: string, orgId: string): Promise<PlatformOrganizationDetail> {
    return this.runSafe(() => R.platform().resumeProvisioning(token, orgId));
  }

  async suspendOrganization(token: string, orgId: string): Promise<PlatformOrganization> {
    return this.runSafe(() => R.platform().suspendOrganization(token, orgId));
  }

  async reactivateOrganization(token: string, orgId: string): Promise<PlatformOrganization> {
    return this.runSafe(() => R.platform().reactivateOrganization(token, orgId));
  }

  async archiveOrganization(token: string, orgId: string): Promise<PlatformOrganization> {
    return this.runSafe(() => R.platform().archiveOrganization(token, orgId));
  }

  async listAuditLogs(
    token: string,
    page = 1,
    size = 30
  ): Promise<PageResponse<PlatformAuditEntry>> {
    return this.runSafe(() => R.platform().listAuditLogs(token, page, size));
  }
}

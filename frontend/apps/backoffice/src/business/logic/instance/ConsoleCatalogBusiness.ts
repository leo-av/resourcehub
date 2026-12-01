import type {
  CatalogResource,
  CreateConsoleUserCommand,
  CreateResourceCommand,
  CreateResourceTypeCommand,
  PageResponse,
  PatchConsoleUserCommand,
  ResourceNature,
  ResourceStatus,
  ResourceType,
  UserManagement,
  UserRole,
} from '@resourcehub/shared-ui-contracts';
import { R } from '../../../repository/R.ts';
import { ScopeBusinessBase } from '../../base/ScopeBusinessBase.ts';
import { BackOfficeException } from '../../structs/BackOfficeException.ts';
import { assertCanMutateUsers } from '../../utils/RoleGuardUtils.ts';

export class ConsoleCatalogBusiness extends ScopeBusinessBase {
  async listUsers(token: string, page = 1, size = 30): Promise<PageResponse<UserManagement>> {
    return this.runSafe(() => R.console().listUsers(token, page, size));
  }

  async createUser(
    token: string,
    actorRole: UserRole,
    command: CreateConsoleUserCommand
  ): Promise<UserManagement> {
    assertCanMutateUsers(actorRole);
    return this.runSafe(() => R.console().createUser(token, command));
  }

  async patchUser(
    token: string,
    actorRole: UserRole,
    userId: string,
    command: PatchConsoleUserCommand
  ): Promise<UserManagement> {
    assertCanMutateUsers(actorRole);
    return this.runSafe(() => R.console().patchUser(token, userId, command));
  }

  async listResourceTypes(token: string, nature?: ResourceNature): Promise<ResourceType[]> {
    return this.runSafe(() => R.console().listResourceTypes(token, nature));
  }

  async createResourceType(
    token: string,
    command: CreateResourceTypeCommand
  ): Promise<ResourceType> {
    if (!command.code.trim() || !command.name.trim()) {
      throw new BackOfficeException(100001, 'local-rt-create', [
        { field: 'code', message: 'Código y nombre del tipo de recurso son obligatorios.' },
      ]);
    }
    return this.runSafe(() => R.console().createResourceType(token, command));
  }

  async listResources(token: string, page = 1, size = 50): Promise<PageResponse<CatalogResource>> {
    return this.runSafe(() => R.console().listResources(token, page, size));
  }

  async createResource(
    token: string,
    command: CreateResourceCommand
  ): Promise<CatalogResource> {
    if (!command.code.trim() || !command.name.trim() || command.capacity < 1) {
      throw new BackOfficeException(100001, 'local-res-create', [
        { field: 'code', message: 'Código, nombre y aforo (>= 1) son obligatorios.' },
      ]);
    }
    return this.runSafe(() => R.console().createResource(token, command));
  }

  async toggleResourceStatus(
    token: string,
    resourceId: string,
    nextStatus: ResourceStatus
  ): Promise<CatalogResource> {
    return this.runSafe(() =>
      R.console().patchResourceStatus(token, resourceId, { status: nextStatus })
    );
  }
}

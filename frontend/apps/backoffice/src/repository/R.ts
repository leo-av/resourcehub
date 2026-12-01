import { ConsoleRemoteRepository } from './logic/remote/ConsoleRemoteRepository.ts';
import { WorkspaceRemoteRepository } from './logic/remote/WorkspaceRemoteRepository.ts';
import type { BackOfficeRemoteConfig } from './structs/BackOfficeRemoteConfig.ts';

let workspaceRepo: WorkspaceRemoteRepository | null = null;
let consoleRepo: ConsoleRemoteRepository | null = null;

export const R = {
  init(config: BackOfficeRemoteConfig = {}): void {
    workspaceRepo = new WorkspaceRemoteRepository(config);
    consoleRepo = new ConsoleRemoteRepository(config);
  },

  terminate(): void {
    workspaceRepo = null;
    consoleRepo = null;
  },

  workspace(): WorkspaceRemoteRepository {
    if (!workspaceRepo) workspaceRepo = new WorkspaceRemoteRepository();
    return workspaceRepo;
  },

  console(): ConsoleRemoteRepository {
    if (!consoleRepo) consoleRepo = new ConsoleRemoteRepository();
    return consoleRepo;
  },
};

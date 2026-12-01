import { AppRemoteRepository } from './logic/remote/AppRemoteRepository.ts';
import type { AppRemoteConfig } from './structs/AppRemoteConfig.ts';

let appRemoteRepo: AppRemoteRepository | null = null;

export const R = {
  init(config: AppRemoteConfig = {}): void {
    appRemoteRepo = new AppRemoteRepository(config);
  },

  terminate(): void {
    appRemoteRepo = null;
  },

  app(): AppRemoteRepository {
    if (!appRemoteRepo) {
      appRemoteRepo = new AppRemoteRepository();
    }
    return appRemoteRepo;
  },
};

import { A } from './api/A.ts';
import { B } from './business/B.ts';
import { R } from './repository/R.ts';
import type { AppRemoteConfig } from './repository/structs/AppRemoteConfig.ts';

export const XF = {
  init(config: AppRemoteConfig = {}): void {
    R.init(config);
    B.init();
    A.init();
  },

  terminate(): void {
    A.terminate();
    B.terminate();
    R.terminate();
  },
};

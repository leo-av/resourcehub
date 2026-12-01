import { A } from './api/A.ts';
import { B } from './business/B.ts';
import { R } from './repository/R.ts';
import type { BackOfficeRemoteConfig } from './repository/structs/BackOfficeRemoteConfig.ts';

export const XF = {
  init(config: BackOfficeRemoteConfig = {}): void {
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

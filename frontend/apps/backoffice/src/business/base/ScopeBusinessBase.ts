import { toBackOfficeException } from '../utils/ErrorMessageUtils.ts';

export class ScopeBusinessBase {
  protected async runSafe<T>(operation: () => Promise<T>): Promise<T> {
    try {
      return await operation();
    } catch (err) {
      throw toBackOfficeException(err);
    }
  }
}

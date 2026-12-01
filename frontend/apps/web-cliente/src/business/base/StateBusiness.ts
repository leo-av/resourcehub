import { toAppClientException } from '../utils/ErrorMessageUtils.ts';

export class StateBusiness {
  protected async runSafe<T>(operation: () => Promise<T>): Promise<T> {
    try {
      return await operation();
    } catch (err) {
      throw toAppClientException(err);
    }
  }
}

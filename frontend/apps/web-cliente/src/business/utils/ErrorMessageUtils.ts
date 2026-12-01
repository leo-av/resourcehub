import { resolveErrorMessage } from '@resourcehub/shared-ui-contracts';
import { RemoteErrorException } from '../../repository/structs/RemoteErrorException.ts';
import { AppClientException } from '../structs/AppClientException.ts';

export function toAppClientException(err: unknown): AppClientException {
  if (err instanceof AppClientException) {
    return err;
  }
  if (err instanceof RemoteErrorException) {
    const normalized = err.errors.map((e) => ({
      field: e.field,
      message: resolveErrorMessage(err.code, e.message),
    }));
    return new AppClientException(err.code, err.requestId, normalized);
  }
  return new AppClientException(900001, 'local-err', [
    { message: resolveErrorMessage(900001) },
  ]);
}

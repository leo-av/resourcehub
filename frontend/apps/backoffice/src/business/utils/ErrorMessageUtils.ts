import { resolveErrorMessage } from '@resourcehub/shared-ui-contracts';
import { RemoteErrorException } from '../../repository/structs/RemoteErrorException.ts';
import { BackOfficeException } from '../structs/BackOfficeException.ts';

export function toBackOfficeException(err: unknown): BackOfficeException {
  if (err instanceof BackOfficeException) {
    return err;
  }
  if (err instanceof RemoteErrorException) {
    return new BackOfficeException(
      err.code,
      err.requestId,
      err.errors.map((e) => ({
        field: e.field,
        message: resolveErrorMessage(err.code, e.message),
      }))
    );
  }
  return new BackOfficeException(900001, 'local-bo-err', [
    { message: resolveErrorMessage(900001) },
  ]);
}

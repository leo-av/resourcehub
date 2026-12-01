import { BackOfficeException } from '../../business/structs/BackOfficeException.ts';
import type { ViewAlert } from '../structs/ViewAlert.ts';

export function buildBackOfficeErrorAlert(err: unknown): ViewAlert {
  if (err instanceof BackOfficeException) {
    return {
      kind: 'error',
      message: err.details.map((d) => d.message).join(' · '),
      code: err.code,
      requestId: err.requestId,
    };
  }
  return {
    kind: 'error',
    message: 'Ha ocurrido un error inesperado en BackOffice.',
    code: 900001,
  };
}

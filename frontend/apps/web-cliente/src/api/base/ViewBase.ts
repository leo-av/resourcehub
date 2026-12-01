import { AppClientException } from '../../business/structs/AppClientException.ts';
import type { ViewAlert } from '../structs/ViewAlert.ts';

export function buildErrorAlert(err: unknown): ViewAlert {
  if (err instanceof AppClientException) {
    return {
      kind: 'error',
      message: err.details.map((d) => d.message).join(' · '),
      code: err.code,
      requestId: err.requestId,
    };
  }
  return {
    kind: 'error',
    message: 'Ha ocurrido un error inesperado.',
    code: 900001,
  };
}

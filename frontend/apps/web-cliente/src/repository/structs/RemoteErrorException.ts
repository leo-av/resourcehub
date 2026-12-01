import type { ErrorDetail } from '@resourcehub/shared-ui-contracts';

export class RemoteErrorException extends Error {
  readonly code: number;
  readonly httpStatus: number;
  readonly requestId: string;
  readonly errors: ErrorDetail[];

  constructor(code: number, httpStatus: number, requestId: string, errors: ErrorDetail[]) {
    super(errors[0]?.message ?? 'Error de comunicación');
    this.name = 'RemoteErrorException';
    this.code = code;
    this.httpStatus = httpStatus;
    this.requestId = requestId;
    this.errors = errors;
  }
}

import type { ErrorDetail } from '@resourcehub/shared-ui-contracts';

export class BackOfficeException extends Error {
  readonly code: number;
  readonly requestId: string;
  readonly fieldErrors: Record<string, string>;
  readonly details: ErrorDetail[];

  constructor(code: number, requestId: string, details: ErrorDetail[]) {
    super(details[0]?.message ?? 'Error de operación BackOffice');
    this.name = 'BackOfficeException';
    this.code = code;
    this.requestId = requestId;
    this.details = details;
    this.fieldErrors = {};
    for (const item of details) {
      if (item.field) {
        this.fieldErrors[item.field] = item.message;
      }
    }
  }
}

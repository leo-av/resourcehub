export interface ErrorDetail {
  field?: string;
  message: string;
}

interface ResponseBase {
  code: number;
  requestId: string;
  timestamp: string;
}

export type ResponseWrapper<T> =
  | (ResponseBase & { description: string; data?: T; errors?: never })
  | (ResponseBase & { errors: [ErrorDetail, ...ErrorDetail[]]; description?: never; data?: never });

export interface PageResponse<T> {
  items: T[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

export class ContractValidationException extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'ContractValidationException';
  }
}

export class GatewayHttpException extends Error {
  readonly code: number;
  readonly httpStatus: number;
  readonly requestId: string;
  readonly timestamp: string;
  readonly errors: ErrorDetail[];

  constructor(
    code: number,
    httpStatus: number,
    requestId: string,
    timestamp: string,
    errors: ErrorDetail[]
  ) {
    super(errors[0]?.message ?? `Error HTTP ${httpStatus} (${code})`);
    this.name = 'GatewayHttpException';
    this.code = code;
    this.httpStatus = httpStatus;
    this.requestId = requestId;
    this.timestamp = timestamp;
    this.errors = errors;
  }
}

const SAFE_REQUEST_ID_REGEX = /^[A-Za-z0-9._-]{1,128}$/;

export function isSafeRequestId(candidate: string | null | undefined): boolean {
  return typeof candidate === 'string' && SAFE_REQUEST_ID_REGEX.test(candidate);
}

export function resolveOrGenerateRequestId(
  candidate?: string | null,
  uuidFactory: () => string = () => globalThis.crypto.randomUUID()
): string {
  if (candidate && isSafeRequestId(candidate)) {
    return candidate;
  }
  return uuidFactory();
}

export interface UnwrappedResponse<T> {
  code: number;
  requestId: string;
  timestamp: string;
  description: string;
  data: T;
}

export function unwrapResponseWrapper<T>(
  payload: unknown,
  httpStatus: number,
  fallbackRequestId: string
): UnwrappedResponse<T> {
  const nowIso = new Date().toISOString();
  if (typeof payload !== 'object' || payload === null || Array.isArray(payload)) {
    throw new GatewayHttpException(900001, httpStatus || 500, fallbackRequestId, nowIso, [
      { message: 'Respuesta de servidor inválida' },
    ]);
  }

  const record = payload as Record<string, unknown>;
  const code = typeof record.code === 'number' && Number.isInteger(record.code) ? record.code : null;
  const requestId =
    typeof record.requestId === 'string' && record.requestId.trim().length > 0
      ? record.requestId
      : fallbackRequestId;
  const timestamp =
    typeof record.timestamp === 'string' && record.timestamp.trim().length > 0
      ? record.timestamp
      : nowIso;

  const hasDescription = typeof record.description === 'string';
  const hasErrors = Array.isArray(record.errors);
  const hasData = Object.prototype.hasOwnProperty.call(record, 'data') && record.data !== undefined;

  if (code === null || (hasDescription && hasErrors)) {
    throw new GatewayHttpException(900001, httpStatus || 500, requestId, timestamp, [
      { message: 'Contrato ResponseWrapper inconsistente' },
    ]);
  }

  if (code === 0) {
    if (!hasDescription || hasErrors || httpStatus >= 400) {
      throw new GatewayHttpException(900001, httpStatus || 500, requestId, timestamp, [
        { message: 'Contrato ResponseWrapper OK inválido' },
      ]);
    }
    return {
      code: 0,
      requestId,
      timestamp,
      description: record.description as string,
      data: (hasData ? record.data : undefined) as T,
    };
  }

  if (!hasErrors || (record.errors as unknown[]).length === 0 || hasData || hasDescription) {
    throw new GatewayHttpException(900001, httpStatus || 500, requestId, timestamp, [
      { message: 'Contrato ResponseWrapper KO inválido' },
    ]);
  }

  const errors: ErrorDetail[] = (record.errors as unknown[]).map((item) => {
    if (typeof item === 'object' && item !== null) {
      const errObj = item as Record<string, unknown>;
      const field = typeof errObj.field === 'string' && errObj.field.length > 0 ? errObj.field : undefined;
      const message =
        typeof errObj.message === 'string' && errObj.message.length > 0
          ? errObj.message
          : 'Error de operación';
      return field ? { field, message } : { message };
    }
    return { message: 'Error de operación' };
  });

  throw new GatewayHttpException(code, httpStatus || 400, requestId, timestamp, errors);
}

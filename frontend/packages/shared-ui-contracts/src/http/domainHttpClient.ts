import {
  GatewayHttpException,
  resolveOrGenerateRequestId,
  unwrapResponseWrapper,
  type UnwrappedResponse,
} from '../contracts/responseWrapper.ts';

export interface DomainHttpClientOptions {
  baseUrl?: string;
  fetchFn?: typeof fetch;
  requestIdFactory?: () => string;
  defaultHeaders?: () => Record<string, string>;
}

export interface HttpRequestOptions {
  token?: string;
  requestId?: string;
  headers?: Record<string, string>;
  orgSlugHost?: string;
}

export class DomainHttpClient {
  private readonly baseUrl: string;
  private readonly fetchFn: typeof fetch;
  private readonly requestIdFactory: () => string;
  private readonly defaultHeaders: () => Record<string, string>;

  constructor(options: DomainHttpClientOptions = {}) {
    this.baseUrl = (options.baseUrl ?? '').replace(/\/$/, '');
    this.fetchFn = options.fetchFn ?? ((input, init) => globalThis.fetch(input, init));
    this.requestIdFactory = options.requestIdFactory ?? (() => globalThis.crypto.randomUUID());
    this.defaultHeaders = options.defaultHeaders ?? (() => ({}));
  }

  async get<T>(path: string, options: HttpRequestOptions = {}): Promise<UnwrappedResponse<T>> {
    return this.request<T>('GET', path, undefined, options);
  }

  async post<T>(
    path: string,
    body?: unknown,
    options: HttpRequestOptions = {}
  ): Promise<UnwrappedResponse<T>> {
    return this.request<T>('POST', path, body, options);
  }

  async put<T>(
    path: string,
    body?: unknown,
    options: HttpRequestOptions = {}
  ): Promise<UnwrappedResponse<T>> {
    return this.request<T>('PUT', path, body, options);
  }

  async patch<T>(
    path: string,
    body?: unknown,
    options: HttpRequestOptions = {}
  ): Promise<UnwrappedResponse<T>> {
    return this.request<T>('PATCH', path, body, options);
  }

  async request<T>(
    method: 'GET' | 'POST' | 'PUT' | 'PATCH',
    path: string,
    body?: unknown,
    options: HttpRequestOptions = {}
  ): Promise<UnwrappedResponse<T>> {
    const requestId = resolveOrGenerateRequestId(options.requestId, this.requestIdFactory);
    const url = path.startsWith('http://') || path.startsWith('https://')
      ? path
      : `${this.baseUrl}${path.startsWith('/') ? path : `/${path}`}`;

    const headers: Record<string, string> = {
      Accept: 'application/json',
      'X-Request-Id': requestId,
      ...this.defaultHeaders(),
      ...(options.headers ?? {}),
    };

    if (options.token) {
      headers.Authorization = `Bearer ${options.token}`;
    }
    if (options.orgSlugHost) {
      headers['X-ResourceHub-Tenant-Host'] = options.orgSlugHost;
    }
    if (body !== undefined) {
      headers['Content-Type'] = 'application/json';
    }

    let response: Response;
    try {
      response = await this.fetchFn(url, {
        method,
        headers,
        body: body !== undefined ? JSON.stringify(body) : undefined,
      });
    } catch {
      throw new GatewayHttpException(900002, 503, requestId, new Date().toISOString(), [
        { message: 'Servicio temporalmente no disponible' },
      ]);
    }

    const effectiveRequestId = resolveOrGenerateRequestId(
      response.headers.get('X-Request-Id') ?? requestId,
      () => requestId
    );

    const contentType = response.headers.get('content-type') ?? '';
    const rawText = await response.text();
    if (!contentType.includes('application/json') && !rawText.trim().startsWith('{')) {
      const code = response.status === 503 ? 900002 : 900001;
      const safeMessage =
        response.status === 503
          ? 'Servicio temporalmente no disponible'
          : 'Error interno del servidor';
      throw new GatewayHttpException(
        code,
        response.status || 500,
        effectiveRequestId,
        new Date().toISOString(),
        [{ message: safeMessage }]
      );
    }

    let parsed: unknown;
    try {
      parsed = JSON.parse(rawText);
    } catch {
      throw new GatewayHttpException(
        900001,
        response.status || 500,
        effectiveRequestId,
        new Date().toISOString(),
        [{ message: 'Error interno del servidor' }]
      );
    }

    return unwrapResponseWrapper<T>(parsed, response.status, effectiveRequestId);
  }
}

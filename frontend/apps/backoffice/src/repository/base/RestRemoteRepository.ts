import {
  DomainHttpClient,
  GatewayHttpException,
  type HttpRequestOptions,
  type UnwrappedResponse,
} from '@resourcehub/shared-ui-contracts';
import type { BackOfficeRemoteConfig } from '../structs/BackOfficeRemoteConfig.ts';
import { RemoteErrorException } from '../structs/RemoteErrorException.ts';

export class RestRemoteRepository {
  protected readonly client: DomainHttpClient;

  constructor(config: BackOfficeRemoteConfig = {}) {
    this.client = new DomainHttpClient({
      baseUrl: config.baseUrl,
      fetchFn: config.fetchFn,
      requestIdFactory: config.requestIdFactory,
    });
  }

  protected async execute<T>(
    method: 'GET' | 'POST' | 'PUT' | 'PATCH',
    path: string,
    body?: unknown,
    options?: HttpRequestOptions
  ): Promise<UnwrappedResponse<T>> {
    try {
      return await this.client.request<T>(method, path, body, options);
    } catch (err) {
      if (err instanceof GatewayHttpException) {
        throw new RemoteErrorException(err.code, err.httpStatus, err.requestId, err.errors);
      }
      throw new RemoteErrorException(900001, 500, options?.requestId ?? 'unknown', [
        { message: 'Error de red inesperado' },
      ]);
    }
  }
}

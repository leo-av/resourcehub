export interface BackOfficeRemoteConfig {
  baseUrl?: string;
  fetchFn?: typeof fetch;
  requestIdFactory?: () => string;
}

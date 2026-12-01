export interface AppRemoteConfig {
  baseUrl?: string;
  fetchFn?: typeof fetch;
  requestIdFactory?: () => string;
}

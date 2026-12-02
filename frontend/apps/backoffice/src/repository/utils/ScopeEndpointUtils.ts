import { RemoteErrorException } from '../structs/RemoteErrorException.ts';

export function assertScopePrefix(path: string, expectedPrefix: '/api/v1/workspace/' | '/api/v1/console/'): void {
  if (!path.startsWith(expectedPrefix)) {
    throw new RemoteErrorException(200003, 403, 'scope-prefix-guard', [
      { message: 'El ámbito operacional actual no tiene acceso a este recurso.' },
    ]);
  }
}

const PLATFORM_ALLOWED_PREFIXES = [
  '/api/v1/auth/',
  '/api/v1/organizations',
  '/api/v1/audit-logs',
  '/api/v1/error-catalog',
] as const;

export function assertPlatformEndpoint(path: string): void {
  const allowed = PLATFORM_ALLOWED_PREFIXES.some((prefix) => path.startsWith(prefix));
  if (!allowed) {
    throw new RemoteErrorException(200003, 403, 'scope-prefix-guard', [
      { message: 'El ámbito operacional de plataforma no tiene acceso a este recurso.' },
    ]);
  }
}

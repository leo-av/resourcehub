import { RemoteErrorException } from '../structs/RemoteErrorException.ts';

export function assertScopePrefix(path: string, expectedPrefix: '/api/v1/workspace/' | '/api/v1/console/'): void {
  if (!path.startsWith(expectedPrefix)) {
    throw new RemoteErrorException(200003, 403, 'scope-prefix-guard', [
      { message: 'El ámbito operacional actual no tiene acceso a este recurso.' },
    ]);
  }
}

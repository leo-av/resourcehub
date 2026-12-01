import type { UserRole } from '@resourcehub/shared-ui-contracts';
import { BackOfficeException } from '../structs/BackOfficeException.ts';

export function isValidIsoInterval(startAt: string, endAt: string): boolean {
  if (!startAt || !endAt) {
    return false;
  }
  const startMs = Date.parse(startAt);
  const endMs = Date.parse(endAt);
  return Number.isFinite(startMs) && Number.isFinite(endMs) && startMs < endMs;
}

export function canMutateUsers(role: UserRole): boolean {
  return role === 'AD';
}

export function assertCanMutateUsers(role: UserRole): void {
  if (!canMutateUsers(role)) {
    throw new BackOfficeException(200004, 'rbac-guard', [
      { message: 'Solo los administradores (AD) pueden crear o modificar usuarios.' },
    ]);
  }
}

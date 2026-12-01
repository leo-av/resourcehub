import type { OperationalScope, UserRole } from '@resourcehub/shared-ui-contracts';

export interface AppSession {
  accessToken: string;
  refreshToken: string;
  organizationId: string;
  userId: string;
  role: UserRole;
  operationalScope: OperationalScope;
}
